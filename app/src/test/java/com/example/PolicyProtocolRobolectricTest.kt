package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AdminPolicyManager
import com.example.policy.CryptoEngine
import com.example.policy.DeviceIdentityManager
import com.example.policy.EnrolledDeviceRecord
import com.example.policy.PolicyRepository
import com.example.policy.PolicySyncResult
import com.example.policy.SecurityPolicy
import com.sun.net.httpserver.HttpServer
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PolicyProtocolRobolectricTest {

    @Test
    fun `ecies device enrollment blinds transporters and decrypts only under intended admin private key`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val identity = DeviceIdentityManager.rotateIdentity(context)
        val adminA = CryptoEngine.generateKeyPair()
        val adminB = CryptoEngine.generateKeyPair()
        val pubABase64 = CryptoEngine.exportPublicKey(adminA.public)

        val armor1 = DeviceIdentityManager.exportArmoredSealedEnrollment(
            context = context,
            adminPublicKeyBase64 = pubABase64,
            policyVersion = 5L,
            isDeviceOwner = false,
            customAlias = "FieldUnit-Alpha",
        ).getOrThrow()

        val armor2 = DeviceIdentityManager.exportArmoredSealedEnrollment(
            context = context,
            adminPublicKeyBase64 = pubABase64,
            policyVersion = 5L,
            isDeviceOwner = false,
            customAlias = "FieldUnit-Alpha",
        ).getOrThrow()

        // Transporter / relay blindness checks: zero plaintext device identifiers, unique ephemeral ciphertexts
        assertFalse(armor1.contains(identity.deviceId))
        assertFalse(armor1.contains(identity.devicePublicKeyBase64))
        assertFalse(armor1.contains(identity.saltedHwFingerprint))
        assertFalse(armor1.contains(identity.fingerprintSalt))
        assertFalse(armor1.contains("FieldUnit-Alpha"))
        assertFalse(armor1 == armor2)

        // Wrong admin (or compromised relay) fails authentication
        val wrongResult = AdminPolicyManager.decryptDeviceEnrollment(armor1, keyPairOverride = adminB)
        assertTrue("Unauthorized key must fail ECIES unseal", wrongResult.isFailure)

        // Intended admin decrypts cleanly and sees salted non-reversible fingerprint + security level
        val decrypted = AdminPolicyManager.decryptDeviceEnrollment(armor1, keyPairOverride = adminA).getOrThrow()
        assertEquals(identity.deviceId, decrypted.deviceId)
        assertEquals(identity.devicePublicKeyBase64, decrypted.devicePublicKey)
        assertEquals("FieldUnit-Alpha", decrypted.deviceAlias)
        assertTrue(decrypted.fingerprintSalt.isNotBlank())
        assertTrue(decrypted.saltedHwFingerprint.isNotBlank())
        assertEquals(identity.saltedHwFingerprint, decrypted.saltedHwFingerprint)
        assertEquals(identity.hardwareSecurityLevel, decrypted.hardwareSecurityLevel)
    }

    @Test
    fun `baseurl GET and optional POST protocol supports silent interactive updates, escalation gating, locked fingerprint, and targeted remote wipe`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val adminPair = AdminPolicyManager.regenerateKeys(context)

        val targetIdentity = DeviceIdentityManager.rotateIdentity(context, forceOnExit = true)
        val enrolledTarget = EnrolledDeviceRecord(
            deviceId = targetIdentity.deviceId,
            devicePublicKey = targetIdentity.devicePublicKeyBase64,
            deviceFingerprint = targetIdentity.deviceFingerprint,
            deviceAlias = "Target-Device",
            enrolledAt = System.currentTimeMillis(),
            markedForRemoteWipe = false,
            wipeSideloadedOnCommand = false,
            fingerprintSalt = targetIdentity.fingerprintSalt,
            saltedHwFingerprint = targetIdentity.saltedHwFingerprint,
            hardwareSecurityLevel = targetIdentity.hardwareSecurityLevel,
        )

        val currentServeJson = AtomicReference("")
        val capturedPosts = CopyOnWriteArrayList<String>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tenant/get/all") { exchange ->
            val bytes = currentServeJson.get().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/tenant/post/report") { exchange ->
            val reqBody = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            capturedPosts.add(reqBody)
            val ok = "{\"ok\":true}".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(202, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/tenant"

            fun publishVersion(
                version: Long,
                wipeOnExit: Boolean = false,
                allowedDomains: List<String> = listOf("corp.example"),
                wipeDevices: List<EnrolledDeviceRecord> = emptyList(),
            ): SecurityPolicy {
                val (pol, _) = AdminPolicyManager.signPolicy(
                    version = version,
                    orgName = "ZeroTrust Edge",
                    policySyncBaseUrl = baseUrl,
                    reportEndpointEnabled = true,
                    allowRemoteWipe = true,
                    exitWipeSideloaded = wipeOnExit,
                    enforceAlwaysOnVpn = false,
                    allowedDomains = allowedDomains,
                    wipeTargetDevices = wipeDevices,
                )
                val sig = CryptoEngine.sign(pol.toJsonString(), adminPair.private)
                val apiJson = AdminPolicyManager.buildServerlessApiJson(pol, sig)
                currentServeJson.set(apiJson)
                return pol
            }

            // 1. Initial sync returns PendingConsent for plain-language first-time confirmation
            publishVersion(version = 100L, wipeOnExit = false)
            val inspected = PolicyRepository.syncFromBaseUrl(context, baseUrl, interactive = true)
            assertTrue("First sync must present Informed Consent: $inspected", inspected is PolicySyncResult.PendingConsent)
            val report1 = (inspected as PolicySyncResult.PendingConsent).report
            assertTrue(report1.isFirstTrustEnrollment)
            assertTrue(report1.disclosures.any { it.contains("免卸载退出") })

            // Commit after user confirmation
            val applied = PolicyRepository.commitInspectedPolicy(context, report1, consentRemoteWipe = true)
            assertTrue(applied is PolicySyncResult.Success)
            assertFalse(OrgPolicyLockStore.reloadFromDisk().exitWipeSideloaded)
            assertTrue(PolicyRepository.syncState.value.acceptedAtEpochMs > 0L)

            // Verify device identity/fingerprint CANNOT be rotated while actively managed
            val attemptedRotation = DeviceIdentityManager.rotateIdentity(context)
            assertEquals("Device ID must stay locked while managed", targetIdentity.deviceId, attemptedRotation.deviceId)
            assertEquals("Device public key must stay locked while managed", targetIdentity.devicePublicKeyBase64, attemptedRotation.devicePublicKeyBase64)
            assertEquals("Salt must stay locked while managed", targetIdentity.fingerprintSalt, attemptedRotation.fingerprintSalt)
            assertTrue(attemptedRotation.isLockedByManagement)

            // Verify acceptance receipt verification code is deterministic
            val codeA = DeviceIdentityManager.computeAcceptanceReceiptCode(
                adminFingerprint = report1.adminFingerprint,
                policyVersion = 100L,
                deviceFingerprint = targetIdentity.deviceFingerprint,
                saltedHwFingerprint = targetIdentity.saltedHwFingerprint,
                acceptedAtEpochMs = PolicyRepository.syncState.value.acceptedAtEpochMs,
            )
            val codeB = DeviceIdentityManager.computeAcceptanceReceiptCode(
                adminFingerprint = report1.adminFingerprint,
                policyVersion = 100L,
                deviceFingerprint = targetIdentity.deviceFingerprint,
                saltedHwFingerprint = targetIdentity.saltedHwFingerprint,
                acceptedAtEpochMs = PolicyRepository.syncState.value.acceptedAtEpochMs,
            )
            assertEquals(codeA, codeB)
            assertEquals(19, codeA.length) // XXXX-XXXX-XXXX-XXXX

            // Verify optional POST /post/report sent blind ECIES ciphertext readable ONLY by admin
            assertEquals(1, capturedPosts.size)
            val postJsonStr = capturedPosts.first()
            assertFalse("POST payload must NOT contain plaintext deviceId", postJsonStr.contains(targetIdentity.deviceId))
            val sealedFromPost = JSONObject(postJsonStr).getString("sealedDeviceEnvelope")
            val decryptedFromPost = AdminPolicyManager.decryptDeviceEnrollment(sealedFromPost, adminPair).getOrThrow()
            assertEquals(targetIdentity.deviceId, decryptedFromPost.deviceId)
            assertEquals(targetIdentity.saltedHwFingerprint, decryptedFromPost.saltedHwFingerprint)

            // 2. Background poll against identical static /get/all returns NoChange without replay error
            val staticPoll = PolicyRepository.backgroundSyncIfConfigured(context)
            assertTrue("Identical static /get/all poll must be NoChange: $staticPoll", staticPoll is PolicySyncResult.NoChange)

            // 3. Routine non-escalating upgrade v101 applies silently EVEN in interactive foreground sync
            Thread.sleep(5)
            publishVersion(version = 101L, wipeOnExit = false, allowedDomains = listOf("corp.example", "docs.corp.example"))
            val routineInteractiveRes = PolicyRepository.syncFromActivePolicy(context)
            assertTrue("Routine update should apply silently even in interactive mode: $routineInteractiveRes", routineInteractiveRes is PolicySyncResult.Success)
            assertEquals(101L, PolicyRepository.currentPolicy.value?.version)

            // 3b. Routine non-escalating upgrade v101b via background poll also applies silently
            Thread.sleep(5)
            publishVersion(version = 102L, wipeOnExit = false, allowedDomains = listOf("corp.example", "docs.corp.example", "git.corp.example"))
            val routineBgRes = PolicyRepository.backgroundSyncIfConfigured(context)
            assertTrue("Routine background update should apply automatically: $routineBgRes", routineBgRes is PolicySyncResult.Success)
            assertEquals(102L, PolicyRepository.currentPolicy.value?.version)

            // 4. Escalating update v103 (flipping exitWipeSideloaded false -> true) MUST NOT auto-apply silently
            Thread.sleep(5)
            publishVersion(version = 103L, wipeOnExit = true)
            val escalationRes = PolicyRepository.backgroundSyncIfConfigured(context)
            assertTrue("Privilege escalation must halt for user consent: $escalationRes", escalationRes is PolicySyncResult.PendingConsent)
            assertNotNull(PolicyRepository.pendingEscalation.value)
            assertTrue(PolicyRepository.pendingEscalation.value!!.hasPrivilegeEscalation)
            assertFalse("Active lock must remain at last consented exitWipeSideloaded=false", OrgPolicyLockStore.reloadFromDisk().exitWipeSideloaded)
            PolicyRepository.dismissPendingEscalation()

            // 5. Targeted remote wipe directive encrypted to targetIdentity only (blind to another random device)
            Thread.sleep(5)
            val wipePol = publishVersion(
                version = 104L,
                wipeOnExit = false,
                wipeDevices = listOf(enrolledTarget.copy(markedForRemoteWipe = true, wipeSideloadedOnCommand = false)),
            )
            val envelopeJsonStr = wipePol.toJsonString()
            assertFalse("Signed policy must NOT leak target deviceId in plaintext", envelopeJsonStr.contains(targetIdentity.deviceId))

            // Decoy device keypair cannot decrypt targetIdentity's directive
            val decoyPair = CryptoEngine.generateKeyPair()
            assertTrue(
                runCatching {
                    CryptoEngine.unsealWithPrivateKey(wipePol.sealedDirectives.first(), decoyPair.private, CryptoEngine.CONTEXT_REMOTE_DIRECTIVE)
                }.isFailure
            )

            // Target device executes targeted remote wipe on background sync
            val wipeSync = PolicyRepository.backgroundSyncIfConfigured(context)
            assertTrue("Targeted remote wipe should trigger cleanly: $wipeSync", wipeSync is PolicySyncResult.Success)
            assertTrue((wipeSync as PolicySyncResult.Success).remoteWipeTriggered)
            assertEquals(null, PolicyRepository.currentPolicy.value)
            assertFalse("Org lock store must be cleared after targeted remote wipe", OrgPolicyLockStore.reloadFromDisk().activePolicyId.isNotBlank())
            assertFalse("Device identity must rotate after remote wipe", DeviceIdentityManager.ensureIdentity(context).deviceId == targetIdentity.deviceId)
        } finally {
            server.stop(0)
            PolicyRepository.clearPersistedPolicyOnExit(context)
            OrgPolicyLockStore.clearAllOrgLocksForDowner()
        }
    }

    @Test
    fun `network update url permission change and embedded-only url rules are strictly enforced`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        AdminPolicyManager.regenerateKeys(context)

        try {
            // 1. Offline Type-1 config (no policySyncBaseUrl, no remote wipe)
            val (_, offlineArmor) = AdminPolicyManager.signPolicy(
                version = 10L,
                orgName = "Offline First Corp",
                policySyncBaseUrl = "",
                reportEndpointEnabled = false,
                allowRemoteWipe = false,
                exitWipeSideloaded = false,
                enforceAlwaysOnVpn = false,
            )
            val firstInspect = PolicyRepository.inspectArmoredText(context, offlineArmor)
            assertTrue(firstInspect is PolicySyncResult.PendingConsent)
            PolicyRepository.commitInspectedPolicy(context, (firstInspect as PolicySyncResult.PendingConsent).report, consentRemoteWipe = false)

            assertEquals("", PolicyRepository.syncState.value.baseUrl)
            assertEquals(null, PolicyRepository.backgroundSyncIfConfigured(context))
            val noUrlCheck = PolicyRepository.syncFromActivePolicy(context)
            assertTrue("Offline policy has no embedded sync URL", noUrlCheck is PolicySyncResult.Error)

            // 2. Same-permission routine update (domains updated, still offline & no remote wipe) applies SILENTLY in foreground
            Thread.sleep(5)
            val (_, routineArmor) = AdminPolicyManager.signPolicy(
                version = 11L,
                orgName = "Offline First Corp",
                policySyncBaseUrl = "",
                reportEndpointEnabled = false,
                allowRemoteWipe = false,
                exitWipeSideloaded = false,
                enforceAlwaysOnVpn = false,
                allowedDomains = listOf("intranet.corp"),
            )
            val routineRes = PolicyRepository.inspectArmoredText(context, routineArmor)
            assertTrue("Non-escalating Armored import must apply silently: $routineRes", routineRes is PolicySyncResult.Success)
            assertEquals(11L, PolicyRepository.currentPolicy.value?.version)

            // 3. Enabling network update URL OR enabling remote wipe requires explicit confirmation
            Thread.sleep(5)
            val (_, enableNetArmor) = AdminPolicyManager.signPolicy(
                version = 12L,
                orgName = "Offline First Corp",
                policySyncBaseUrl = "https://updates.corp.example",
                reportEndpointEnabled = false,
                allowRemoteWipe = true,
                exitWipeSideloaded = false,
                enforceAlwaysOnVpn = false,
            )
            val escalationRes = PolicyRepository.inspectArmoredText(context, enableNetArmor)
            assertTrue("Enabling network URL & remote wipe must prompt confirmation: $escalationRes", escalationRes is PolicySyncResult.PendingConsent)
            val escReport = (escalationRes as PolicySyncResult.PendingConsent).report
            assertTrue(escReport.hasPrivilegeEscalation)
            assertTrue(escReport.escalationReasons.any { it.contains("联网自动更新") })
            assertTrue(escReport.escalationReasons.any { it.contains("远程清除") })
        } finally {
            PolicyRepository.clearPersistedPolicyOnExit(context)
            OrgPolicyLockStore.clearAllOrgLocksForDowner()
            DeviceIdentityManager.rotateIdentity(context, forceOnExit = true)
        }
    }
}
