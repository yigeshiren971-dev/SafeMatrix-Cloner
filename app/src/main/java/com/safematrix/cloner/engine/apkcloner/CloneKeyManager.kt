package com.safematrix.cloner.engine.apkcloner

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import android.util.Base64

/**
 * 灵境矩阵 · 一分身一证书签名密钥管理器
 *
 * 核心作用：
 * Android 8.0 ~ 15 系统的底层 `Settings.Secure.ANDROID_ID` (SSAID) 以及 `MediaDrm` 硬件唯一标识，
 * 是由系统内核/SettingsProvider 根据 `(应用包名 + 签名证书公钥指纹)` 组合派生计算的。
 *
 * 为每个分身实例 (#1, #2, #3...) 生成并持久化绑定独立的 RSA-2048 签名证书：
 * 1. 确保同一分身后续覆盖更新时签名一致；
 * 2. 确保不同分身之间拥有系统原生级别完全不同的 ANDROID_ID 与 KeyStore 隔离域，彻底杜绝同设备多账号关联与互顶！
 */
object CloneKeyManager {

    data class CloneSigningCredentials(
        val privateKey: PrivateKey,
        val certificate: X509Certificate
    )

    private val credentialsCache = mutableMapOf<String, CloneSigningCredentials>()

    @Synchronized
    fun getOrCreateCredentials(
        context: Context,
        cloneId: String,
        clonePackageName: String,
        instanceIndex: Int
    ): CloneSigningCredentials {
        credentialsCache[cloneId]?.let { return it }

        val keyStoreDir = File(context.filesDir, ".sys_rt_env/keys").apply { mkdirs() }
        val safeFileName = cloneId.replace(Regex("[^a-zA-Z0-9._-]"), "_") + ".json"
        val keyFile = File(keyStoreDir, safeFileName)

        if (keyFile.exists()) {
            try {
                val json = JSONObject(keyFile.readText())
                val privBytes = Base64.decode(json.getString("privateKey"), Base64.NO_WRAP)
                val certBytes = Base64.decode(json.getString("certificate"), Base64.NO_WRAP)

                val kf = KeyFactory.getInstance("RSA")
                val privateKey = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                val cf = CertificateFactory.getInstance("X.509")
                val certificate = cf.generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate

                val creds = CloneSigningCredentials(privateKey, certificate)
                credentialsCache[cloneId] = creds
                return creds
            } catch (_: Throwable) {
                // 若文件损坏则重新生成
            }
        }

        // 生成专属 RSA-2048 密钥对
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val commonName = "LingJingMatrix_${clonePackageName}_$instanceIndex"
        val serialSeed = MessageDigest.getInstance("SHA-256")
            .digest("$cloneId:$clonePackageName:$instanceIndex".toByteArray())
            .take(8)
            .toByteArray()
        val serialNumber = BigInteger(1, serialSeed).max(BigInteger.ONE)

        val certDer = generateSelfSignedX509Der(
            publicKey = keyPair.public,
            privateKey = keyPair.private,
            commonName = commonName,
            serialNumber = serialNumber
        )

        val cf = CertificateFactory.getInstance("X.509")
        val certificate = cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

        try {
            val json = JSONObject().apply {
                put("privateKey", Base64.encodeToString(keyPair.private.encoded, Base64.NO_WRAP))
                put("certificate", Base64.encodeToString(certDer, Base64.NO_WRAP))
            }
            keyFile.writeText(json.toString())
        } catch (_: Throwable) {
        }

        val creds = CloneSigningCredentials(keyPair.private, certificate)
        credentialsCache[cloneId] = creds
        return creds
    }

    /**
     * 纯标准 ASN.1 DER 编码生成自签名 X.509 v3 证书（零第三方库依赖）
     */
    private fun generateSelfSignedX509Der(
        publicKey: PublicKey,
        privateKey: PrivateKey,
        commonName: String,
        serialNumber: BigInteger
    ): ByteArray {
        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
        val sigAlgId = derSequence(
            byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B),
            byteArrayOf(0x05, 0x00)
        )

        // Version v3: [0] EXPLICIT INTEGER 2
        val versionExplicit = byteArrayOf(0xA0.toByte(), 0x03, 0x02, 0x01, 0x02)

        // SerialNumber: INTEGER
        val serialBytes = derInteger(serialNumber)

        // X.500 Name: CN=<commonName> (OID 2.5.4.3)
        val cnAttrTypeAndVal = derSequence(
            byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03),
            derUtf8String(commonName)
        )
        val x500Name = derSequence(derSet(cnAttrTypeAndVal))

        // Validity: 2024-01-01 00:00:00Z ~ 2049-12-31 23:59:59Z
        val validity = derSequence(
            derUtcTime("240101000000Z"),
            derUtcTime("491231235959Z")
        )

        // SubjectPublicKeyInfo (直接复用标准 PublicKey.getEncoded())
        val spki = publicKey.encoded

        // TBSCertificate
        val tbsCertificate = derSequence(
            versionExplicit,
            serialBytes,
            sigAlgId,
            x500Name,
            validity,
            x500Name,
            spki
        )

        // 使用 SHA256withRSA 对 TBSCertificate 签名
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(tbsCertificate)
        val signatureBytes = signer.sign()

        // Certificate ::= SEQUENCE { tbsCertificate, signatureAlgorithm, BIT STRING signatureValue }
        return derSequence(
            tbsCertificate,
            sigAlgId,
            derBitString(signatureBytes)
        )
    }

    private fun derSequence(vararg elements: ByteArray): ByteArray {
        val body = concat(*elements)
        return derTlv(0x30, body)
    }

    private fun derSet(vararg elements: ByteArray): ByteArray {
        val body = concat(*elements)
        return derTlv(0x31, body)
    }

    private fun derInteger(value: BigInteger): ByteArray {
        return derTlv(0x02, value.toByteArray())
    }

    private fun derUtf8String(str: String): ByteArray {
        return derTlv(0x0C, str.toByteArray(Charsets.UTF_8))
    }

    private fun derUtcTime(timeAscii: String): ByteArray {
        return derTlv(0x17, timeAscii.toByteArray(Charsets.US_ASCII))
    }

    private fun derBitString(bits: ByteArray): ByteArray {
        val body = ByteArray(bits.size + 1)
        body[0] = 0x00 // 0 unused bits
        System.arraycopy(bits, 0, body, 1, bits.size)
        return derTlv(0x03, body)
    }

    private fun derTlv(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = value.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(value)
        return out.toByteArray()
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val res = ByteArray(total)
        var pos = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, res, pos, arr.size)
            pos += arr.size
        }
        return res
    }
}
