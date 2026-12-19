package com.example

import android.content.Context
import android.content.IntentSender
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.example.policy.CryptoEngine
import com.example.policy.PolicyConsentAuditor
import com.example.policy.PolicyRepository
import com.example.policy.SecurityPolicy
import com.example.policy.SignedPolicyEnvelope
import com.workguard.orgpolicy.DeviceOwnerControllerBridge
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgGovernancePolicy
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import com.workguard.orgpolicy.OrgStagingSession
import com.workguard.orgpolicy.PackagePolicyApplyReport
import com.workguard.orgpolicy.StagingTier
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class DualTierPackagePolicyTest {

    private var savedDoBridge: DeviceOwnerControllerBridge? = null

    @Before
    fun setUp() {
        savedDoBridge = OrgBridgeRegistry.deviceOwnerBridge
        OrgPolicyLockStore.init(ApplicationProvider.getApplicationContext())
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        OrgStagingSession.resetForTests()
    }

    @After
    fun tearDown() {
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        OrgStagingSession.resetForTests()
        OrgBridgeRegistry.deviceOwnerBridge = savedDoBridge
    }

    private fun testSecurityPolicy(
        version: Long = 1L,
        orgName: String = "TestOrg",
        packagePolicies: List<OrgPackagePolicy> = emptyList(),
    ) = SecurityPolicy(
        version = version,
        issuedAt = 1_700_000_000_000L,
        adminFingerprint = "TEST-FP",
        telemetryBlacklist = emptyList(),
        allowedApps = emptyList(),
        allowedDomains = emptyList(),
        orgName = orgName,
        packagePolicies = packagePolicies,
    )

    @Test
    fun `same package can hold enforced and recommended rules simultaneously with field-level shadowing`() {
        val pkg = "com.corp.dualapp"
        val enforced = OrgPackagePolicy(
            packageName = pkg,
            suspend = true,
            blockUninstall = true,
            lockManagement = true,
            permissionGrants = mapOf("android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED),
        )
        val recommended = OrgPackagePolicy(
            packageName = pkg,
            suspend = false, // Shadowed by enforced suspend = true
            disableMeteredData = true, // Unshadowed!
            blockInstall = true, // Enforced-only -> stripped in recommended
            protectKeepAlive = true, // Enforced-only -> stripped in recommended
            lockManagement = false,
            trafficMode = OrgAppTrafficMode.ROUTE_PROXY, // Unshadowed!
            permissionGrants = mapOf(
                "android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED, // Shadowed
                "android.permission.POST_NOTIFICATIONS" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED, // Unshadowed!
            ),
        )

        val policy = OrgGovernancePolicy(
            policyId = "dual-tier-1",
            orgName = "DualTierCorp",
            version = 1L,
            packagePolicies = listOf(enforced, recommended),
        )

        OrgPolicyLockStore.applyOrgPolicy(
            policy = policy,
            selfPackageName = "com.example.workguard",
            summary = "dual-tier-test",
        )

        val lockedEffective = OrgPolicyLockStore.buildEffectivePackagePolicies()
        assertEquals(1, lockedEffective.count { it.packageName == pkg })
        val lockedEntry = OrgPolicyLockStore.getLockedPackagePolicy(pkg)
        assertNotNull(lockedEntry)
        assertTrue(lockedEntry!!.lockManagement)
        assertEquals(true, lockedEntry.suspend)
        assertEquals(
            OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED,
            OrgPolicyLockStore.getLockedPackagePermissionState(pkg, "android.permission.CAMERA"),
        )
        assertTrue(OrgPolicyLockStore.isPackagePermissionLockedByOrg(pkg, "android.permission.CAMERA"))
        assertFalse(OrgPolicyLockStore.isPackagePermissionLockedByOrg(pkg, "android.permission.POST_NOTIFICATIONS"))

        val unshadowedRec = OrgPolicyLockStore.getRecommendedPackagePolicy(pkg)
        assertNotNull(unshadowedRec)
        assertFalse(unshadowedRec!!.lockManagement)
        assertNull("Shadowed suspend must be stripped", unshadowedRec.suspend)
        assertEquals(true, unshadowedRec.disableMeteredData)
        assertFalse("blockInstall must be stripped from recommended", unshadowedRec.blockInstall)
        assertFalse("protectKeepAlive must be stripped from recommended", unshadowedRec.protectKeepAlive)
        assertEquals(OrgAppTrafficMode.ROUTE_PROXY, unshadowedRec.trafficMode)
        assertFalse(unshadowedRec.permissionGrants.containsKey("android.permission.CAMERA"))
        assertEquals(
            OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED,
            OrgPolicyLockStore.getRecommendedPackagePermissionState(pkg, "android.permission.POST_NOTIFICATIONS"),
        )
        assertNull(OrgPolicyLockStore.getRecommendedPackagePermissionState(pkg, "android.permission.CAMERA"))
    }

    @Test
    fun `SecurityPolicy JSON preserves permissionGrants and dual entries for same package`() {
        val pkg = "com.corp.jsonapp"
        val original = testSecurityPolicy(
            version = 42L,
            orgName = "JsonRoundTripOrg",
            packagePolicies = listOf(
                OrgPackagePolicy(
                    packageName = pkg,
                    blockUninstall = true,
                    lockManagement = true,
                    permissionGrants = mapOf("android.permission.RECORD_AUDIO" to 2),
                ),
                OrgPackagePolicy(
                    packageName = pkg,
                    disableMeteredData = true,
                    lockManagement = false,
                    trafficMode = OrgAppTrafficMode.VPN_BYPASS,
                    permissionGrants = mapOf("android.permission.POST_NOTIFICATIONS" to 1),
                ),
            ),
        )

        val serialized = original.toJsonString()
        val parsed = SecurityPolicy.fromJson(serialized)

        assertEquals(2, parsed.packagePolicies.size)
        val parsedEnforced = parsed.packagePolicies.first { it.lockManagement }
        val parsedRec = parsed.packagePolicies.first { !it.lockManagement }
        assertEquals(2, parsedEnforced.permissionGrants["android.permission.RECORD_AUDIO"])
        assertEquals(1, parsedRec.permissionGrants["android.permission.POST_NOTIFICATIONS"])
        assertEquals(OrgAppTrafficMode.VPN_BYPASS, parsedRec.trafficMode)
    }

    @Test
    fun `applyRecommendedPackagePoliciesManually passes only unshadowed fields and permissions to DeviceOwner bridge`() = runBlocking {
        val pkg = "com.corp.partial"
        OrgPolicyLockStore.applyOrgPolicy(
            policy = OrgGovernancePolicy(
                policyId = "partial-lock-1",
                orgName = "PartialOrg",
                version = 3L,
                packagePolicies = listOf(
                    OrgPackagePolicy(
                        packageName = pkg,
                        blockUninstall = true,
                        lockManagement = true,
                        permissionGrants = mapOf("android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED),
                    ),
                ),
            ),
            selfPackageName = "com.example.workguard",
            summary = "partial-lock",
        )

        var capturedApplied: List<OrgPackagePolicy> = emptyList()
        OrgBridgeRegistry.deviceOwnerBridge = object : DeviceOwnerControllerBridge {
            override fun isDeviceOwner(): Boolean = true
            override fun isProfileOwner(): Boolean = false
            override fun isPrivilegeActive(): Boolean = true
            override fun applyOrgRestrictions(restrictions: List<String>) = Result.success(0)
            override fun clearRestrictions(restrictions: List<String>) = Result.success(0)
            override fun applyProtectedPackagesKeepAlive(packages: List<String>) = Result.success(Unit)
            override fun releaseProtectedPackages(packages: List<String>) = Result.success(Unit)
            override fun applyPackagePoliciesDetailed(policies: List<OrgPackagePolicy>): Result<PackagePolicyApplyReport> {
                capturedApplied = policies
                return Result.success(PackagePolicyApplyReport(appliedCount = policies.size))
            }
            override fun setAlwaysOnVpn(vpnPackage: String?, lockdown: Boolean) = Result.success(Unit)
            override fun openDeviceOwnerInstallSession(context: Context, packageNameHint: String?, totalSizeBytes: Long, isSplitOrUpdate: Boolean) = Result.success(1)
            override fun writeSessionEntry(sessionId: Int, entryName: String, inputStreamProvider: () -> InputStream) = Result.success(Unit)
            override fun commitInstallSession(context: Context, sessionId: Int, statusReceiver: IntentSender) = Result.success(Unit)
            override fun abandonInstallSession(sessionId: Int) {}
            override fun silentUninstallPackage(context: Context, packageName: String) = Result.success(Unit)
            override fun clearDeviceOwner() = Result.success(Unit)
        }

        val recRequest = OrgPackagePolicy(
            packageName = pkg,
            blockUninstall = false, // Shadowed by enforced blockUninstall = true
            disableMeteredData = true, // Unshadowed
            lockManagement = false,
            permissionGrants = mapOf(
                "android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED, // Shadowed
                "android.permission.READ_CONTACTS" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED, // Unshadowed
            ),
        )

        val result = PolicyRepository.applyRecommendedPackagePoliciesManually(listOf(recRequest))
        assertTrue(result.isSuccess)
        assertEquals(1, capturedApplied.size)
        val forwarded = capturedApplied.single()
        assertNull(forwarded.blockUninstall)
        assertEquals(true, forwarded.disableMeteredData)
        assertFalse(forwarded.permissionGrants.containsKey("android.permission.CAMERA"))
        assertEquals(
            OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED,
            forwarded.permissionGrants["android.permission.READ_CONTACTS"],
        )

        // Fully shadowed package must fail cleanly instead of mutating device
        val fullyShadowed = OrgPackagePolicy(
            packageName = pkg,
            blockUninstall = false,
            lockManagement = false,
            permissionGrants = mapOf("android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED),
        )
        val skippedRes = PolicyRepository.applyRecommendedPackagePoliciesManually(listOf(fullyShadowed))
        assertTrue(skippedRes.isFailure)
    }

    @Test
    fun `OrgStagingSession separates ENFORCED and RECOMMENDED tiers cleanly including permissions`() {
        val pkg = "com.corp.staging"
        val existingEnforced = OrgPackagePolicy(
            packageName = pkg,
            blockUninstall = true,
            lockManagement = true,
        )
        val existingRecommended = OrgPackagePolicy(
            packageName = pkg,
            disableMeteredData = true,
            lockManagement = false,
        )

        OrgStagingSession.startOwnDroidStaging(
            restrictions = emptySet(),
            systemOptions = emptyMap(),
            packagePolicies = listOf(existingEnforced, existingRecommended),
            alwaysOnVpn = true,
            stagingTier = StagingTier.RECOMMENDED,
        )

        assertTrue(OrgStagingSession.isRecommendedTier())
        assertFalse(OrgStagingSession.packagePolicies.value[pkg]?.lockManagement ?: true)
        assertEquals(true, OrgStagingSession.packagePolicies.value[pkg]?.disableMeteredData)
        // Enforced-only flags shouldn't bleed in or be accepted in recommended tier
        OrgStagingSession.recordPackagePolicyChange(pkg) {
            it.copy(blockInstall = true, protectKeepAlive = true, suspend = false)
        }
        OrgStagingSession.recordPackagePermission(pkg, "android.permission.CAMERA", OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED)

        val finished = OrgStagingSession.finishOwnDroidStaging()
        assertEquals(StagingTier.RECOMMENDED, finished.stagingTier)
        val outPkg = finished.packagePolicies[pkg]!!
        assertFalse(outPkg.lockManagement)
        assertFalse(outPkg.blockInstall)
        assertFalse(outPkg.protectKeepAlive)
        assertEquals(false, outPkg.suspend)
        assertEquals(
            OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED,
            outPkg.permissionGrants["android.permission.CAMERA"],
        )
    }

    @Test
    fun `OwnDroidOrgHooks exposes clear enforced vs recommended hints per flag and permission`() {
        val pkg = "com.corp.hooks"
        OrgPolicyLockStore.applyOrgPolicy(
            policy = OrgGovernancePolicy(
                policyId = "hooks-1",
                orgName = "HooksOrg",
                version = 5L,
                packagePolicies = listOf(
                    OrgPackagePolicy(
                        packageName = pkg,
                        suspend = true,
                        lockManagement = true,
                        permissionGrants = mapOf("android.permission.CAMERA" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED),
                    ),
                    OrgPackagePolicy(
                        packageName = pkg,
                        disableMeteredData = true,
                        lockManagement = false,
                        permissionGrants = mapOf("android.permission.POST_NOTIFICATIONS" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED),
                    ),
                ),
            ),
            selfPackageName = "com.example.workguard",
            summary = "hooks",
        )

        assertTrue(OwnDroidOrgHooks.isPackagePermissionLocked(pkg, "android.permission.CAMERA"))
        assertFalse(OwnDroidOrgHooks.isPackagePermissionLocked(pkg, "android.permission.POST_NOTIFICATIONS"))

        val camLockHint = OwnDroidOrgHooks.getPackagePermissionLockHint(pkg, "android.permission.CAMERA")
        assertNotNull(camLockHint)
        assertTrue(camLockHint!!.contains("禁止授权"))

        val notifRecHint = OwnDroidOrgHooks.getPackagePermissionRecommendedHint(pkg, "android.permission.POST_NOTIFICATIONS")
        assertNotNull(notifRecHint)
        assertTrue(notifRecHint!!.contains("授权"))
        assertNull(OwnDroidOrgHooks.getPackagePermissionRecommendedHint(pkg, "android.permission.CAMERA"))

        val flagRecHint = OwnDroidOrgHooks.getPackageFlagRecommendedHint(pkg, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)
        assertNotNull(flagRecHint)
        assertTrue(flagRecHint!!.contains("建议开启"))
        assertNull(OwnDroidOrgHooks.getPackageFlagRecommendedHint(pkg, OrgPolicyLockStore.PKG_FLAG_SUSPEND))

        val advisory = OwnDroidOrgHooks.getPackageAdvisoryHint(pkg)
        assertNotNull(advisory)
        assertTrue(advisory!!.contains("💡"))
    }

    @Test
    fun `PolicyConsentAuditor flags new enforced permissionGrants as privilege escalation`() {
        val prev = testSecurityPolicy(
            version = 1L,
            orgName = "EscOrg",
            packagePolicies = listOf(
                OrgPackagePolicy(packageName = "com.corp.app", lockManagement = true),
            ),
        )
        val next = prev.copy(
            version = 2L,
            packagePolicies = listOf(
                OrgPackagePolicy(
                    packageName = "com.corp.app",
                    lockManagement = true,
                    permissionGrants = mapOf("android.permission.CAMERA" to 2),
                ),
            ),
        )
        val kp = CryptoEngine.generateKeyPair()
        val envelope = SignedPolicyEnvelope(
            payloadJson = next.toJsonString(),
            signatureBase64 = "sig",
            adminPublicKeyBase64 = CryptoEngine.exportPublicKey(kp.public),
        )

        val report = PolicyConsentAuditor.buildImpactReport(
            envelope = envelope,
            policy = next,
            payloadHash = "hash1234567890",
            adminFingerprint = "fp",
            currentPolicy = prev,
            isFirstTrust = false,
            sourceLabel = "test",
        )

        assertTrue(report.hasPrivilegeEscalation)
        assertTrue(report.escalationReasons.any { it.contains("权限锁定") })
    }

    @Test
    fun `signPolicy normalizes duplicate dual-tier package entries and auditor aggregates prior locks`() {
        val pkg = "com.corp.merged"
        val (signedPol, _) = com.example.admin.AdminPolicyManager.signPolicy(
            version = 77L,
            orgName = "NormCorp",
            telemetryBlacklist = emptyList(),
            enforceAlwaysOnVpn = false,
            packagePolicies = listOf(
                OrgPackagePolicy(
                    packageName = " $pkg ",
                    suspend = true,
                    lockManagement = true,
                    permissionGrants = mapOf(" android.permission.CAMERA " to 2),
                ),
                OrgPackagePolicy(
                    packageName = pkg,
                    blockUninstall = true,
                    lockManagement = true,
                    permissionGrants = mapOf("android.permission.RECORD_AUDIO" to 1),
                ),
                OrgPackagePolicy(
                    packageName = pkg,
                    disableMeteredData = true,
                    blockInstall = true,
                    protectKeepAlive = true,
                    lockManagement = false,
                    permissionGrants = mapOf("android.permission.POST_NOTIFICATIONS" to 1),
                ),
            ),
        )
        assertEquals(2, signedPol.packagePolicies.size)
        val enforced = signedPol.packagePolicies.first { it.lockManagement }
        val recommended = signedPol.packagePolicies.first { !it.lockManagement }
        assertEquals(pkg, enforced.packageName)
        assertEquals(true, enforced.suspend)
        assertEquals(true, enforced.blockUninstall)
        assertEquals(2, enforced.permissionGrants["android.permission.CAMERA"])
        assertEquals(1, enforced.permissionGrants["android.permission.RECORD_AUDIO"])
        assertFalse(recommended.blockInstall)
        assertFalse(recommended.protectKeepAlive)
        assertEquals(1, recommended.permissionGrants["android.permission.POST_NOTIFICATIONS"])

        // Ensure multi-entry currentPolicy aggregates existing locks and doesn't falsely flag unchanged or miss new ones
        val multiEntryPrev = testSecurityPolicy(
            version = 76L,
            orgName = "NormCorp",
            packagePolicies = listOf(
                OrgPackagePolicy(packageName = pkg, suspend = true, lockManagement = true),
                OrgPackagePolicy(
                    packageName = pkg,
                    lockManagement = true,
                    permissionGrants = mapOf("android.permission.CAMERA" to 2),
                ),
            ),
        )
        val kp = CryptoEngine.generateKeyPair()
        val env = SignedPolicyEnvelope(
            payloadJson = signedPol.toJsonString(),
            signatureBase64 = "sig",
            adminPublicKeyBase64 = CryptoEngine.exportPublicKey(kp.public),
        )
        val report = PolicyConsentAuditor.buildImpactReport(
            envelope = env,
            policy = signedPol,
            payloadHash = "hash-merge-1",
            adminFingerprint = "fp",
            currentPolicy = multiEntryPrev,
            isFirstTrust = false,
            sourceLabel = "test",
        )
        assertTrue(report.hasPrivilegeEscalation)
        assertTrue(report.escalationReasons.any { it.contains("权限锁定") })
    }

    @Test
    fun `OwnDroidOrgHooks effectivePrivilege enables DO staging screens on unactivated devices`() {
        val inactive = com.bintianqi.owndroid.utils.PrivilegeStatus(
            device = false,
            profile = false,
            dhizuku = false,
            affiliated = false,
        )
        assertFalse(OwnDroidOrgHooks.effectivePrivilege(inactive).device)

        OrgStagingSession.startOwnDroidStaging(
            restrictions = emptySet(),
            systemOptions = emptyMap(),
            packagePolicies = emptyList(),
            alwaysOnVpn = false,
            stagingTier = StagingTier.RECOMMENDED,
        )
        val duringStaging = OwnDroidOrgHooks.effectivePrivilege(inactive)
        assertTrue(duringStaging.device)
        assertFalse(duringStaging.profile)
        OrgStagingSession.finishOwnDroidStaging()
    }

    @Test
    fun `default blocked telemetry domains preset sanitizes cleanly to valid Exclave rules`() {
        val raw = com.example.admin.AdminPolicyManager.DEFAULT_BLOCKED_TELEMETRY_DOMAINS
        assertTrue(raw.size >= 25)
        val parsed = SecurityPolicy.parseDomainRules(raw.joinToString("\n"))
        assertEquals(raw.size, parsed.size)
        val normalized = parsed.map(io.nekohasekai.sagernet.ExclavePolicyBridgeImpl::normalizeExclaveDomainRule)
        assertTrue(normalized.all { it.startsWith("domain:") })
        assertTrue("domain:umeng.com" in normalized)
        assertTrue("domain:hm.baidu.com" in normalized)
        assertTrue("domain:data.mistat.xiaomi.com" in normalized)
    }
}
