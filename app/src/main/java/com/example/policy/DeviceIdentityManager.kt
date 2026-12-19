package com.example.policy

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

data class DeviceIdentitySnapshot(
    val deviceId: String = "",
    val devicePublicKeyBase64: String = "",
    val deviceFingerprint: String = "",
    val deviceAlias: String = "",
    val createdAt: Long = 0L,
    val fingerprintSalt: String = "",
    val saltedHwFingerprint: String = "",
    val hardwareSecurityLevel: String = "SOFTWARE_FALLBACK",
    val hardwareKeyFingerprint: String = "",
    val isLockedByManagement: Boolean = false,
)

/**
 * Holds the device's persistent EC secp256r1 identity + optional StrongBox/TEE hardware-backed
 * attestation keypair and non-reversible salted hardware fingerprint:
 * 1) Seals device identity + anti-spam salted fingerprint strictly to the pinned Admin Public Key.
 * 2) Decrypts targeted remote-wipe directives sealed strictly to this device's public key.
 * 3) Locks device identity against modification/rotation while actively managed by an organization.
 */
object DeviceIdentityManager {

    private const val PREFS_NAME = "workguard_device_identity"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_DEV_PUB = "device_pub_b64"
    private const val KEY_DEV_PRIV = "device_priv_b64"
    private const val KEY_FP_SALT = "device_fp_salt_b64"
    private const val KEY_CREATED_AT = "created_at"
    private const val KEY_CONSUMED_DIRECTIVES = "consumed_directive_nonces"
    private const val MAX_CONSUMED_NONCES = 256

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val HW_KEY_ALIAS = "workguard_hw_attest_p256"

    const val HW_LEVEL_STRONGBOX = "STRONGBOX"
    const val HW_LEVEL_TEE = "TEE"
    const val HW_LEVEL_SOFTWARE = "SOFTWARE"
    const val HW_LEVEL_SOFTWARE_FALLBACK = "SOFTWARE_FALLBACK"

    private val secureRandom by lazy { SecureRandom() }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _snapshot = MutableStateFlow(DeviceIdentitySnapshot())
    val snapshot: StateFlow<DeviceIdentitySnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    private data class HardwareKeyContext(
        val keyPair: KeyPair?,
        val publicKeyBase64: String,
        val keyFingerprint: String,
        val securityLevel: String,
    )

    fun isIdentityLocked(context: Context): Boolean {
        val lock = runCatching { OrgPolicyLockStore.reloadFromDisk() }.getOrNull()
        val hasLock = lock?.activePolicyId?.isNotBlank() == true
        val hasPolicy = PolicyRepository.currentPolicy.value != null
        return hasLock || hasPolicy
    }

    @Synchronized
    fun ensureIdentity(context: Context): DeviceIdentitySnapshot {
        val app = context.applicationContext ?: context
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingId = prefs.getString(KEY_DEVICE_ID, null)
        val existingPub = prefs.getString(KEY_DEV_PUB, null)
        val existingPriv = prefs.getString(KEY_DEV_PRIV, null)
        val existingSalt = prefs.getString(KEY_FP_SALT, null)
        val existingCreated = prefs.getLong(KEY_CREATED_AT, 0L)

        if (!existingId.isNullOrBlank() && !existingPub.isNullOrBlank() && !existingPriv.isNullOrBlank()) {
            val restored = runCatching {
                KeyPair(
                    CryptoEngine.importPublicKey(existingPub),
                    CryptoEngine.importPrivateKey(existingPriv),
                )
            }.getOrNull()
            if (restored != null) {
                val saltB64 = if (!existingSalt.isNullOrBlank()) {
                    existingSalt
                } else {
                    generateSaltBase64().also { prefs.edit().putString(KEY_FP_SALT, it).apply() }
                }
                cachedKeyPair = restored
                val snap = buildSnapshot(
                    app = app,
                    deviceId = existingId,
                    keyPair = restored,
                    pubB64 = existingPub,
                    saltB64 = saltB64,
                    createdAt = existingCreated,
                )
                _snapshot.value = snap
                return snap
            }
        }

        return rotateIdentityLocked(app)
    }

