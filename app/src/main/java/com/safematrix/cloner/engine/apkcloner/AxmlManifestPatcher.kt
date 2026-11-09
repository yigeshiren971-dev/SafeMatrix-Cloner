package com.safematrix.cloner.engine.apkcloner

import android.content.res.Resources
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 灵境矩阵 · Android 二进制清单 (AXML / AndroidManifest.xml) 深度重写引擎
 *
 * 核心职责：
 * 1. 将目标 APK 的 `package` 重写为当前分身专属独立包名（如 `com.taobao.idlefish.ljm1`），
 *    赋予每个分身独立的 Linux UID 与 `/data/user/0/<clonePkg>` 物理隔离存储目录。
 * 2. 自动将所有相对类名（如 `.MainActivity`、`App`）展开为完整原始类名（`com.taobao.idlefish.MainActivity`），
 *    确保原 APK 的 DEX 字节码与 Native SO 库 JNI 100% 免改无缝运行。
 * 3. 自动注入 `LjmAppComponentFactory` 启动拦截器，在分身进程启动第一时间完成官方签名注入与包名环境自愈，
 *    彻底解决阿里系（闲鱼/淘宝/支付宝）、腾讯系（微信/QQ）等分身登录提示「手机网络不太顺畅」问题。
 * 4. 自动重写 `<provider android:authorities>`（含 `@string/...` 引用解析）并记录双向映射表。
 */
object AxmlManifestPatcher {

    data class ManifestPatchResult(
        val manifestBytes: ByteArray,
        val detectedOrigPkg: String,
        val origAppComponentFactory: String,
        val authorityMap: Map<String, String>,
        val permissionMap: Map<String, String> = emptyMap(),
        val launcherActivityName: String = ""
    )

    private class RawAttribute(
        val resId: Int,
        val bytes: ByteArray,
        val origIndex: Int = -1
    )

    private const val LJM_COMPONENT_FACTORY =
        "com.safematrix.cloner.runtime.LjmAppComponentFactory"

    private const val ANDROID_NAMESPACE_URI =
        "http://schemas.android.com/apk/res/android"

    private const val RES_XML_TYPE = 0x0003
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103

    private const val UTF8_FLAG = 0x0100

    // Android 系统属性 Resource ID 常量
    private const val ATTR_LABEL = 0x01010001
    private const val ATTR_NAME = 0x01010003
    private const val ATTR_MANAGE_SPACE_ACTIVITY = 0x01010004
    private const val ATTR_PERMISSION = 0x01010006
    private const val ATTR_READ_PERMISSION = 0x01010007
    private const val ATTR_WRITE_PERMISSION = 0x01010008
    private const val ATTR_SHARED_USER_ID = 0x0101000b
    private const val ATTR_PROCESS = 0x01010011
    private const val ATTR_TASK_AFFINITY = 0x01010012
    private const val ATTR_AUTHORITIES = 0x01010018
    private const val ATTR_TARGET_PACKAGE = 0x01010021
    private const val ATTR_VALUE = 0x01010024
    private const val ATTR_TARGET_ACTIVITY = 0x01010202
    private const val ATTR_TEST_ONLY = 0x01010272
    private const val ATTR_BACKUP_AGENT = 0x0101027f
    private const val ATTR_EXTRACT_NATIVE_LIBS = 0x010104ea
    private const val ATTR_USES_CLEARTEXT_TRAFFIC = 0x010104ec
    private const val ATTR_APP_COMPONENT_FACTORY = 0x0101057a
    private const val ATTR_IS_SPLIT_REQUIRED = 0x01010591

    // TypedValue 类型常量
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_BOOLEAN = 0x12

    private val COMPONENT_TAGS = setOf(
        "application",
        "activity",
        "activity-alias",
        "service",
        "receiver",
        "provider",
        "instrumentation"
    )

    private val PERMISSION_DEF_TAGS = setOf(
        "permission",
        "permission-group",
        "permission-tree"
    )

    private val PERMISSION_USE_TAGS = setOf(
        "uses-permission",
        "uses-permission-sdk-23"
    )

