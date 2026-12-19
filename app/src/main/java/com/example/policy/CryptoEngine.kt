package com.example.policy

import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SealedDeviceArmor(
    val adminFingerprint: String,
    val sealedEnvelopeJson: String,
)

object CryptoEngine {

    private const val ALGORITHM = "EC"
    private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
    private const val CURVE_NAME = "secp256r1"
    private const val ECIES_SALT_BYTES = 16
    private const val ECIES_IV_BYTES = 12
    private const val AES_GCM_TAG_BITS = 128

    const val CONTEXT_DEVICE_ENROLLMENT = "WorkGuard-ECIES-P256-DeviceEnroll-v2"
    const val CONTEXT_REMOTE_DIRECTIVE = "WorkGuard-ECIES-P256-Directive-v2"

    private val secureRandom by lazy { SecureRandom() }

    fun generateKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance(ALGORITHM)
        kpg.initialize(ECGenParameterSpec(CURVE_NAME))
        return kpg.generateKeyPair()
    }

    fun exportPublicKey(publicKey: PublicKey): String {
        return Base64.encodeToString(publicKey.encoded, Base64.NO_WRAP)
    }

    fun importPublicKey(publicKeyBase64: String): PublicKey {
        val keyBytes = Base64.decode(publicKeyBase64.trim(), Base64.DEFAULT)
        val keySpec = X509EncodedKeySpec(keyBytes)
        val keyFactory = KeyFactory.getInstance(ALGORITHM)
        return keyFactory.generatePublic(keySpec)
    }

    fun exportPrivateKey(privateKey: PrivateKey): String {
        return Base64.encodeToString(privateKey.encoded, Base64.NO_WRAP)
    }

    fun importPrivateKey(privateKeyBase64: String): PrivateKey {
        val keyBytes = Base64.decode(privateKeyBase64.trim(), Base64.DEFAULT)
        val keySpec = PKCS8EncodedKeySpec(keyBytes)
        val keyFactory = KeyFactory.getInstance(ALGORITHM)
        return keyFactory.generatePrivate(keySpec)
    }

    fun computeFingerprint(publicKey: PublicKey): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(publicKey.encoded)
        return hash.joinToString(":") { "%02X".format(it) }
    }

    fun computeSha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(data)
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun sign(payload: String, privateKey: PrivateKey): String {
        val signature = Signature.getInstance(SIGNATURE_ALGORITHM)
        signature.initSign(privateKey)
        signature.update(payload.toByteArray(Charsets.UTF_8))
        val signatureBytes = signature.sign()
        return Base64.encodeToString(signatureBytes, Base64.NO_WRAP)
    }

    fun verify(payload: String, signatureBase64: String, publicKey: PublicKey): Boolean {
        return try {
            val signature = Signature.getInstance(SIGNATURE_ALGORITHM)
            signature.initVerify(publicKey)
            signature.update(payload.toByteArray(Charsets.UTF_8))
            val signatureBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT)
            signature.verify(signatureBytes)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Encrypts [plaintext] strictly for [recipientPublicKey] using ECIES:
     * Ephemeral ECDH (secp256r1) + HKDF-SHA256 + AES-256-GCM (domain-separated by [contextInfo]).
     * Every invocation generates a fresh ephemeral keypair, salt, and IV so transporters
     * cannot correlate ciphertexts or inspect plaintext device identifiers.
     */
    fun sealForPublicKey(
        plaintext: String,
        recipientPublicKey: PublicKey,
        contextInfo: String,
    ): String {
        val ephemeralPair = generateKeyPair()
        val keyAgreement = KeyAgreement.getInstance("ECDH")
        keyAgreement.init(ephemeralPair.private)
        keyAgreement.doPhase(recipientPublicKey, true)
        val sharedSecret = keyAgreement.generateSecret()

        val salt = ByteArray(ECIES_SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(ECIES_IV_BYTES).also { secureRandom.nextBytes(it) }
        val infoBytes = contextInfo.toByteArray(Charsets.UTF_8)
        val aesKeyBytes = hkdfSha256(sharedSecret, salt, infoBytes, 32)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKeyBytes, "AES"), GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        cipher.updateAAD(infoBytes)
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val envelope = JSONObject()
        envelope.put("v", 2)
        envelope.put("epk", exportPublicKey(ephemeralPair.public))
        envelope.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
        envelope.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
        envelope.put("ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        return envelope.toString()
    }

    /**
     * Decrypts a [sealedEnvelopeJson] produced by [sealForPublicKey] (or WebCrypto equivalent).
     * Throws on key mismatch, AAD/context mismatch, or authentication tag failure.
     */
    fun unsealWithPrivateKey(
        sealedEnvelopeJson: String,
        recipientPrivateKey: PrivateKey,
        contextInfo: String,
    ): String {
        val envelope = JSONObject(sealedEnvelopeJson)
        val version = envelope.optInt("v", 0)
        require(version == 2) { "Unsupported sealed envelope version: $version" }

        val ephemeralPublic = importPublicKey(envelope.getString("epk"))
        val salt = Base64.decode(envelope.getString("salt"), Base64.DEFAULT)
        val iv = Base64.decode(envelope.getString("iv"), Base64.DEFAULT)
        val ciphertext = Base64.decode(envelope.getString("ct"), Base64.DEFAULT)

        val keyAgreement = KeyAgreement.getInstance("ECDH")
        keyAgreement.init(recipientPrivateKey)
        keyAgreement.doPhase(ephemeralPublic, true)
        val sharedSecret = keyAgreement.generateSecret()

        val infoBytes = contextInfo.toByteArray(Charsets.UTF_8)
        val aesKeyBytes = hkdfSha256(sharedSecret, salt, infoBytes, 32)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKeyBytes, "AES"), GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        cipher.updateAAD(infoBytes)
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, Charsets.UTF_8)
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val extractMac = Mac.getInstance("HmacSHA256")
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        extractMac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = extractMac.doFinal(ikm)

        val expandMac = Mac.getInstance("HmacSHA256")
        val output = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
            expandMac.update(t)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            t = expandMac.doFinal()
            val toCopy = minOf(t.size, length - offset)
            System.arraycopy(t, 0, output, offset, toCopy)
            offset += toCopy
            counter++
        }
        return output
    }

    /**
     * Formats an OpenPGP-like armored text block for clipboard distribution.
     */
    fun createArmoredPolicyText(
        payloadJson: String,
        signatureBase64: String,
        publicKey: PublicKey
    ): String {
        val payloadBase64 = Base64.encodeToString(payloadJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val pubKeyBase64 = exportPublicKey(publicKey)
        val fingerprint = computeFingerprint(publicKey)

        return buildString {
            appendLine("-----BEGIN GUARDIAN SECURITY POLICY-----")
            appendLine("Version: 2.0")
            appendLine("Fingerprint: $fingerprint")
            appendLine("PubKey: $pubKeyBase64")
            appendLine("Payload: $payloadBase64")
            appendLine("Signature: $signatureBase64")
            appendLine("-----END GUARDIAN SECURITY POLICY-----")
        }
    }

    /**
     * Parses an OpenPGP-like armored text block from clipboard.
     */
    fun parseArmoredPolicyText(armoredText: String): SignedPolicyEnvelope? {
        val lines = armoredText.trim().lines()
        val startIndex = lines.indexOfFirst { it.contains("BEGIN GUARDIAN SECURITY POLICY") }
        val endIndex = lines.indexOfFirst { it.contains("END GUARDIAN SECURITY POLICY") }

        if (startIndex == -1 || endIndex == -1 || endIndex <= startIndex) {
            return null
        }

        var pubKeyBase64 = ""
        var payloadBase64 = ""
        var signatureBase64 = ""

        for (i in startIndex + 1 until endIndex) {
            val line = lines[i].trim()
            when {
                line.startsWith("PubKey:") -> pubKeyBase64 = line.substringAfter("PubKey:").trim()
                line.startsWith("Payload:") -> payloadBase64 = line.substringAfter("Payload:").trim()
                line.startsWith("Signature:") -> signatureBase64 = line.substringAfter("Signature:").trim()
            }
        }

        if (pubKeyBase64.isEmpty() || payloadBase64.isEmpty() || signatureBase64.isEmpty()) {
            return null
        }

        val payloadJson = try {
            String(Base64.decode(payloadBase64, Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) {
            return null
        }

        return SignedPolicyEnvelope(
            payloadJson = payloadJson,
            signatureBase64 = signatureBase64,
            adminPublicKeyBase64 = pubKeyBase64
        )
    }

    fun createArmoredDeviceEnrollment(
        sealedEnvelopeJson: String,
        adminFingerprint: String,
    ): String {
        val sealedB64 = Base64.encodeToString(sealedEnvelopeJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return buildString {
            appendLine("-----BEGIN WORKGUARD SEALED DEVICE-----")
            appendLine("Version: 2.0")
            appendLine("AdminFingerprint: $adminFingerprint")
            appendLine("Sealed: $sealedB64")
            appendLine("-----END WORKGUARD SEALED DEVICE-----")
        }
    }

    fun parseArmoredDeviceEnrollment(armoredText: String): SealedDeviceArmor? {
        val trimmed = armoredText.trim()
        // Also accept raw ECIES JSON directly
        if (trimmed.startsWith("{")) {
            val ok = runCatching {
                val obj = JSONObject(trimmed)
                obj.optInt("v", 0) == 2 && obj.has("epk") && obj.has("ct")
            }.getOrDefault(false)
            if (ok) {
                return SealedDeviceArmor(adminFingerprint = "", sealedEnvelopeJson = trimmed)
            }
        }

        val lines = trimmed.lines()
        val startIndex = lines.indexOfFirst { it.contains("BEGIN WORKGUARD SEALED DEVICE") }
        val endIndex = lines.indexOfFirst { it.contains("END WORKGUARD SEALED DEVICE") }
        if (startIndex == -1 || endIndex == -1 || endIndex <= startIndex) {
            return null
        }

        var adminFp = ""
        var sealedB64 = ""
        for (i in startIndex + 1 until endIndex) {
            val line = lines[i].trim()
            when {
                line.startsWith("AdminFingerprint:") -> adminFp = line.substringAfter("AdminFingerprint:").trim()
                line.startsWith("Sealed:") -> sealedB64 = line.substringAfter("Sealed:").trim()
            }
        }
        if (sealedB64.isBlank()) return null

        val sealedJson = runCatching {
            String(Base64.decode(sealedB64, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null

        return SealedDeviceArmor(
            adminFingerprint = adminFp,
            sealedEnvelopeJson = sealedJson,
        )
    }
}