    /**
     * Rotates the device identity & salt ONLY when the device is unmanaged or when explicitly called
     * by Downer exit cleanup ([forceOnExit] = true). While managed, identity & fingerprint remain immutable.
     */
    @Synchronized
    fun rotateIdentity(context: Context, forceOnExit: Boolean = false): DeviceIdentitySnapshot {
        val app = context.applicationContext ?: context
        if (!forceOnExit && isIdentityLocked(app)) {
            return ensureIdentity(app)
        }
        return rotateIdentityLocked(app)
    }

    private fun rotateIdentityLocked(app: Context): DeviceIdentitySnapshot {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            if (ks.containsAlias(HW_KEY_ALIAS)) {
                ks.deleteEntry(HW_KEY_ALIAS)
            }
        }

        val keyPair = CryptoEngine.generateKeyPair()
        val pubB64 = CryptoEngine.exportPublicKey(keyPair.public)
        val privB64 = CryptoEngine.exportPrivateKey(keyPair.private)
        val newId = "wgdev-${UUID.randomUUID()}"
        val newSalt = generateSaltBase64()
        val now = System.currentTimeMillis()
        cachedKeyPair = keyPair

        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_ID, newId)
            .putString(KEY_DEV_PUB, pubB64)
            .putString(KEY_DEV_PRIV, privB64)
            .putString(KEY_FP_SALT, newSalt)
            .putLong(KEY_CREATED_AT, now)
            .remove(KEY_CONSUMED_DIRECTIVES)
            .commit()

        val snap = buildSnapshot(
            app = app,
            deviceId = newId,
            keyPair = keyPair,
            pubB64 = pubB64,
            saltB64 = newSalt,
            createdAt = now,
        )
        _snapshot.value = snap
        return snap
    }

    private fun buildSnapshot(
        app: Context,
        deviceId: String,
        keyPair: KeyPair,
        pubB64: String,
        saltB64: String,
        createdAt: Long,
    ): DeviceIdentitySnapshot {
        val hw = ensureHardwareAttestationKey()
        val saltedHwFp = computeSaltedHardwareFingerprint(
            app = app,
            saltB64 = saltB64,
            devicePubB64 = pubB64,
            hardwarePubB64 = hw.publicKeyBase64,
        )
        return DeviceIdentitySnapshot(
            deviceId = deviceId,
            devicePublicKeyBase64 = pubB64,
            deviceFingerprint = CryptoEngine.computeFingerprint(keyPair.public),
            deviceAlias = defaultDeviceAlias(),
            createdAt = createdAt,
            fingerprintSalt = saltB64,
            saltedHwFingerprint = saltedHwFp,
            hardwareSecurityLevel = hw.securityLevel,
            hardwareKeyFingerprint = hw.keyFingerprint,
            isLockedByManagement = isIdentityLocked(app),
        )
    }

    private fun ensureHardwareAttestationKey(): HardwareKeyContext {
        val loaded = runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            if (ks.containsAlias(HW_KEY_ALIAS)) {
                val entry = ks.getEntry(HW_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                if (entry != null) {
                    KeyPair(entry.certificate.publicKey, entry.privateKey)
                } else null
            } else null
        }.getOrNull()

        val hwPair = loaded ?: generateHardwareAttestationKey()
        if (hwPair == null) {
            return HardwareKeyContext(
                keyPair = null,
                publicKeyBase64 = "",
                keyFingerprint = "",
                securityLevel = HW_LEVEL_SOFTWARE_FALLBACK,
            )
        }

        val secLevel = inspectHardwareSecurityLevel(hwPair.private)
        val pubB64 = CryptoEngine.exportPublicKey(hwPair.public)
        val fp = CryptoEngine.computeFingerprint(hwPair.public)
        return HardwareKeyContext(
            keyPair = hwPair,
            publicKeyBase64 = pubB64,
            keyFingerprint = fp,
            securityLevel = secLevel,
        )
    }

    private fun generateHardwareAttestationKey(): KeyPair? {
        fun tryGenerate(useStrongBox: Boolean): KeyPair {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            val builder = KeyGenParameterSpec.Builder(
                HW_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
            if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setIsStrongBoxBacked(true)
            }
            kpg.initialize(builder.build())
            return kpg.generateKeyPair()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sb = runCatching { tryGenerate(useStrongBox = true) }
            if (sb.isSuccess) return sb.getOrNull()
            if (sb.exceptionOrNull() !is StrongBoxUnavailableException) {
                // Retry once without StrongBox even on vendor wrapper exceptions
                return runCatching { tryGenerate(useStrongBox = false) }.getOrNull()
            }
        }
        return runCatching { tryGenerate(useStrongBox = false) }.getOrNull()
    }

    private fun inspectHardwareSecurityLevel(privateKey: PrivateKey): String {
        return runCatching {
            val kf = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
            val info = kf.getKeySpec(privateKey, KeyInfo::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (info.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> HW_LEVEL_STRONGBOX
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> HW_LEVEL_TEE
                    else -> HW_LEVEL_SOFTWARE
                }
            } else {
                @Suppress("DEPRECATION")
                if (info.isInsideSecureHardware) HW_LEVEL_TEE else HW_LEVEL_SOFTWARE
            }
        }.getOrDefault(HW_LEVEL_SOFTWARE_FALLBACK)
    }

    private fun generateSaltBase64(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /**
     * Collects device platform traits strictly in memory and compresses them through a salted SHA-256
     * digest tied to [devicePubB64] and [hardwarePubB64]. Raw device identifiers are NEVER stored
     * in enrollment payloads or exposed to administrators.
     */
    @SuppressLint("HardwareIds")
    private fun computeSaltedHardwareFingerprint(
        app: Context,
        saltB64: String,
        devicePubB64: String,
        hardwarePubB64: String,
    ): String {
        val androidId = runCatching {
            Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val abis = Build.SUPPORTED_ABIS?.joinToString(",").orEmpty()
        val rawCanonical = listOf(
            androidId,
            Build.MANUFACTURER.orEmpty(),
            Build.BRAND.orEmpty(),
            Build.MODEL.orEmpty(),
            Build.DEVICE.orEmpty(),
            Build.HARDWARE.orEmpty(),
            Build.BOARD.orEmpty(),
            Build.PRODUCT.orEmpty(),
            abis,
            Runtime.getRuntime().availableProcessors().toString(),
            hardwarePubB64,
        ).joinToString("|")
        val input = "WG-HW-FP-V1|$saltB64|$devicePubB64|$rawCanonical".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun buildHardwareBindingStatement(
        deviceId: String,
        devicePublicKey: String,
        saltedHwFingerprint: String,
        fingerprintSalt: String,
        hardwareSecurityLevel: String,
    ): String {
        return "WG-HW-BIND-V2|$deviceId|$devicePublicKey|$saltedHwFingerprint|$fingerprintSalt|$hardwareSecurityLevel"
    }

    private fun signWithHardwareKey(privateKey: PrivateKey, message: String): String? {
        return runCatching {
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initSign(privateKey)
            sig.update(message.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
        }.getOrNull()
    }

    fun computeAcceptanceReceiptCode(
        adminFingerprint: String,
        policyVersion: Long,
        deviceFingerprint: String,
        saltedHwFingerprint: String,
        acceptedAtEpochMs: Long,
    ): String {
        val raw = "WG-ACCEPT-V2|$adminFingerprint|$policyVersion|$deviceFingerprint|$saltedHwFingerprint|$acceptedAtEpochMs"
        val hex = CryptoEngine.computeSha256(raw.toByteArray(Charsets.UTF_8)).uppercase()
        return hex.take(16).chunked(4).joinToString("-")
    }

    fun exportSealedEnrollmentJson(
        context: Context,
        adminPublicKeyBase64: String,
        policyVersion: Long = 0L,
        isDeviceOwner: Boolean = false,
        customAlias: String = "",
    ): Result<Pair<String, String>> = runCatching {
        val app = context.applicationContext ?: context
        val snap = ensureIdentity(app)
        val hw = ensureHardwareAttestationKey()
        val acceptedAt = PolicyRepository.syncState.value.acceptedAtEpochMs
        val bindingMessage = buildHardwareBindingStatement(
            deviceId = snap.deviceId,
            devicePublicKey = snap.devicePublicKeyBase64,
            saltedHwFingerprint = snap.saltedHwFingerprint,
            fingerprintSalt = snap.fingerprintSalt,
            hardwareSecurityLevel = hw.securityLevel,
        )
        val hwSignature = hw.keyPair?.private?.let { signWithHardwareKey(it, bindingMessage) }.orEmpty()

        val adminPub: PublicKey = CryptoEngine.importPublicKey(adminPublicKeyBase64)
        val adminFp = CryptoEngine.computeFingerprint(adminPub)
        val payload = DeviceEnrollmentPayload(
            schemaVersion = SecurityPolicy.CURRENT_SCHEMA_VERSION,
            deviceId = snap.deviceId,
            devicePublicKey = snap.devicePublicKeyBase64,
            deviceFingerprint = snap.deviceFingerprint,
            deviceAlias = customAlias.ifBlank { snap.deviceAlias },
            createdAt = System.currentTimeMillis(),
            nonce = UUID.randomUUID().toString(),
            policyVersion = policyVersion,
            isDeviceOwner = isDeviceOwner,
            fingerprintSalt = snap.fingerprintSalt,
            saltedHwFingerprint = snap.saltedHwFingerprint,
            hardwareSecurityLevel = hw.securityLevel,
            hardwareKeyFingerprint = hw.keyFingerprint,
            hardwarePublicKey = hw.publicKeyBase64,
            hardwareBindingSignature = hwSignature,
            acceptedAtEpochMs = acceptedAt,
        )
        val payloadJson = json.encodeToString(payload)
        val sealedJson = CryptoEngine.sealForPublicKey(
            plaintext = payloadJson,
            recipientPublicKey = adminPub,
            contextInfo = CryptoEngine.CONTEXT_DEVICE_ENROLLMENT,
        )
        Pair(sealedJson, adminFp)
    }

    fun exportArmoredSealedEnrollment(
        context: Context,
        adminPublicKeyBase64: String,
        policyVersion: Long = 0L,
        isDeviceOwner: Boolean = false,
        customAlias: String = "",
    ): Result<String> {
        return exportSealedEnrollmentJson(
            context = context,
            adminPublicKeyBase64 = adminPublicKeyBase64,
            policyVersion = policyVersion,
            isDeviceOwner = isDeviceOwner,
            customAlias = customAlias,
        ).map { (sealedJson, adminFp) ->
            CryptoEngine.createArmoredDeviceEnrollment(sealedJson, adminFp)
        }
    }

    /**
     * Attempts to unseal an ECIES-encrypted directive using this device's private key.
     * Returns null quietly if this directive was meant for a different device (AEAD verification fails).
     */
    fun tryDecryptDirectiveForThisDevice(
        context: Context,
        sealedDirectiveJson: String,
        expectedAdminFingerprint: String,
    ): RemoteWipeDirective? {
        val snap = ensureIdentity(context)
        val keyPair = cachedKeyPair ?: return null
        val plain = runCatching {
            CryptoEngine.unsealWithPrivateKey(
                sealedEnvelopeJson = sealedDirectiveJson,
                recipientPrivateKey = keyPair.private,
                contextInfo = CryptoEngine.CONTEXT_REMOTE_DIRECTIVE,
            )
        }.getOrNull() ?: return null

        val directive = runCatching { json.decodeFromString<RemoteWipeDirective>(plain) }.getOrNull()
            ?: return null

        if (directive.schemaVersion < SecurityPolicy.CURRENT_SCHEMA_VERSION) return null
        if (directive.targetDeviceId != snap.deviceId) return null
        if (expectedAdminFingerprint.isNotBlank() && directive.adminFingerprint != expectedAdminFingerprint) return null
        if (directive.directiveNonce.isBlank() || isDirectiveNonceConsumed(context, directive.directiveNonce)) return null

        return directive
    }

    @Synchronized
    fun markDirectiveNonceConsumed(context: Context, nonce: String) {
        if (nonce.isBlank()) return
        val app = context.applicationContext ?: context
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_CONSUMED_DIRECTIVES, emptySet()).orEmpty().toMutableList()
        if (nonce !in existing) {
            existing.add(nonce)
            val trimmed = if (existing.size > MAX_CONSUMED_NONCES) {
                existing.takeLast(MAX_CONSUMED_NONCES)
            } else {
                existing
            }
            prefs.edit().putStringSet(KEY_CONSUMED_DIRECTIVES, trimmed.toSet()).apply()
        }
    }

    @Synchronized
    fun isDirectiveNonceConsumed(context: Context, nonce: String): Boolean {
        val app = context.applicationContext ?: context
        val set = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_CONSUMED_DIRECTIVES, emptySet())
            .orEmpty()
        return nonce in set
    }

    private fun defaultDeviceAlias(): String {
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        val brand = Build.BRAND?.takeIf { it.isNotBlank() } ?: "Device"
        val sdk = Build.VERSION.SDK_INT
        return "$brand $model (API $sdk)"
    }
}