    fun patchManifest(
        rawAxml: ByteArray,
        expectedOrigPkg: String,
        newPkg: String,
        cloneLabel: String,
        cloneSuffix: String,
        origResources: Resources? = null,
        knownProviderAuthorities: Map<String, String> = emptyMap()
    ): ManifestPatchResult {
        val buf = ByteBuffer.wrap(rawAxml).order(ByteOrder.LITTLE_ENDIAN)
        if (rawAxml.size < 8 || (buf.getShort(0).toInt() and 0xFFFF) != RES_XML_TYPE) {
            return ManifestPatchResult(rawAxml, expectedOrigPkg, "", emptyMap())
        }

        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val totalSize = buf.getInt(4).coerceAtMost(rawAxml.size)

        var stringPoolOffset = -1
        var stringPoolSize = 0
        val strings = mutableListOf<String>()
        var resourceMapOffset = -1
        var resourceMapSize = 0
        var resourceMap = IntArray(0)

        // 1. 定位并解析 StringPool 与 ResourceMap
        var offset = headerSize
        while (offset + 8 <= totalSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val chunkHeaderSize = buf.getShort(offset + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize <= 0 || offset + chunkSize > totalSize) break

            when (chunkType) {
                RES_STRING_POOL_TYPE -> {
                    if (stringPoolOffset == -1) {
                        stringPoolOffset = offset
                        stringPoolSize = chunkSize
                        strings.addAll(parseStringPool(buf, offset, chunkSize))
                    }
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    resourceMapOffset = offset
                    resourceMapSize = chunkSize
                    val count = (chunkSize - chunkHeaderSize) / 4
                    resourceMap = IntArray(count) { i ->
                        buf.getInt(offset + chunkHeaderSize + i * 4)
                    }
                }
            }
            offset += chunkSize
        }

        if (stringPoolOffset == -1) {
            return ManifestPatchResult(rawAxml, expectedOrigPkg, "", emptyMap())
        }

        val appendedStringIndexMap = HashMap<String, Int>()
        fun getOrAppendStringIndex(value: String): Int {
            appendedStringIndexMap[value]?.let { return it }
            val newIdx = strings.size
            strings.add(value)
            appendedStringIndexMap[value] = newIdx
            return newIdx
        }

        fun getStringSafe(idx: Int): String {
            return if (idx in 0 until strings.size) strings[idx] else ""
        }

        fun getAttrResId(nameIdx: Int): Int {
            return if (nameIdx in resourceMap.indices) resourceMap[nameIdx] else 0
        }

        // 2. 第一遍扫描：提取 manifest 中的原始包名 origPkg、所有自定义 <permission> 名称，以及含 LAUNCHER 的 Activity
        var detectedOrigPkg = expectedOrigPkg
        val definedPermissions = HashSet<String>()
        var currentActivityLabelAttrOffset = -1
        var currentActivityClassName = ""
        var detectedLauncherActivity = ""
        val launcherActivityLabelOffsets = HashSet<Int>()
        var androidNsIdx = strings.indexOf(ANDROID_NAMESPACE_URI)

        offset = stringPoolOffset + stringPoolSize
        while (offset + 8 <= totalSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize <= 0 || offset + chunkSize > totalSize) break

            if (chunkType == RES_XML_START_ELEMENT_TYPE && offset + 36 <= totalSize) {
                val tagName = getStringSafe(buf.getInt(offset + 20))
                val attrStart = (buf.getShort(offset + 24).toInt() and 0xFFFF)
                val attrSize = (buf.getShort(offset + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                val attrCount = (buf.getShort(offset + 28).toInt() and 0xFFFF)
                val attrBase = offset + 16 + attrStart

                if (tagName == "activity" || tagName == "activity-alias") {
                    currentActivityLabelAttrOffset = -1
                    currentActivityClassName = ""
                }

                for (i in 0 until attrCount) {
                    val aOff = attrBase + i * attrSize
                    if (aOff + 20 > offset + chunkSize) break
                    val nsIdx = buf.getInt(aOff)
                    val nameIdx = buf.getInt(aOff + 4)
                    val attrName = getStringSafe(nameIdx)
                    val attrResId = getAttrResId(nameIdx)
                    val dataType = buf.get(aOff + 15).toInt() and 0xFF
                    val data = buf.getInt(aOff + 16)
                    val strVal = if (dataType == TYPE_STRING) getStringSafe(data) else getStringSafe(buf.getInt(aOff + 8))

                    if (androidNsIdx == -1 && attrResId != 0 && nsIdx >= 0) {
                        androidNsIdx = nsIdx
                    }

                    if (tagName == "manifest" && nsIdx == -1 && attrName == "package" && strVal.isNotBlank()) {
                        detectedOrigPkg = strVal
                    } else if (tagName in PERMISSION_DEF_TAGS && (attrResId == ATTR_NAME || attrName == "name")) {
                        if (strVal.isNotBlank()) definedPermissions.add(strVal)
                    } else if ((tagName == "activity" || tagName == "activity-alias") &&
                        (attrResId == ATTR_NAME || attrName == "name")
                    ) {
                        if (strVal.isNotBlank()) {
                            currentActivityClassName = expandClassName(strVal, detectedOrigPkg)
                        }
                    } else if ((tagName == "activity" || tagName == "activity-alias") &&
                        (attrResId == ATTR_LABEL || attrName == "label")
                    ) {
                        currentActivityLabelAttrOffset = aOff
                    } else if (tagName == "category" && (attrResId == ATTR_NAME || attrName == "name")) {
                        if (strVal == "android.intent.category.LAUNCHER") {
                            if (currentActivityLabelAttrOffset != -1) {
                                launcherActivityLabelOffsets.add(currentActivityLabelAttrOffset)
                            }
                            if (detectedLauncherActivity.isEmpty() && currentActivityClassName.isNotEmpty()) {
                                detectedLauncherActivity = currentActivityClassName
                            }
                        }
                    }
                }
            } else if (chunkType == RES_XML_END_ELEMENT_TYPE && offset + 24 <= totalSize) {
                val tagName = getStringSafe(buf.getInt(offset + 20))
                if (tagName == "activity" || tagName == "activity-alias") {
                    currentActivityLabelAttrOffset = -1
                    currentActivityClassName = ""
                }
            }
            offset += chunkSize
        }

        // 3. 第二遍扫描：原地修改所有相关属性，并检查 <application> 是否已包含关键运行时属性
        var providerCounter = 0
        var origAppComponentFactory = ""
        val authorityMap = LinkedHashMap<String, String>()
        val permissionMap = LinkedHashMap<String, String>()
        var applicationChunkOffset = -1
        var applicationHasComponentFactory = false
        var applicationHasExtractNativeLibs = false
        var applicationHasUsesCleartextTraffic = false

        offset = stringPoolOffset + stringPoolSize
        while (offset + 8 <= totalSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize <= 0 || offset + chunkSize > totalSize) break

            if (chunkType == RES_XML_START_ELEMENT_TYPE && offset + 36 <= totalSize) {
                val tagName = getStringSafe(buf.getInt(offset + 20))
                val attrStart = (buf.getShort(offset + 24).toInt() and 0xFFFF)
                val attrSize = (buf.getShort(offset + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                val attrCount = (buf.getShort(offset + 28).toInt() and 0xFFFF)
                val attrBase = offset + 16 + attrStart

                if (tagName == "application") {
                    applicationChunkOffset = offset
                }

                var currentProviderClassName = ""
                if (tagName == "provider") {
                    for (i in 0 until attrCount) {
                        val aOff = attrBase + i * attrSize
                        if (aOff + 20 > offset + chunkSize) break
                        val nameIdx = buf.getInt(aOff + 4)
                        val rawValIdx = buf.getInt(aOff + 8)
                        val attrName = getStringSafe(nameIdx)
                        val attrResId = getAttrResId(nameIdx)
                        val dataType = buf.get(aOff + 15).toInt() and 0xFF
                        val data = buf.getInt(aOff + 16)
                        if (attrResId == ATTR_NAME || attrName == "name") {
                            val rawCls = when {
                                dataType == TYPE_STRING -> getStringSafe(data)
                                rawValIdx >= 0 -> getStringSafe(rawValIdx)
                                else -> ""
                            }
                            if (rawCls.isNotBlank()) {
                                currentProviderClassName = expandClassName(rawCls, detectedOrigPkg)
                            }
                            break
                        }
                    }
                }

                var isVendingSplitsRequiredMeta = false
                var metaValueAttrOffset = -1

                for (i in 0 until attrCount) {
                    val aOff = attrBase + i * attrSize
                    if (aOff + 20 > offset + chunkSize) break

                    val nsIdx = buf.getInt(aOff)
                    val nameIdx = buf.getInt(aOff + 4)
                    val rawValIdx = buf.getInt(aOff + 8)
                    val attrName = getStringSafe(nameIdx)
                    val attrResId = getAttrResId(nameIdx)
                    val dataType = buf.get(aOff + 15).toInt() and 0xFF
                    val data = buf.getInt(aOff + 16)
                    val strVal = when {
                        dataType == TYPE_STRING -> getStringSafe(data)
                        rawValIdx >= 0 -> getStringSafe(rawValIdx)
                        else -> ""
                    }

                    if (tagName == "application") {
                        when {
                            attrResId == ATTR_APP_COMPONENT_FACTORY || attrName == "appComponentFactory" -> {
                                applicationHasComponentFactory = true
                            }
                            attrResId == ATTR_EXTRACT_NATIVE_LIBS || attrName == "extractNativeLibs" -> {
                                applicationHasExtractNativeLibs = true
                            }
                            attrResId == ATTR_USES_CLEARTEXT_TRAFFIC || attrName == "usesCleartextTraffic" -> {
                                applicationHasUsesCleartextTraffic = true
                            }
                        }
                    }

                    fun setAttrString(newValue: String) {
                        val idx = getOrAppendStringIndex(newValue)
                        buf.putInt(aOff + 8, idx)
                        buf.put(aOff + 15, TYPE_STRING.toByte())
                        buf.putInt(aOff + 16, idx)
                    }

                    fun setAttrBoolean(boolValue: Boolean) {
                        buf.putInt(aOff + 8, -1)
                        buf.put(aOff + 15, TYPE_INT_BOOLEAN.toByte())
                        buf.putInt(aOff + 16, if (boolValue) -1 else 0)
                    }

                    when {
                        // <manifest> 标签属性处理
                        tagName == "manifest" -> {
                            when {
                                nsIdx == -1 && attrName == "package" -> {
                                    setAttrString(newPkg)
                                }
                                attrResId == ATTR_SHARED_USER_ID || attrName == "sharedUserId" -> {
                                    setAttrString("$newPkg.uid")
                                }
                                attrResId == ATTR_IS_SPLIT_REQUIRED || attrName == "isSplitRequired" -> {
                                    setAttrBoolean(false)
                                }
                                nsIdx == -1 && (attrName == "requiredSplitTypes" || attrName == "splitTypes") -> {
                                    setAttrString("")
                                }
                            }
                        }

                        // 自定义权限声明重写（防 INSTALL_FAILED_DUPLICATE_PERMISSION）
                        tagName in PERMISSION_DEF_TAGS -> {
                            if ((attrResId == ATTR_NAME || attrName == "name") && strVal.isNotBlank()) {
                                val mappedPerm = rewritePermissionName(strVal, detectedOrigPkg, newPkg, cloneSuffix)
                                permissionMap[strVal] = mappedPerm
                                setAttrString(mappedPerm)
                            }
                        }

                        // 权限引用重写
                        tagName in PERMISSION_USE_TAGS -> {
                            if ((attrResId == ATTR_NAME || attrName == "name") && strVal.isNotBlank()) {
                                if (strVal in definedPermissions || strVal.startsWith("$detectedOrigPkg.")) {
                                    val mappedPerm = rewritePermissionName(strVal, detectedOrigPkg, newPkg, cloneSuffix)
                                    permissionMap[strVal] = mappedPerm
                                    setAttrString(mappedPerm)
                                }
                            }
                        }

                        // 四大组件、Application、Instrumentation 属性重写
                        tagName in COMPONENT_TAGS -> {
                            when {
                                attrResId == ATTR_NAME || attrName == "name" -> {
                                    if (strVal.isNotBlank()) {
                                        setAttrString(expandClassName(strVal, detectedOrigPkg))
                                    }
                                }
                                attrResId == ATTR_TARGET_ACTIVITY || attrName == "targetActivity" -> {
                                    if (strVal.isNotBlank()) {
                                        setAttrString(expandClassName(strVal, detectedOrigPkg))
                                    }
                                }
                                attrResId == ATTR_APP_COMPONENT_FACTORY || attrName == "appComponentFactory" -> {
                                    if (strVal.isNotBlank()) {
                                        origAppComponentFactory = expandClassName(strVal, detectedOrigPkg)
                                    }
                                    setAttrString(LJM_COMPONENT_FACTORY)
                                }
                                attrResId == ATTR_BACKUP_AGENT || attrName == "backupAgent" -> {
                                    if (strVal.isNotBlank()) {
                                        setAttrString(expandClassName(strVal, detectedOrigPkg))
                                    }
                                }
                                attrResId == ATTR_MANAGE_SPACE_ACTIVITY || attrName == "manageSpaceActivity" -> {
                                    if (strVal.isNotBlank()) {
                                        setAttrString(expandClassName(strVal, detectedOrigPkg))
                                    }
                                }
                                attrResId == ATTR_TARGET_PACKAGE || attrName == "targetPackage" -> {
                                    setAttrString(newPkg)
                                }
                                attrResId == ATTR_PROCESS || attrName == "process" -> {
                                    if (strVal.isNotBlank()) {
                                        setAttrString(rewriteProcessName(strVal, detectedOrigPkg, newPkg, cloneSuffix))
                                    }
                                }
                                attrResId == ATTR_TASK_AFFINITY || attrName == "taskAffinity" -> {
                                    when {
                                        strVal.startsWith(detectedOrigPkg) -> {
                                            setAttrString(newPkg + strVal.removePrefix(detectedOrigPkg))
                                        }
                                        tagName == "application" -> {
                                            setAttrString(newPkg)
                                        }
                                        strVal.isNotBlank() -> {
                                            setAttrString("$strVal.$cloneSuffix")
                                        }
                                    }
                                }
                                attrResId == ATTR_PERMISSION || attrName == "permission" ||
                                    attrResId == ATTR_READ_PERMISSION || attrName == "readPermission" ||
                                    attrResId == ATTR_WRITE_PERMISSION || attrName == "writePermission" -> {
                                    if (strVal.isNotBlank() &&
                                        (strVal in definedPermissions || strVal.startsWith("$detectedOrigPkg."))
                                    ) {
                                        val mappedPerm = rewritePermissionName(strVal, detectedOrigPkg, newPkg, cloneSuffix)
                                        permissionMap[strVal] = mappedPerm
                                        setAttrString(mappedPerm)
                                    }
                                }
                                attrResId == ATTR_LABEL || attrName == "label" -> {
                                    if (tagName == "application" || aOff in launcherActivityLabelOffsets) {
                                        setAttrString(cloneLabel)
                                    }
                                }
                                attrResId == ATTR_EXTRACT_NATIVE_LIBS || attrName == "extractNativeLibs" -> {
                                    if (tagName == "application") {
                                        setAttrBoolean(true)
                                    }
                                }
                                attrResId == ATTR_USES_CLEARTEXT_TRAFFIC || attrName == "usesCleartextTraffic" -> {
                                    if (tagName == "application") {
                                        setAttrBoolean(true)
                                    }
                                }
                                attrResId == ATTR_TEST_ONLY || attrName == "testOnly" -> {
                                    if (tagName == "application") {
                                        setAttrBoolean(false)
                                    }
                                }
                                attrResId == ATTR_IS_SPLIT_REQUIRED || attrName == "isSplitRequired" -> {
                                    setAttrBoolean(false)
                                }
                                // ContentProvider authorities 冲突隔离（防 INSTALL_FAILED_CONFLICTING_PROVIDER）
                                tagName == "provider" && (attrResId == ATTR_AUTHORITIES || attrName == "authorities") -> {
                                    val fromRes = if (strVal.isBlank() && dataType == TYPE_REFERENCE && origResources != null) {
                                        try {
                                            origResources.getString(data)
                                        } catch (_: Throwable) {
                                            ""
                                        }
                                    } else {
                                        ""
                                    }
                                    val resolvedAuth = when {
                                        strVal.isNotBlank() -> strVal
                                        fromRes.isNotBlank() -> fromRes
                                        currentProviderClassName.isNotBlank() ->
                                            knownProviderAuthorities[currentProviderClassName].orEmpty()
                                        else -> ""
                                    }
                                    val newAuthorities = if (resolvedAuth.isNotBlank()) {
                                        resolvedAuth.split(";")
                                            .map { seg -> seg.trim() }
                                            .filter { it.isNotEmpty() }
                                            .joinToString(";") { seg ->
                                                val mapped = if (seg.contains(detectedOrigPkg)) {
                                                    seg.replace(detectedOrigPkg, newPkg)
                                                } else {
                                                    "$seg.$cloneSuffix"
                                                }
                                                authorityMap[seg] = mapped
                                                mapped
                                            }
                                    } else {
                                        "$newPkg.provider.${++providerCounter}.$cloneSuffix"
                                    }
                                    setAttrString(newAuthorities)
                                }
                            }
                        }

                        // <meta-data> 中仅移除 com.android.vending.splits.required 强校验标志，保留 fused.modules
                        tagName == "meta-data" -> {
                            if ((attrResId == ATTR_NAME || attrName == "name") &&
                                strVal == "com.android.vending.splits.required"
                            ) {
                                isVendingSplitsRequiredMeta = true
                            } else if (attrResId == ATTR_VALUE || attrName == "value") {
                                metaValueAttrOffset = aOff
                            }
                        }
                    }
                }

                if (isVendingSplitsRequiredMeta && metaValueAttrOffset != -1) {
                    buf.putInt(metaValueAttrOffset + 8, -1)
                    buf.put(metaValueAttrOffset + 15, TYPE_INT_BOOLEAN.toByte())
                    buf.putInt(metaValueAttrOffset + 16, 0)
                }
            }
            offset += chunkSize
        }

        // 4. 动态补齐 <application> 缺失的 extractNativeLibs、usesCleartextTraffic、appComponentFactory 属性
        var updatedResourceMap = resourceMap
        fun ensureAttrResIdIndex(attrName: String, attrResId: Int): Int {
            val existingIdx = updatedResourceMap.indexOf(attrResId)
            if (existingIdx != -1) return existingIdx
            val newIdx = getOrAppendStringIndex(attrName)
            if (newIdx >= updatedResourceMap.size) {
                val expanded = IntArray(newIdx + 1)
                System.arraycopy(updatedResourceMap, 0, expanded, 0, updatedResourceMap.size)
                updatedResourceMap = expanded
            }
            updatedResourceMap[newIdx] = attrResId
            return newIdx
        }

        val attrsToInject = ArrayList<RawAttribute>()
        if (applicationChunkOffset != -1 && resourceMapOffset != -1) {
            if (androidNsIdx == -1) {
                androidNsIdx = getOrAppendStringIndex(ANDROID_NAMESPACE_URI)
            }
            if (!applicationHasExtractNativeLibs) {
                val nameIdx = ensureAttrResIdIndex("extractNativeLibs", ATTR_EXTRACT_NATIVE_LIBS)
                val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(androidNsIdx)
                b.putInt(nameIdx)
                b.putInt(-1)
                b.putShort(8.toShort())
                b.put(0.toByte())
                b.put(TYPE_INT_BOOLEAN.toByte())
                b.putInt(-1)
                attrsToInject.add(RawAttribute(ATTR_EXTRACT_NATIVE_LIBS, b.array()))
            }
            if (!applicationHasUsesCleartextTraffic) {
                val nameIdx = ensureAttrResIdIndex("usesCleartextTraffic", ATTR_USES_CLEARTEXT_TRAFFIC)
                val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(androidNsIdx)
                b.putInt(nameIdx)
                b.putInt(-1)
                b.putShort(8.toShort())
                b.put(0.toByte())
                b.put(TYPE_INT_BOOLEAN.toByte())
                b.putInt(-1)
                attrsToInject.add(RawAttribute(ATTR_USES_CLEARTEXT_TRAFFIC, b.array()))
            }
            if (!applicationHasComponentFactory) {
                val nameIdx = ensureAttrResIdIndex("appComponentFactory", ATTR_APP_COMPONENT_FACTORY)
                val valIdx = getOrAppendStringIndex(LJM_COMPONENT_FACTORY)
                val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(androidNsIdx)
                b.putInt(nameIdx)
                b.putInt(valIdx)
                b.putShort(8.toShort())
                b.put(0.toByte())
                b.put(TYPE_STRING.toByte())
                b.putInt(valIdx)
                attrsToInject.add(RawAttribute(ATTR_APP_COMPONENT_FACTORY, b.array()))
            }
        }

        // 5. 序列化新的 UTF-16LE StringPool 并组装完整 AXML
        val newStringPoolBytes = buildUtf16StringPoolChunk(strings)
        val outStream = ByteArrayOutputStream(rawAxml.size + 4096)

        // 写入 AXML 头部（0 until stringPoolOffset）
        outStream.write(rawAxml, 0, stringPoolOffset)
        // 写入新的 StringPool
        outStream.write(newStringPoolBytes)

        // 按块写入 StringPool 之后的所有块
        var chunkCursor = stringPoolOffset + stringPoolSize
        while (chunkCursor + 8 <= totalSize) {
            val cSize = buf.getInt(chunkCursor + 4)
            if (cSize <= 0 || chunkCursor + cSize > totalSize) {
                outStream.write(rawAxml, chunkCursor, totalSize - chunkCursor)
                break
            }

            when {
                chunkCursor == resourceMapOffset && updatedResourceMap.size != resourceMap.size -> {
                    val newResMapChunkSize = 8 + updatedResourceMap.size * 4
                    val rmBuf = ByteBuffer.allocate(newResMapChunkSize).order(ByteOrder.LITTLE_ENDIAN)
                    rmBuf.putShort(RES_XML_RESOURCE_MAP_TYPE.toShort())
                    rmBuf.putShort(8.toShort())
                    rmBuf.putInt(newResMapChunkSize)
                    for (resId in updatedResourceMap) {
                        rmBuf.putInt(resId)
                    }
                    outStream.write(rmBuf.array())
                }

                chunkCursor == applicationChunkOffset && attrsToInject.isNotEmpty() -> {
                    val attrStart = (buf.getShort(chunkCursor + 24).toInt() and 0xFFFF)
                    val attrSize = (buf.getShort(chunkCursor + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                    val attrCount = (buf.getShort(chunkCursor + 28).toInt() and 0xFFFF)
                    val headerAndExtSize = 16 + attrStart

                    val allAttrs = ArrayList<RawAttribute>(attrCount + attrsToInject.size)
                    for (i in 0 until attrCount) {
                        val aOff = chunkCursor + headerAndExtSize + i * attrSize
                        val nameIdx = buf.getInt(aOff + 4)
                        val rId = if (nameIdx in updatedResourceMap.indices) updatedResourceMap[nameIdx] else 0
                        val rawBytes = ByteArray(attrSize)
                        System.arraycopy(rawAxml, aOff, rawBytes, 0, attrSize)
                        allAttrs.add(RawAttribute(rId, rawBytes, i))
                    }
                    for (inj in attrsToInject) {
                        val padded = if (attrSize == 20) {
                            inj.bytes
                        } else {
                            ByteArray(attrSize).also { System.arraycopy(inj.bytes, 0, it, 0, 20) }
                        }
                        allAttrs.add(RawAttribute(inj.resId, padded, -1))
                    }

                    // AXML 规范要求具有 ResourceId 的属性必须按 resId 无符号升序排列，无 resId (0) 排在末尾
                    allAttrs.sortWith { a, b ->
                        val keyA = if (a.resId == 0) Long.MAX_VALUE else (a.resId.toLong() and 0xFFFFFFFFL)
                        val keyB = if (b.resId == 0) Long.MAX_VALUE else (b.resId.toLong() and 0xFFFFFFFFL)
                        keyA.compareTo(keyB)
                    }

                    val oldToNewIndex = IntArray(attrCount) { it }
                    for (newIdx in allAttrs.indices) {
                        val origIdx = allAttrs[newIdx].origIndex
                        if (origIdx in 0 until attrCount) {
                            oldToNewIndex[origIdx] = newIdx
                        }
                    }

                    val newAttrCount = allAttrs.size
                    val tailOffsetInChunk = headerAndExtSize + attrCount * attrSize
                    val tailSize = (cSize - tailOffsetInChunk).coerceAtLeast(0)
                    val newChunkSize = headerAndExtSize + newAttrCount * attrSize + tailSize
                    val appChunk = ByteArray(newChunkSize)

                    System.arraycopy(rawAxml, chunkCursor, appChunk, 0, headerAndExtSize)
                    var writePos = headerAndExtSize
                    for (attr in allAttrs) {
                        System.arraycopy(attr.bytes, 0, appChunk, writePos, attrSize)
                        writePos += attrSize
                    }
                    if (tailSize > 0) {
                        System.arraycopy(rawAxml, chunkCursor + tailOffsetInChunk, appChunk, writePos, tailSize)
                    }

                    val appBuf = ByteBuffer.wrap(appChunk).order(ByteOrder.LITTLE_ENDIAN)
                    appBuf.putInt(4, newChunkSize)
                    appBuf.putShort(28, newAttrCount.toShort())
                    for (specialOff in intArrayOf(30, 32, 34)) {
                        val idx1Based = appBuf.getShort(specialOff).toInt() and 0xFFFF
                        if (idx1Based in 1..attrCount) {
                            val newIdx1Based = oldToNewIndex[idx1Based - 1] + 1
                            appBuf.putShort(specialOff, newIdx1Based.toShort())
                        }
                    }
                    outStream.write(appChunk)
                }

                else -> {
                    outStream.write(rawAxml, chunkCursor, cSize)
                }
            }

            chunkCursor += cSize
        }

        val outBytes = outStream.toByteArray()
        ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, outBytes.size)

        return ManifestPatchResult(
            manifestBytes = outBytes,
            detectedOrigPkg = detectedOrigPkg,
            origAppComponentFactory = origAppComponentFactory,
            launcherActivityName = detectedLauncherActivity,
            authorityMap = authorityMap,
            permissionMap = permissionMap
        )
    }

    private fun expandClassName(name: String, origPkg: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return trimmed
        return when {
            trimmed.startsWith(".") -> "$origPkg$trimmed"
            !trimmed.contains(".") -> "$origPkg.$trimmed"
            else -> trimmed
        }
    }

    private fun rewritePermissionName(
        perm: String,
        origPkg: String,
        newPkg: String,
        cloneSuffix: String
    ): String {
        return if (perm.contains(origPkg)) {
            perm.replace(origPkg, newPkg)
        } else {
            "$perm.$cloneSuffix"
        }
    }

    private fun rewriteProcessName(
        proc: String,
        origPkg: String,
        newPkg: String,
        cloneSuffix: String
    ): String {
        return when {
            proc.startsWith(":") -> proc
            proc.startsWith(origPkg) -> newPkg + proc.removePrefix(origPkg)
            else -> "$proc.$cloneSuffix"
        }
    }

    /**
     * 解析 AXML 的 RES_STRING_POOL_TYPE 块（兼容 UTF-8 与 UTF-16LE 两种编码格式）
     */
    private fun parseStringPool(buf: ByteBuffer, chunkStart: Int, chunkSize: Int): List<String> {
        val stringCount = buf.getInt(chunkStart + 8)
        val flags = buf.getInt(chunkStart + 16)
        val stringsStart = buf.getInt(chunkStart + 20)
        val isUtf8 = (flags and UTF8_FLAG) != 0

        val offsetsBase = chunkStart + 28
        val poolDataBase = chunkStart + stringsStart
        val chunkEnd = chunkStart + chunkSize

        val result = ArrayList<String>(stringCount.coerceAtLeast(0))
        for (i in 0 until stringCount) {
            val relOffset = buf.getInt(offsetsBase + i * 4)
            var pos = poolDataBase + relOffset
            if (pos < chunkStart || pos >= chunkEnd) {
                result.add("")
                continue
            }

            if (isUtf8) {
                val b0 = buf.get(pos).toInt() and 0xFF
                pos += if ((b0 and 0x80) != 0) 2 else 1
                val l0 = buf.get(pos).toInt() and 0xFF
                val utf8ByteLen: Int
                if ((l0 and 0x80) != 0) {
                    val l1 = buf.get(pos + 1).toInt() and 0xFF
                    utf8ByteLen = ((l0 and 0x7F) shl 8) or l1
                    pos += 2
                } else {
                    utf8ByteLen = l0
                    pos += 1
                }
                val safeLen = utf8ByteLen.coerceIn(0, (chunkEnd - pos).coerceAtLeast(0))
                val bytes = ByteArray(safeLen)
                for (k in 0 until safeLen) {
                    bytes[k] = buf.get(pos + k)
                }
                result.add(String(bytes, Charsets.UTF_8))
            } else {
                val u0 = buf.getShort(pos).toInt() and 0xFFFF
                val charLen: Int
                if ((u0 and 0x8000) != 0) {
                    val u1 = buf.getShort(pos + 2).toInt() and 0xFFFF
                    charLen = ((u0 and 0x7FFF) shl 16) or u1
                    pos += 4
                } else {
                    charLen = u0
                    pos += 2
                }
                val byteLen = (charLen * 2).coerceIn(0, (chunkEnd - pos).coerceAtLeast(0))
                val bytes = ByteArray(byteLen)
                for (k in 0 until byteLen) {
                    bytes[k] = buf.get(pos + k)
                }
                result.add(String(bytes, Charsets.UTF_16LE))
            }
        }
        return result
    }

    /**
     * 将字符串列表编码为标准 UTF-16LE 的 RES_STRING_POOL_TYPE 块（4字节对齐）
     */
    private fun buildUtf16StringPoolChunk(strings: List<String>): ByteArray {
        val stringCount = strings.size
        val offsets = IntArray(stringCount)
        val dataOut = ByteArrayOutputStream()

        for (i in 0 until stringCount) {
            offsets[i] = dataOut.size()
            val str = strings[i]
            val charLen = str.length
            if (charLen < 0x8000) {
                dataOut.write(charLen and 0xFF)
                dataOut.write((charLen shr 8) and 0xFF)
            } else {
                val high = 0x8000 or ((charLen shr 16) and 0x7FFF)
                val low = charLen and 0xFFFF
                dataOut.write(high and 0xFF)
                dataOut.write((high shr 8) and 0xFF)
                dataOut.write(low and 0xFF)
                dataOut.write((low shr 8) and 0xFF)
            }
            val utf16Bytes = str.toByteArray(Charsets.UTF_16LE)
            dataOut.write(utf16Bytes)
            dataOut.write(0)
            dataOut.write(0)
        }

        while (dataOut.size() % 4 != 0) {
            dataOut.write(0)
        }

        val stringDataBytes = dataOut.toByteArray()
        val headerSize = 28
        val stringsStart = headerSize + stringCount * 4
        val totalChunkSize = stringsStart + stringDataBytes.size

        val chunkBuf = ByteBuffer.allocate(totalChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        chunkBuf.putShort(RES_STRING_POOL_TYPE.toShort())
        chunkBuf.putShort(headerSize.toShort())
        chunkBuf.putInt(totalChunkSize)
        chunkBuf.putInt(stringCount)
        chunkBuf.putInt(0)
        chunkBuf.putInt(0)
        chunkBuf.putInt(stringsStart)
        chunkBuf.putInt(0)

        for (off in offsets) {
            chunkBuf.putInt(off)
        }
        chunkBuf.put(stringDataBytes)
        return chunkBuf.array()
    }
}
