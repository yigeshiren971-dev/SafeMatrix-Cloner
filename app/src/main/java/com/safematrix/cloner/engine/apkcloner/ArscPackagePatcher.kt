package com.safematrix.cloner.engine.apkcloner

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 灵境矩阵 · Android 资源索引表 (resources.arsc) 包名同步引擎
 *
 * 在 `resources.arsc` 的 `ResTable_package` (chunkType = 0x0200, id = 0x7f) 结构中，
 * 偏移量 +12 处是固定长度 256 字节 (`uint16_t name[128]`) 的 UTF-16LE 包名字段。
 * 原地将其同步更新为分身包名 `newPkg`：
 * 1. 不改变 `resources.arsc` 的任何字节长度与偏移量；
 * 2. 确保应用内通过 `getResources().getIdentifier(name, type, context.getPackageName())` 动态查找资源时 100% 命中。
 */
object ArscPackagePatcher {

    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200

    fun patchArscPackageName(
        rawArsc: ByteArray,
        origPkg: String,
        newPkg: String
    ): ByteArray {
        if (rawArsc.size < 12 || newPkg.length >= 128) return rawArsc

        val buf = ByteBuffer.wrap(rawArsc).order(ByteOrder.LITTLE_ENDIAN)
        val tableType = buf.getShort(0).toInt() and 0xFFFF
        if (tableType != RES_TABLE_TYPE) return rawArsc

        val headerSize = buf.getShort(2).toInt() and 0xFFFF
        val totalSize = buf.getInt(4).coerceAtMost(rawArsc.size)

        var offset = headerSize
        while (offset + 8 <= totalSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize <= 0 || offset + chunkSize > totalSize) break

            if (chunkType == RES_TABLE_PACKAGE_TYPE && offset + 268 <= totalSize) {
                val pkgId = buf.getInt(offset + 8)
                if (pkgId == 0x7F) {
                    val nameStart = offset + 12
                    val existingName = readFixedUtf16String(rawArsc, nameStart, 128)
                    if (existingName == origPkg || existingName.isNotEmpty()) {
                        writeFixedUtf16String(rawArsc, nameStart, 128, newPkg)
                    }
                }
            }
            offset += chunkSize
        }

        return rawArsc
    }

    private fun readFixedUtf16String(bytes: ByteArray, start: Int, maxChars: Int): String {
        val sb = StringBuilder()
        for (i in 0 until maxChars) {
            val pos = start + i * 2
            if (pos + 1 >= bytes.size) break
            val ch = ((bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)).toChar()
            if (ch == '\u0000') break
            sb.append(ch)
        }
        return sb.toString()
    }

    private fun writeFixedUtf16String(bytes: ByteArray, start: Int, maxChars: Int, value: String) {
        // 先将固定 256 字节清零
        for (i in 0 until maxChars * 2) {
            if (start + i < bytes.size) {
                bytes[start + i] = 0
            }
        }
        val utf16 = value.toByteArray(Charsets.UTF_16LE)
        val copyLen = utf16.size.coerceAtMost((maxChars - 1) * 2)
        System.arraycopy(utf16, 0, bytes, start, copyLen)
    }
}
