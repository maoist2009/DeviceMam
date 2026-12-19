package com.example

import android.content.Context
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AospValidator
import com.example.admin.ShizukuDoActivator
import com.example.downer.DownerCleaner
import com.example.policy.CryptoEngine
import com.example.policy.SecurityPolicy
import com.rosan.installer.util.getErrorMessage
import com.rosan.installer.util.pm.canRequestPackageInstallsCompat
import com.rosan.installer.util.pm.getPackageUidCompat
import com.workguard.orgpolicy.OrgPolicyLockStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("企业安全", appName)
    }

    @Test
    fun `crypto key generation and unified policy signing round trip`() {
        val keyPair = CryptoEngine.generateKeyPair()
        assertNotNull(keyPair.public)
        assertNotNull(keyPair.private)

        val fingerprint = CryptoEngine.computeFingerprint(keyPair.public)
        assertTrue(fingerprint.isNotEmpty())

        val policy = SecurityPolicy(
            version = 1002L,
            issuedAt = 1700000000000L,
            adminFingerprint = fingerprint,
            telemetryBlacklist = listOf("com.miui.systemhelper", "com.miui.analytics"),
            allowedApps = listOf("org.thoughtcrime.securesms"),
            allowedDomains = listOf("*.pages.dev"),
            orgName = "Acme Corp",
            subscriptionName = "Acme Sub",
            subscriptionUrl = "https://sub.acme.example/raw",
            enforceBlockNonWhitelist = true,
            allowThirdPartySideload = false,
            blockedPackages = listOf("com.evil.sideload"),
            enforcedRestrictions = listOf(UserManager.DISALLOW_USB_FILE_TRANSFER),
        )

        val payloadJson = policy.toJsonString()
        val parsedBack = SecurityPolicy.fromJson(payloadJson)
        assertEquals("https://sub.acme.example/raw", parsedBack.subscriptionUrl)
        assertTrue(parsedBack.enforceBlockNonWhitelist)
        assertFalse(parsedBack.allowThirdPartySideload)

        val signature = CryptoEngine.sign(payloadJson, keyPair.private)
        assertTrue("Signature verification must succeed", CryptoEngine.verify(payloadJson, signature, keyPair.public))

        val armored = CryptoEngine.createArmoredPolicyText(payloadJson, signature, keyPair.public)
        val parsedEnvelope = CryptoEngine.parseArmoredPolicyText(armored)
        assertNotNull(parsedEnvelope)
        assertEquals(payloadJson, parsedEnvelope!!.payloadJson)
    }

    @Test
    fun `org policy lock store enforces locks across OwnDroid Exclave InstallerX and clears on Downer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val policy = SecurityPolicy(
            version = 42L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP42",
            telemetryBlacklist = emptyList(),
            allowedApps = listOf("org.thoughtcrime.securesms"),
            allowedDomains = listOf("*.corp.internal"),
            disallowUnknownSources = true,
            enforceAlwaysOnVpn = true,
            orgName = "WorkGuard Org",
            subscriptionName = "[ORG] WorkGuard",
            subscriptionUrl = "https://corp.example/sub",
            enforceBlockNonWhitelist = true,
            allowThirdPartySideload = true,
            blockedPackages = listOf("com.blocked.app"),
            enforcedRestrictions = listOf(UserManager.DISALLOW_USB_FILE_TRANSFER),
            lockedProtectedPackages = listOf("moe.shizuku.privileged.api")
        ).toOrgGovernancePolicy("sig42")

        OrgPolicyLockStore.applyOrgPolicy(policy, context.packageName, "test-sync")

        assertTrue(OrgPolicyLockStore.isRestrictionLockedByOrg(UserManager.DISALLOW_USB_FILE_TRANSFER))
        assertTrue(OrgPolicyLockStore.isRestrictionLockedByOrg(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES))
        assertTrue(OrgPolicyLockStore.isPackageControlLockedByOrg(context.packageName))
        assertTrue(OrgPolicyLockStore.isPackageControlLockedByOrg("moe.shizuku.privileged.api"))
        assertTrue(OrgPolicyLockStore.isAlwaysOnVpnLockedByOrg())
        assertTrue(OrgPolicyLockStore.isExclaveGroupLockedByOrg("[ORG] WorkGuard", null))
        assertTrue(OrgPolicyLockStore.isExclaveGroupLockedByOrg("Other", "https://corp.example/sub"))
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isInstallBlockedByOrg("com.blocked.app"))
        assertFalse(OrgPolicyLockStore.isInstallBlockedByOrg("org.company.internalapp"))

        OrgPolicyLockStore.recordSideloadedPackage("org.company.internalapp")
        assertTrue(OrgPolicyLockStore.getSideloadedPackages().contains("org.company.internalapp"))

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        assertFalse(OrgPolicyLockStore.isAlwaysOnVpnLockedByOrg())
        assertFalse(OrgPolicyLockStore.isRestrictionLockedByOrg(UserManager.DISALLOW_USB_FILE_TRANSFER))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.getSideloadedPackages().isEmpty())
    }

    @Test
    fun `shizuku status query returns valid default`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val status = ShizukuDoActivator.getStatus(context)
        assertNotNull(status)
        assertFalse(status.isRunning)
    }

    @Test
    fun `aosp validator and downer store whitelist sanity`() {
        val env = AospValidator.inspectEnvironment()
        assertNotNull(env.romName)
        assertTrue(DownerCleaner.OFFICIAL_STORE_PACKAGE_NAMES.contains("com.android.vending"))
    }

    @Test
    fun `workguard application and main activity start without hanging or crashing`() {
        val app = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        assertTrue("SagerNet/WorkGuard application should finish initialization", io.nekohasekai.sagernet.SagerNet.appInitialized)
        assertNotNull(com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge)
        assertNotNull(com.workguard.orgpolicy.OrgBridgeRegistry.deviceOwnerBridge)

        val controller = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun `packagePolicies unify telemetryBlacklist and enforce per-flag locks plus exclave routeMode lock`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val pkgPolicy = com.workguard.orgpolicy.OrgPackagePolicy(
            packageName = "com.vendor.tracker",
            suspend = true,
            hide = true,
            blockUninstall = false,
            disableUserControl = true,
            disableMeteredData = true,
            keepAfterUninstall = false,
            blockInstall = true,
            protectKeepAlive = false,
            lockManagement = true,
        )
        val policy = SecurityPolicy(
            version = 77L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP77",
            telemetryBlacklist = listOf("com.miui.analytics"),
            allowedApps = listOf("org.thoughtcrime.securesms"),
            allowedDomains = listOf("*.corp.internal"),
            enforceBlockNonWhitelist = true,
            packagePolicies = listOf(pkgPolicy),
        )

        val reparsed = SecurityPolicy.fromJson(policy.toJsonString())
        assertEquals(1, reparsed.packagePolicies.size)
        assertEquals(pkgPolicy, reparsed.packagePolicies.first())

        OrgPolicyLockStore.applyOrgPolicy(reparsed.toOrgGovernancePolicy("sig77"), context.packageName, "test-pkg")

        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.vendor.tracker", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.vendor.tracker", OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA))
        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.vendor.tracker", OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED))
        assertTrue(OrgPolicyLockStore.isInstallBlockedByOrg("com.vendor.tracker"))

        // Telemetry blacklist automatically expands to unified OrgPackagePolicy
        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.miui.analytics", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.miui.analytics", OrgPolicyLockStore.PKG_FLAG_HIDE))
        assertFalse(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.miui.analytics", OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA))

        val effective = OrgPolicyLockStore.buildEffectivePackagePolicies()
        assertTrue(effective.any { it.packageName == "com.miui.analytics" && it.suspend == true && it.hide == true })
        assertTrue(effective.any { it.packageName == context.packageName && it.protectKeepAlive && it.blockUninstall == true })

        // Exclave routeMode locked to RULE ("0") + top/bottom boundary helpers
        assertTrue(OrgPolicyLockStore.isExclavePrefLockedByOrg("routeMode"))
        assertEquals("0", OrgPolicyLockStore.getLockedExclavePrefValue("routeMode"))
        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isOrgBottomFallbackRule(OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME))

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `app lock session tracker prevents double prompt on internal activity switch and relocks on background`() {
        com.workguard.orgpolicy.AppLockSessionTracker.resetForTests()
        val statusFlow = kotlinx.coroutines.flow.MutableStateFlow(
            com.workguard.orgpolicy.AppLockStatus(
                isConfigured = true,
                hasPassword = true,
                totpEnabled = false,
                biometricsAllowed = false,
                lockWhenLeaving = true,
            )
        )
        val fakeBridge = object : com.workguard.orgpolicy.AppLockBridge {
            override val status = statusFlow
            override fun refreshStatus() {}
            override fun verifyPassword(input: String): Boolean = input == "secret123"
        }

        val hostToken = Any()
        val owndroidToken = Any()

        // First start locks the session
        com.workguard.orgpolicy.AppLockSessionTracker.onActivityStarted(hostToken, fakeBridge)
        assertTrue(com.workguard.orgpolicy.AppLockSessionTracker.isLocked.value)

        // Unlock once
        com.workguard.orgpolicy.AppLockSessionTracker.onUnlocked()
        assertFalse(com.workguard.orgpolicy.AppLockSessionTracker.isLocked.value)

        // Switch from :app to OwnDroid/Exclave (second starts before first stops)
        com.workguard.orgpolicy.AppLockSessionTracker.onActivityStarted(owndroidToken, fakeBridge)
        com.workguard.orgpolicy.AppLockSessionTracker.onActivityStopped(hostToken, false, fakeBridge)
        assertFalse(com.workguard.orgpolicy.AppLockSessionTracker.isLocked.value)

        // Now leave app completely (lockWhenLeaving = true)
        com.workguard.orgpolicy.AppLockSessionTracker.onActivityStopped(owndroidToken, false, fakeBridge)
        assertTrue(com.workguard.orgpolicy.AppLockSessionTracker.isLocked.value)
        com.workguard.orgpolicy.AppLockSessionTracker.resetForTests()
    }

    @Test
    fun `shizuku environment parsers extract accounts and non-primary users`() {
        val usersOutput = """
            Users:
                UserInfo{0:Owner:4c13} running
                UserInfo{999:MultiApp:4000010} running
                UserInfo{11:Guest:14}
        """.trimIndent()
        val parsedUsers = ShizukuDoActivator.parseSecondaryUsers(usersOutput)
        assertEquals(2, parsedUsers.size)
        assertEquals(999, parsedUsers[0].id)
        assertEquals("MultiApp", parsedUsers[0].name)
        assertTrue(parsedUsers[0].isRunning)
        assertEquals(11, parsedUsers[1].id)
        assertFalse(parsedUsers[1].isRunning)

        val accountsOutput = """
            Accounts: 2
              Account {name=alice@example.com, type=com.google}
              Account {name=bob@xiaomi.com, type=com.xiaomi}
        """.trimIndent()
        val parsedAccounts = ShizukuDoActivator.parseAccounts(accountsOutput)
        assertEquals(listOf("alice@example.com (com.google)", "bob@xiaomi.com (com.xiaomi)"), parsedAccounts)
    }

    @Test
    fun `exclave config backup export inspect import and signed policy bundle round trip`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge
        assertNotNull(exclaveBridge)

        val backupJson = exclaveBridge!!.exportConfigBackupJson(
            includeProfiles = true,
            includeRules = true,
            includeSettings = true,
        ).getOrThrow()

        val summary = exclaveBridge.inspectConfigBackupJson(backupJson)
        assertTrue(summary.valid)
        assertEquals(1, summary.version)

        val (_, armored) = com.example.admin.AdminPolicyManager.signPolicy(
            orgName = "Backup Corp",
            allowedDomains = listOf("*.backup.internal"),
            enforceAlwaysOnVpn = false,
            exclaveBackupJson = backupJson,
        )
        val envelope = CryptoEngine.parseArmoredPolicyText(armored)
        assertNotNull(envelope)
        val reparsed = SecurityPolicy.fromJson(envelope!!.payloadJson)
        assertEquals(backupJson, reparsed.exclaveBackupJson)

        val importResult = exclaveBridge.importConfigBackupJson(reparsed.exclaveBackupJson)
        assertTrue(importResult.isSuccess)

        val portalHtml = com.example.admin.AdminPolicyManager.buildWebAdminPortalHtml(reparsed)
        assertTrue(portalHtml.contains("WorkGuard 企业移动治理后台"))
        assertTrue(portalHtml.contains("p1363ToDer"))
    }

    @Test
    fun `exclave org blocklist and custom org rules outrank personal rules while preserving personal additions`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!

        // User creates a personal rule first
        io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.reset()
        io.nekohasekai.sagernet.database.ProfileManager.createRule(
            io.nekohasekai.sagernet.database.RuleEntity(
                name = "Personal-TikTok-Direct",
                enabled = true,
                domains = "domain:tiktok.com",
                outbound = -1L,
            ),
            post = false,
        )

        // Org pushes blocklist + allowlist + fallback
        val (_, armored) = com.example.admin.AdminPolicyManager.signPolicy(
            orgName = "Priority Corp",
            allowedDomains = listOf("corp.internal"),
            blockedDomains = listOf("tiktok.com"),
            enforceAlwaysOnVpn = false,
            enforceBlockNonWhitelist = false,
        )
        val envelope = CryptoEngine.parseArmoredPolicyText(armored)!!
        val policy = SecurityPolicy.fromJson(envelope.payloadJson)
        assertEquals(listOf("tiktok.com"), policy.blockedDomains)

        OrgPolicyLockStore.applyOrgPolicy(policy.toOrgGovernancePolicy(envelope.signatureBase64), context.packageName, "priority-test")
        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule("[ORG] CustomOrgRule"))
        assertTrue(OrgPolicyLockStore.isOrgBottomFallbackRule("[ORG-FALLBACK] CatchAll"))
        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName("[ORG] Fake"))

        val syncRes = exclaveBridge.syncOrgSubscriptionAndRules(
            subscriptionName = policy.subscriptionName,
            subscriptionUrl = "",
            allowlistDomains = policy.allowedDomains,
            bypassPackages = emptyList(),
            enforceBlockNonWhitelist = false,
            blocklistDomains = policy.blockedDomains,
        )
        assertTrue(syncRes.isSuccess)

        val orderedNames = io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules().map { it.name }
        assertTrue(orderedNames.contains("Personal-TikTok-Direct"))
        val blockIdx = orderedNames.indexOf(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME)
        val allowIdx = orderedNames.indexOf(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME)
        val personalIdx = orderedNames.indexOf("Personal-TikTok-Direct")
        assertTrue("Org blocklist must precede personal rules: $orderedNames", blockIdx in 0 until personalIdx)
        assertTrue("Org allowlist must precede personal rules: $orderedNames", allowIdx in 0 until personalIdx)

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `legacy aosp owner inspection ignores unknown list-owners and parses dumpsys device_policy`() {
        assertEquals("", ShizukuDoActivator.normalizeOwnersRaw("Error: unknown command 'list-owners'\nusage: dpm [subcommand]"))
        assertEquals("", ShizukuDoActivator.normalizeOwnersRaw("No owners"))
        val dumpWithoutOwner = """
            Current Device Policy Manager state:
              Enabled Policies:
                User 0:
        """.trimIndent()
        assertEquals("", ShizukuDoActivator.parseOwnersFromDevicePolicyDump(dumpWithoutOwner))

        val dumpWithOwner = """
            Current Device Policy Manager state:
              Current Device Owner:
                admin=ComponentInfo{com.rosan.dhizuku/com.rosan.dhizuku.server.DhizukuDAReceiver}
                name=Dhizuku
              Profile Owner (User 10):
                admin=ComponentInfo{com.example.work/com.bintianqi.owndroid.Receiver}
        """.trimIndent()
        val parsed = ShizukuDoActivator.parseOwnersFromDevicePolicyDump(dumpWithOwner)
        assertTrue(parsed.contains("DeviceOwner: ComponentInfo{com.rosan.dhizuku/com.rosan.dhizuku.server.DhizukuDAReceiver}"))
        assertTrue(parsed.contains("Profile Owner (User 10): ComponentInfo{com.example.work/com.bintianqi.owndroid.Receiver}"))
    }

    @Test
    fun `legacy android account authenticator parser excludes protected packages and identifies safe targets`() {
        val dumpsysAccount = """
            User UserInfo{0:Owner:4c13}:
              Accounts: 3
                Account {name=alice@corp.example, type=com.google}
                Account {name=13800138000, type=com.tencent.mm.account}
                Account {name=sys@local, type=com.android.local}
              RegisteredServicesCache: 3 services
                ServiceInfo: AuthenticatorDescription {type=com.google}, ComponentInfo{com.google.android.gms/com.google.android.gms.auth.account.authenticator.GoogleAccountAuthenticatorService}, uid 10123
                ServiceInfo: AuthenticatorDescription {type=com.tencent.mm.account}, ComponentInfo{com.tencent.mm/com.tencent.mm.plugin.account.model.AccountAuthenticatorService}, uid 10205
                ServiceInfo: AuthenticatorDescription {type=com.android.local}, ComponentInfo{com.android.settings/com.android.settings.LocalAuth}, uid 1000
        """.trimIndent()

        val parsedAuthMap = com.bintianqi.owndroid.ActivationService.parseAuthenticatorMapFromDumpsys(dumpsysAccount)
        assertEquals("com.google.android.gms", parsedAuthMap["com.google"])
        assertEquals("com.tencent.mm", parsedAuthMap["com.tencent.mm.account"])
        assertEquals("com.android.settings", parsedAuthMap["com.android.local"])

        val targets = com.bintianqi.owndroid.ActivationService.resolvePackagesToTempDisable(
            accountsRaw = dumpsysAccount,
            authenticatorMap = parsedAuthMap,
            targetPackageName = "com.example.workguard",
        )
        assertEquals(listOf("com.google.android.gms", "com.tencent.mm"), targets)
        assertFalse(com.bintianqi.owndroid.ActivationService.isSafeToTempDisablePackage("com.android.settings", "com.example.workguard"))
        assertFalse(com.bintianqi.owndroid.ActivationService.isSafeToTempDisablePackage("moe.shizuku.privileged.api", "com.example.workguard"))
    }

    @Test
    fun `unified package policy trafficMode and lockSelectedProxyToOrgGroup preserve personal vpn apps`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val pkgPolicies = listOf(
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.corp.mail",
                blockUninstall = true,
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_PROXY,
            ),
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.bank.local",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_BYPASS,
            ),
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.bad.app",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_BLOCK,
            ),
        )
        val policy = SecurityPolicy(
            version = 99L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP99",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = emptyList(),
            subscriptionName = "[ORG] Acme",
            subscriptionUrl = "https://sub.acme.test/list",
            lockSelectedProxyToOrgGroup = true,
            packagePolicies = pkgPolicies,
        )

        val reparsed = SecurityPolicy.fromJson(policy.toJsonString())
        assertTrue(reparsed.lockSelectedProxyToOrgGroup)
        assertEquals(
            com.workguard.orgpolicy.OrgAppTrafficMode.VPN_PROXY,
            reparsed.packagePolicies.first { it.packageName == "com.corp.mail" }.trafficMode
        )

        OrgPolicyLockStore.applyOrgPolicy(reparsed.toOrgGovernancePolicy("sig99"), context.packageName, "traffic-test")
        assertTrue(OrgPolicyLockStore.shouldLockSelectedProxyToOrgGroup())
        assertEquals(false, OrgPolicyLockStore.getLockedVpnBypassMode())
        assertTrue(OrgPolicyLockStore.isVpnAppLockedByOrg("com.corp.mail"))

        val mergedVpn = OrgPolicyLockStore.mergeVpnIndividualPackages(
            existingIndividual = "com.personal.browser\ncom.bank.local",
            effectiveBypass = false,
        )
        assertTrue(mergedVpn.contains("com.personal.browser"))
        assertTrue(mergedVpn.contains("com.corp.mail"))
        assertFalse(mergedVpn.contains("com.bank.local"))

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `exclave app uid routing rules outrank personal rules without altering user rules`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!

        io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.reset()
        io.nekohasekai.sagernet.database.ProfileManager.createRule(
            io.nekohasekai.sagernet.database.RuleEntity(
                name = "User-Personal-AppRule",
                enabled = true,
                packages = listOf("com.personal.game"),
                outbound = -1L,
            ),
            post = false,
        )

        val appPolicies = listOf(
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.leak.telemetry",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_BLOCK,
            ),
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.corp.crm",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_PROXY,
            ),
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.lan.printer",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_DIRECT,
            ),
        )
        val policy = SecurityPolicy(
            version = 100L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP100",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = listOf("*.corp.example"),
            enforceAlwaysOnVpn = false,
            packagePolicies = appPolicies,
        )
        OrgPolicyLockStore.applyOrgPolicy(policy.toOrgGovernancePolicy("sig100"), context.packageName, "uid-rules")

        val res = exclaveBridge.syncOrgSubscriptionAndRules(
            subscriptionName = policy.subscriptionName,
            subscriptionUrl = "",
            allowlistDomains = policy.allowedDomains,
            bypassPackages = emptyList(),
            enforceBlockNonWhitelist = false,
            blocklistDomains = emptyList(),
            lockSelectedProxyToOrgGroup = false,
            packagePolicies = OrgPolicyLockStore.buildEffectivePackagePolicies(),
        )
        assertTrue(res.isSuccess)

        val rules = io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
        val names = rules.map { it.name }
        val userIdx = names.indexOf("User-Personal-AppRule")
        val appBlockIdx = names.indexOf(OrgPolicyLockStore.ORG_APP_BLOCK_RULE_NAME)
        val appProxyIdx = names.indexOf(OrgPolicyLockStore.ORG_APP_PROXY_RULE_NAME)
        val appDirectIdx = names.indexOf(OrgPolicyLockStore.ORG_APP_DIRECT_RULE_NAME)
        assertTrue(userIdx > 0)
        assertTrue("Expected org UID block before user rule: $names", appBlockIdx in 0 until userIdx)
        assertTrue("Expected org UID proxy before user rule: $names", appProxyIdx in 0 until userIdx)
        assertTrue("Expected org UID direct before user rule: $names", appDirectIdx in 0 until userIdx)
        assertEquals(listOf("com.leak.telemetry"), rules[appBlockIdx].packages)
        assertEquals(listOf("com.corp.crm"), rules[appProxyIdx].packages)
        assertEquals(listOf("com.lan.printer"), rules[appDirectIdx].packages)

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `vpn mode flip prevents inverting personal apps and auto-locks proxyApps plus bypassMode`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val conflictPolicies = listOf(
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.corp.vpn",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_PROXY,
            ),
            com.workguard.orgpolicy.OrgPackagePolicy(
                packageName = "com.corp.bypass",
                trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_BYPASS,
            ),
        )
        assertTrue(OrgPolicyLockStore.hasVpnModeConflict(conflictPolicies))
        assertFalse(
            OrgPolicyLockStore.hasVpnModeConflict(
                listOf(
                    com.workguard.orgpolicy.OrgPackagePolicy(
                        packageName = "com.corp.vpn",
                        trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_PROXY,
                    ),
                    com.workguard.orgpolicy.OrgPackagePolicy(
                        packageName = "com.corp.direct",
                        trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_DIRECT,
                    ),
                )
            )
        )

        // Apply VPN_BYPASS org policy
        val bypassPolicy = SecurityPolicy(
            version = 101L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP101",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = emptyList(),
            packagePolicies = listOf(
                com.workguard.orgpolicy.OrgPackagePolicy(
                    packageName = "com.bank.bypass",
                    trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.VPN_BYPASS,
                ),
            ),
        )
        OrgPolicyLockStore.applyOrgPolicy(bypassPolicy.toOrgGovernancePolicy("sig101"), context.packageName, "vpn-autolock")
        assertTrue(OrgPolicyLockStore.isExclavePrefLockedByOrg("proxyApps"))
        assertTrue(OrgPolicyLockStore.isExclavePrefLockedByOrg("bypassMode"))
        assertEquals("true", OrgPolicyLockStore.getLockedExclavePrefValue("proxyApps"))
        assertEquals("true", OrgPolicyLockStore.getLockedExclavePrefValue("bypassMode"))

        // If user previously had VPN_PROXY mode (previousBypass = false), flipping to effectiveBypass = true
        // must drop old personal VPN_PROXY packages instead of turning them into bypassed apps.
        val flippedMerge = OrgPolicyLockStore.mergeVpnIndividualPackages(
            existingIndividual = "com.personal.secure.app",
            effectiveBypass = true,
            previousBypass = false,
        )
        assertEquals(listOf("com.bank.bypass"), flippedMerge)

        // When previousBypass matches effectiveBypass, personal selections stay intact.
        val sameModeMerge = OrgPolicyLockStore.mergeVpnIndividualPackages(
            existingIndividual = "com.personal.game",
            effectiveBypass = true,
            previousBypass = true,
        )
        assertEquals(listOf("com.personal.game", "com.bank.bypass"), sameModeMerge)

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `admin keypair persists across restarts and rotates on regenerateKeys`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val initialPair = com.example.admin.AdminPolicyManager.init(context)
        val initialFp = com.example.admin.AdminPolicyManager.getPublicKeyFingerprint()
        val initialPub = com.example.admin.AdminPolicyManager.getPublicKeyBase64()

        // Simulate process restart by clearing in-memory cache
        com.example.admin.AdminPolicyManager.clearMemoryCacheForTests()
        val reloadedPair = com.example.admin.AdminPolicyManager.init(context)
        assertEquals(initialFp, com.example.admin.AdminPolicyManager.getPublicKeyFingerprint())
        assertEquals(initialPub, com.example.admin.AdminPolicyManager.getPublicKeyBase64())

        val sig = CryptoEngine.sign("hello-workguard", reloadedPair.private)
        assertTrue(CryptoEngine.verify("hello-workguard", sig, initialPair.public))

        // Rotate keys and verify new key persists
        val rotated = com.example.admin.AdminPolicyManager.regenerateKeys(context)
        val rotatedFp = CryptoEngine.computeFingerprint(rotated.public)
        assertFalse(rotatedFp == initialFp)

        com.example.admin.AdminPolicyManager.clearMemoryCacheForTests()
        com.example.admin.AdminPolicyManager.init(context)
        assertEquals(rotatedFp, com.example.admin.AdminPolicyManager.getPublicKeyFingerprint())
    }

    @Test
    fun `owndroid staging session records changes without mutating OrgPolicyLockStore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        com.workguard.orgpolicy.OrgStagingSession.resetForTests()

        com.workguard.orgpolicy.OrgStagingSession.startOwnDroidStaging(
            restrictions = setOf(UserManager.DISALLOW_USB_FILE_TRANSFER),
            systemOptions = mapOf("sys_camera_disabled" to false),
            packagePolicies = emptyList(),
            alwaysOnVpn = true,
        )
        assertTrue(com.workguard.orgpolicy.OrgStagingSession.isOwnDroidStaging())
        com.workguard.orgpolicy.OrgStagingSession.recordRestriction(UserManager.DISALLOW_BLUETOOTH, true)
        com.workguard.orgpolicy.OrgStagingSession.recordSystemOption("sys_camera_disabled", true)
        com.workguard.orgpolicy.OrgStagingSession.recordPackagePolicyChange("com.demo.app") {
            it.copy(hide = true, lockManagement = true)
        }
        com.workguard.orgpolicy.OrgStagingSession.recordAlwaysOnVpn(false)

        val finished = com.workguard.orgpolicy.OrgStagingSession.finishOwnDroidStaging()
        assertEquals(com.workguard.orgpolicy.StagingTarget.OWNDROID, finished.target)
        assertTrue(finished.restrictions.contains(UserManager.DISALLOW_BLUETOOTH))
        assertEquals(true, finished.systemOptions["sys_camera_disabled"])
        assertEquals(true, finished.packagePolicies["com.demo.app"]?.hide)
        assertEquals(false, finished.alwaysOnVpn)
        assertFalse(com.workguard.orgpolicy.OrgStagingSession.isStaging())

        // Consuming once clears completed result
        assertNotNull(com.workguard.orgpolicy.OrgStagingSession.consumeCompletedResult())
        assertEquals(null, com.workguard.orgpolicy.OrgStagingSession.consumeCompletedResult())

        // OrgPolicyLockStore remains untouched by staging
        assertFalse(OrgPolicyLockStore.isRestrictionLockedByOrg(UserManager.DISALLOW_BLUETOOTH))
        assertFalse(OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_camera_disabled"))

        com.workguard.orgpolicy.OrgStagingSession.resetForTests()
    }

    @Test
    fun `exclave diff staging captures changed prefs and restores baseline snapshot`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        com.workguard.orgpolicy.OrgStagingSession.resetForTests()

        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!
        val baseline = exclaveBridge.captureCurrentGlobalPrefs()
        val origAllowAccess = io.nekohasekai.sagernet.database.DataStore.allowAccess
        val origProxyApps = io.nekohasekai.sagernet.database.DataStore.proxyApps
        val origBypassMode = io.nekohasekai.sagernet.database.DataStore.bypass
        val origIndividual = io.nekohasekai.sagernet.database.DataStore.individual

        com.workguard.orgpolicy.OrgStagingSession.startExclaveStaging(
            existingExclavePrefs = emptyMap(),
            packagePolicies = emptyList(),
            baselinePrefs = baseline,
        )

        // Simulate admin toggling settings and per-app VPN during staging
        io.nekohasekai.sagernet.database.DataStore.allowAccess = !origAllowAccess
        io.nekohasekai.sagernet.database.DataStore.proxyApps = true
        io.nekohasekai.sagernet.database.DataStore.bypass = true
        io.nekohasekai.sagernet.database.DataStore.individual = "com.staged.bypass.app"
        com.workguard.orgpolicy.OrgStagingSession.recordExclavePref("allowAccess", (!origAllowAccess).toString())

        val capture = exclaveBridge.exportDiffStagingCapture(
            baselinePrefs = baseline,
            restoreBaselinePrefs = true,
        ).getOrThrow()

        assertEquals((!origAllowAccess).toString(), capture.changedPrefs["allowAccess"])
        assertEquals(true, capture.vpnMode)
        assertEquals(setOf("com.staged.bypass.app"), capture.vpnPackages)
        assertTrue(capture.backupJson.isNotBlank())
        val summary = exclaveBridge.inspectConfigBackupJson(capture.backupJson)
        assertTrue(summary.valid)
        assertEquals(0, summary.settingCount)

        // Baseline must have been cleanly restored on device
        assertEquals(origAllowAccess, io.nekohasekai.sagernet.database.DataStore.allowAccess)
        assertEquals(origProxyApps, io.nekohasekai.sagernet.database.DataStore.proxyApps)
        assertEquals(origBypassMode, io.nekohasekai.sagernet.database.DataStore.bypass)
        assertEquals(origIndividual, io.nekohasekai.sagernet.database.DataStore.individual)

        val result = com.workguard.orgpolicy.OrgStagingSession.finishExclaveStaging(capture)
        assertEquals(
            com.workguard.orgpolicy.OrgAppTrafficMode.VPN_BYPASS,
            result.packagePolicies["com.staged.bypass.app"]?.trafficMode,
        )
        com.workguard.orgpolicy.OrgStagingSession.resetForTests()
    }

    @Test
    fun `downer exit skips sideloaded uninstall when no org policy accepted or exitWipeSideloaded is false`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        // Case 1: No org policy accepted -> must never wipe sideloaded apps
        assertFalse(DownerCleaner.hasActiveOrgPolicy())
        assertFalse(DownerCleaner.shouldWipeSideloadedOnExit())

        val noOrgResult = DownerCleaner.executeCleanExit(context) { _, _, _ -> }
        assertEquals(0, noOrgResult.totalTargetCount)
        assertEquals(0, noOrgResult.uninstalledCount)
        assertEquals(0, noOrgResult.failedCount)
        assertTrue(noOrgResult.summaryMessage.contains("未接受组织管控"))

        // Case 2: Org policy accepted with exitWipeSideloaded = false -> skip uninstall
        val preservePolicy = SecurityPolicy(
            version = 200L,
            issuedAt = 1700000000000L,
            adminFingerprint = "FP200",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = listOf("corp.internal"),
            exitWipeSideloaded = false,
            enforceAlwaysOnVpn = false,
        )
        OrgPolicyLockStore.applyOrgPolicy(preservePolicy.toOrgGovernancePolicy("sig200"), context.packageName, "preserve-test")
        assertTrue(DownerCleaner.hasActiveOrgPolicy())
        assertFalse(DownerCleaner.shouldWipeSideloadedOnExit())

        val preserveResult = DownerCleaner.executeCleanExit(context) { _, _, _ -> }
        assertEquals(0, preserveResult.totalTargetCount)
        assertEquals(0, preserveResult.uninstalledCount)
        assertTrue(preserveResult.summaryMessage.contains("免卸载"))

        // Case 3: Org policy accepted with exitWipeSideloaded = true -> wipe enabled
        val wipePolicy = preservePolicy.copy(version = 201L, exitWipeSideloaded = true)
        OrgPolicyLockStore.applyOrgPolicy(wipePolicy.toOrgGovernancePolicy("sig201"), context.packageName, "wipe-test")
        assertTrue(DownerCleaner.hasActiveOrgPolicy())
        assertTrue(DownerCleaner.shouldWipeSideloadedOnExit())

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `domain sanitizer strips schemes ports paths and validates package names`() {
        val parsed = SecurityPolicy.parseDomainRules(
            """
            https://Corp.Internal:8443/sso/login?next=1#frag
            http://*.Pages.Dev/app/
            domain:https://Api.Example.COM/v1
            full:portal.company.org:443
            domain_regex:^.*\.internal$
            https://
            """.trimIndent()
        )
        assertEquals(
            listOf(
                "corp.internal",
                "*.pages.dev",
                "domain:api.example.com",
                "full:portal.company.org",
                "domain_regex:^.*\\.internal$",
            ),
            parsed,
        )

        assertTrue(OrgPolicyLockStore.isValidPackageName("com.example.workguard"))
        assertTrue(OrgPolicyLockStore.isValidPackageName("org.thoughtcrime.securesms"))
        assertFalse(OrgPolicyLockStore.isValidPackageName("singlesegment"))
        assertFalse(OrgPolicyLockStore.isValidPackageName("com.example.with space"))
        assertFalse(OrgPolicyLockStore.isValidPackageName("123.invalid.pkg"))
        assertFalse(OrgPolicyLockStore.isValidPackageName("https://com.example.app"))
    }

    @Test
    fun `device control facade privilegeState flow syncs with OwnDroid container privilegeState`() {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        val container = com.bintianqi.owndroid.OwnDroidInitializer.getContainer(context)

        val initial = com.example.admin.DeviceControlFacade.refreshPrivilegeState(context)
        assertFalse(initial.isPrivilegeActive)
        assertEquals(initial, com.example.admin.DeviceControlFacade.privilegeState.value)

        // Simulate OwnDroid privilege activation updating container.privilegeState
        container.privilegeState.value = com.bintianqi.owndroid.utils.PrivilegeStatus(
            device = true,
            profile = false,
            dhizuku = false,
            affiliated = true,
        )
        val updated = com.example.admin.DeviceControlFacade.refreshPrivilegeState(context, syncOwnDroid = false)
        assertTrue(updated.isDeviceOwner)
        assertTrue(updated.isPrivilegeActive)
        assertTrue(com.example.admin.DeviceControlFacade.privilegeState.value.isPrivilegeActive)

        // Restore real privilege state
        com.example.admin.DeviceControlFacade.refreshPrivilegeState(context, syncOwnDroid = true)
        assertFalse(com.example.admin.DeviceControlFacade.privilegeState.value.isPrivilegeActive)
    }

    @Test
    fun `owndroid deep link to app_lock_settings starts without ViewModel creation crash`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ownDroidActivityClass = Class.forName(com.bintianqi.owndroid.MainActivity::class.java.name)
            .asSubclass(android.app.Activity::class.java)
        val intent = android.content.Intent(context, ownDroidActivityClass).apply {
            putExtra("extra_start_destination", "app_lock_settings")
        }
        val controller = org.robolectric.Robolectric.buildActivity(ownDroidActivityClass, intent)
            .create()
            .start()
            .resume()
        val activity = controller.get()
        assertNotNull(activity)
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun `owndroid settings repository persists displayDangerousFeatures toggle`() {
        val tempFile = java.io.File.createTempFile("owndroid_settings_", ".json")
        try {
            val repo = com.bintianqi.owndroid.feature.settings.SettingsRepository(tempFile)
            repo.update { it.displayDangerousFeatures = true }

            val reloaded = com.bintianqi.owndroid.feature.settings.SettingsRepository(tempFile)
            assertTrue(reloaded.data.displayDangerousFeatures)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `installerx api23 compat channel and package manager helpers work cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempZip = java.io.File.createTempFile("installerx_compat_", ".zip")
        try {
            java.util.zip.ZipOutputStream(tempZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("hello.txt"))
                zos.write("workguard-compat".toByteArray())
                zos.closeEntry()
            }

            // Verify FileEntity.openChannel() and ZipFileEntity read without File.toPath()
            val fileEntity = com.rosan.installer.domain.engine.model.source.DataEntity.FileEntity(tempZip.absolutePath)
            fileEntity.openChannel().use { channel ->
                assertTrue(channel.size() > 0L)
            }
            val zipEntity = com.rosan.installer.domain.engine.model.source.DataEntity.ZipFileEntity(
                name = "hello.txt",
                parent = fileEntity,
            )
            val content = zipEntity.getInputStream()?.bufferedReader()?.use { it.readText() }
            assertEquals("workguard-compat", content)

            // Verify PackageManager compat helpers on API 34 delegate to platform APIs
            val uid = context.packageManager.getPackageUidCompat(context.packageName)
            assertEquals(android.os.Process.myUid(), uid)
            assertEquals(
                context.packageManager.canRequestPackageInstalls(),
                context.packageManager.canRequestPackageInstallsCompat(),
            )
            assertEquals(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                com.rosan.installer.util.pm.buildUnknownSourceSettingsIntent(context.packageName).action,
            )
        } finally {
            tempZip.delete()
        }
    }

    @Test
    fun `installerx on android 6 sdk 23 opens channels reads zips and guards api 24 plus package manager calls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempZip = java.io.File.createTempFile("installerx_api23_", ".zip")
        val origSdkInt = android.os.Build.VERSION.SDK_INT
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build.VERSION::class.java,
                "SDK_INT",
                android.os.Build.VERSION_CODES.M,
            )

            java.util.zip.ZipOutputStream(tempZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("manifest.txt"))
                zos.write("android-6-ok".toByteArray())
                zos.closeEntry()
            }

            val fileEntity = com.rosan.installer.domain.engine.model.source.DataEntity.FileEntity(tempZip.absolutePath)
            val content = com.rosan.installer.domain.engine.model.source.DataEntity.ZipFileEntity(
                name = "manifest.txt",
                parent = fileEntity,
            ).getInputStream()?.bufferedReader()?.use { it.readText() }
            assertEquals("android-6-ok", content)

            assertTrue(context.packageManager.canRequestPackageInstallsCompat())
            assertEquals(
                android.os.Process.myUid(),
                context.packageManager.getPackageUidCompat(context.packageName),
            )
            assertEquals(
                android.provider.Settings.ACTION_SECURITY_SETTINGS,
                com.rosan.installer.util.pm.buildUnknownSourceSettingsIntent(context.packageName).action,
            )
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build.VERSION::class.java,
                "SDK_INT",
                origSdkInt,
            )
            tempZip.delete()
        }
    }

    @Test
    fun `installerx on android 7 sdk 24 preserves caller fd when nio transfer fails and maps zip error`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceFile = java.io.File.createTempFile("installerx_n_src_", ".apk")
        val destFile = java.io.File.createTempFile("installerx_n_dst_", ".apk")
        val origSdkInt = android.os.Build.VERSION.SDK_INT
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build.VERSION::class.java,
                "SDK_INT",
                android.os.Build.VERSION_CODES.N,
            )

            val payload = "PK\u0003\u0004android7-test-payload".toByteArray()
            sourceFile.writeBytes(payload)

            val pfd = android.os.ParcelFileDescriptor.open(
                sourceFile,
                android.os.ParcelFileDescriptor.MODE_READ_ONLY,
            )
            pfd.use {
                val progress = kotlinx.coroutines.flow.MutableSharedFlow<com.rosan.installer.domain.session.model.ProgressEntity>(
                    extraBufferCapacity = 16,
                )

                // Requesting more bytes than file length must fail without closing caller's FileDescriptor
                var threw = false
                try {
                    com.rosan.installer.data.session.util.transferWithProgress(
                        sourceFd = pfd.fileDescriptor,
                        sourceOffset = 0L,
                        destFile = destFile,
                        totalSize = payload.size.toLong() + 512L,
                        progressFlow = progress,
                    )
                } catch (_: java.io.IOException) {
                    threw = true
                }
                assertTrue("Expected NIO transfer failure on oversized range", threw)
                assertTrue("Caller FileDescriptor must remain open for fallback stream copy", pfd.fileDescriptor.valid())

                // Valid transfer completes with exact bytes while still preserving caller's FileDescriptor
                com.rosan.installer.data.session.util.transferWithProgress(
                    sourceFd = pfd.fileDescriptor,
                    sourceOffset = 0L,
                    destFile = destFile,
                    totalSize = payload.size.toLong(),
                    progressFlow = progress,
                )
                assertTrue(pfd.fileDescriptor.valid())
                assertTrue(payload.contentEquals(destFile.readBytes()))
            }

            // Pipe descriptor must fail cleanly without closing the pipe FD
            val pipe = android.os.ParcelFileDescriptor.createPipe()
            try {
                val progress = kotlinx.coroutines.flow.MutableSharedFlow<com.rosan.installer.domain.session.model.ProgressEntity>(
                    extraBufferCapacity = 16,
                )
                var pipeThrew = false
                try {
                    com.rosan.installer.data.session.util.transferWithProgress(
                        sourceFd = pipe[0].fileDescriptor,
                        sourceOffset = 0L,
                        destFile = destFile,
                        totalSize = 16L,
                        progressFlow = progress,
                    )
                } catch (_: java.io.IOException) {
                    pipeThrew = true
                }
                assertTrue("Expected non-regular pipe FD to reject NIO transfer cleanly", pipeThrew)
                assertTrue("Pipe FD must stay valid for legacy stream fallback", pipe[0].fileDescriptor.valid())
            } finally {
                pipe[0].close()
                pipe[1].close()
            }

            val zipErrMsg = java.util.zip.ZipError("zip error").getErrorMessage(context)
            assertEquals(
                context.getString(com.rosan.installer.R.string.exception_zip_exception),
                zipErrMsg,
            )
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build.VERSION::class.java,
                "SDK_INT",
                origSdkInt,
            )
            sourceFile.delete()
            destFile.delete()
        }
    }

    @Test
    fun `policy repository enforces anti-downgrade anti-replay and public key pinning safeguards and resets on downer exit`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.policy.PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val keyA = CryptoEngine.generateKeyPair()
        val keyB = CryptoEngine.generateKeyPair()
        val fpA = CryptoEngine.computeFingerprint(keyA.public)
        val fpB = CryptoEngine.computeFingerprint(keyB.public)

        // 1. Initial valid policy v1 signed with Key A
        val pol1 = SecurityPolicy(
            version = 10L,
            issuedAt = 1_700_000_000_000L,
            adminFingerprint = fpA,
            telemetryBlacklist = emptyList(),
            allowedApps = listOf("com.corp.app"),
            allowedDomains = listOf("corp.example"),
            orgName = "Security Org",
        )
        val json1 = pol1.toJsonString()
        val sig1 = CryptoEngine.sign(json1, keyA.private)
        val armored1 = CryptoEngine.createArmoredPolicyText(json1, sig1, keyA.public)

        val res1 = com.example.policy.PolicyRepository.importFromArmoredText(context, armored1)
        assertTrue("Initial policy v10 must apply successfully: $res1", res1 is com.example.policy.PolicySyncResult.Success)
        assertEquals(10L, com.example.policy.PolicyRepository.currentPolicy.value?.version)

        // 2. Exact replay attack (same payload hash and signature)
        val resReplay = com.example.policy.PolicyRepository.importFromArmoredText(context, armored1)
        assertTrue("Identical replay must be rejected: $resReplay", resReplay is com.example.policy.PolicySyncResult.Error)
        assertTrue((resReplay as com.example.policy.PolicySyncResult.Error).error.contains("策略重放"))

        // 3. Downgrade attack (version 9 <= 10)
        val polDowngrade = pol1.copy(version = 9L, issuedAt = 1_700_000_010_000L)
        val jsonDowngrade = polDowngrade.toJsonString()
        val sigDowngrade = CryptoEngine.sign(jsonDowngrade, keyA.private)
        val armoredDowngrade = CryptoEngine.createArmoredPolicyText(jsonDowngrade, sigDowngrade, keyA.public)
        val resDowngrade = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredDowngrade)
        assertTrue("Downgrade must be rejected: $resDowngrade", resDowngrade is com.example.policy.PolicySyncResult.Error)
        assertTrue((resDowngrade as com.example.policy.PolicySyncResult.Error).error.contains("降级攻击"))

        // 4. Timestamp rollback attack (version 11 > 10, but issuedAt <= 1_700_000_000_000L)
        val polRollback = pol1.copy(version = 11L, issuedAt = 1_699_999_999_000L)
        val jsonRollback = polRollback.toJsonString()
        val sigRollback = CryptoEngine.sign(jsonRollback, keyA.private)
        val armoredRollback = CryptoEngine.createArmoredPolicyText(jsonRollback, sigRollback, keyA.public)
        val resRollback = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredRollback)
        assertTrue("Timestamp rollback must be rejected: $resRollback", resRollback is com.example.policy.PolicySyncResult.Error)
        assertTrue((resRollback as com.example.policy.PolicySyncResult.Error).error.contains("时间戳回滚"))

        // 5. Rogue admin public key takeover attack (signed with Key B while Key A is pinned)
        val polRogue = pol1.copy(version = 12L, issuedAt = 1_700_000_020_000L, adminFingerprint = fpB)
        val jsonRogue = polRogue.toJsonString()
        val sigRogue = CryptoEngine.sign(jsonRogue, keyB.private)
        val armoredRogue = CryptoEngine.createArmoredPolicyText(jsonRogue, sigRogue, keyB.public)
        val resRogue = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredRogue)
        assertTrue("Rogue admin key must be rejected by key pinning: $resRogue", resRogue is com.example.policy.PolicySyncResult.Error)
        assertTrue((resRogue as com.example.policy.PolicySyncResult.Error).error.contains("公钥不匹配"))

        // 6. Legitimate upgrade (Key A, version 11 > 10, issuedAt 1_700_000_030_000 > 1_700_000_000_000, fresh nonce)
        val polReusedNonce = pol1.copy(version = 11L, issuedAt = 1_700_000_030_000L, orgName = "Security Org v2")
        val jsonReused = polReusedNonce.toJsonString()
        val armoredReused = CryptoEngine.createArmoredPolicyText(jsonReused, CryptoEngine.sign(jsonReused, keyA.private), keyA.public)
        val resReused = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredReused)
        assertTrue("Reused nonce must be rejected: $resReused", resReused is com.example.policy.PolicySyncResult.Error)
        assertTrue((resReused as com.example.policy.PolicySyncResult.Error).error.contains("Nonce"))

        val polUpgrade = pol1.copy(
            version = 11L,
            issuedAt = 1_700_000_030_000L,
            nonce = java.util.UUID.randomUUID().toString(),
            orgName = "Security Org v2",
        )
        val jsonUpgrade = polUpgrade.toJsonString()
        val sigUpgrade = CryptoEngine.sign(jsonUpgrade, keyA.private)
        val armoredUpgrade = CryptoEngine.createArmoredPolicyText(jsonUpgrade, sigUpgrade, keyA.public)
        val resUpgrade = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredUpgrade)
        assertTrue("Valid upgrade must succeed: $resUpgrade", resUpgrade is com.example.policy.PolicySyncResult.Success)
        assertEquals(11L, com.example.policy.PolicyRepository.currentPolicy.value?.version)
        assertEquals("Security Org v2", com.example.policy.PolicyRepository.currentPolicy.value?.orgName)

        // 7. Safe exit (Downer) clears pinned public key and version counters
        com.example.policy.PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        // 8. Device can now enroll with a fresh authority (Key B, version 1, fresh nonce)
        val polFresh = pol1.copy(
            version = 1L,
            issuedAt = 1_700_000_040_000L,
            nonce = java.util.UUID.randomUUID().toString(),
            adminFingerprint = fpB,
        )
        val jsonFresh = polFresh.toJsonString()
        val sigFresh = CryptoEngine.sign(jsonFresh, keyB.private)
        val armoredFresh = CryptoEngine.createArmoredPolicyText(jsonFresh, sigFresh, keyB.public)
        val resFresh = com.example.policy.PolicyRepository.importFromArmoredText(context, armoredFresh)
        assertTrue("Fresh enrollment after exit must succeed: $resFresh", resFresh is com.example.policy.PolicySyncResult.Success)
        assertEquals(1L, com.example.policy.PolicyRepository.currentPolicy.value?.version)

        com.example.policy.PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `owndroid unlocked package policy applies without locking OwnDroid UI flags or actions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val unlockedPkg = com.workguard.orgpolicy.OrgPackagePolicy(
            packageName = "com.optional.tool",
            suspend = true,
            hide = false,
            blockUninstall = true,
            disableUserControl = true,
            disableMeteredData = true,
            keepAfterUninstall = true,
            blockInstall = true,
            protectKeepAlive = true,
            lockManagement = false,
            trafficMode = com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_PROXY,
            blockNetworkOnDisableFail = true,
        )
        val lockedPkg = com.workguard.orgpolicy.OrgPackagePolicy(
            packageName = "com.strict.tool",
            suspend = true,
            hide = true,
            blockUninstall = true,
            lockManagement = true,
        )
        val policy = SecurityPolicy(
            version = 301L,
            issuedAt = 1_700_000_000_000L,
            adminFingerprint = "FP301",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = listOf("*.corp.internal"),
            packagePolicies = listOf(unlockedPkg, lockedPkg),
        )
        OrgPolicyLockStore.applyOrgPolicy(policy.toOrgGovernancePolicy("sig301"), context.packageName, "unlock-pkg-test")

        // Unlocked package must remain editable in OwnDroid UI & actions
        assertFalse(OrgPolicyLockStore.isPackageControlLockedByOrg("com.optional.tool"))
        assertFalse(OrgPolicyLockStore.isPackageActionLockedByOrg("com.optional.tool"))
        assertFalse(OrgPolicyLockStore.isInstallBlockedByOrg("com.optional.tool"))
        assertFalse(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.optional.tool", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertFalse(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.optional.tool", OrgPolicyLockStore.PKG_FLAG_HIDE))
        assertFalse(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.optional.tool", OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL))
        assertFalse(com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked("com.optional.tool", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertFalse(com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageActionLocked("com.optional.tool"))
        assertEquals(null, com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageLockHint("com.optional.tool"))
        assertTrue(com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageAdvisoryHint("com.optional.tool")?.contains("推荐") == true)

        // Locked package remains strictly locked
        assertTrue(OrgPolicyLockStore.isPackageControlLockedByOrg("com.strict.tool"))
        assertTrue(OrgPolicyLockStore.isPackageActionLockedByOrg("com.strict.tool"))
        assertTrue(OrgPolicyLockStore.isPackageFlagLockedByOrg("com.strict.tool", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertTrue(com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked("com.strict.tool", OrgPolicyLockStore.PKG_FLAG_SUSPEND))
        assertTrue(com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageActionLocked("com.strict.tool"))

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `telemetry targets expanded safely and disable-fail fallback plus user network block sync Exclave UID rules`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!
        io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.reset()

        val telemetryPkgs = com.example.admin.DeviceControlFacade.KNOWN_SURVEILLANCE_TARGETS.map { it.packageName }.toSet()
        assertTrue("Expected >= 25 telemetry targets, got ${telemetryPkgs.size}", telemetryPkgs.size >= 25)
        assertTrue(telemetryPkgs.contains("com.miui.daemon"))
        assertTrue(telemetryPkgs.contains("com.xiaomi.joyose"))
        assertTrue(telemetryPkgs.contains("com.heytap.ads"))
        assertTrue(telemetryPkgs.contains("com.vivo.abe"))
        assertTrue(telemetryPkgs.contains("com.huawei.bd"))
        assertTrue(telemetryPkgs.contains("com.meizu.statsrpk"))
        assertFalse(telemetryPkgs.contains("com.android.settings"))
        assertFalse(telemetryPkgs.contains("android"))

        // User creates a personal rule before firewall / org rules
        io.nekohasekai.sagernet.database.ProfileManager.createRule(
            io.nekohasekai.sagernet.database.RuleEntity(
                name = "User-Custom-Rule",
                enabled = true,
                domains = "domain:example.org",
                outbound = 0L,
            ),
            post = false,
        )

        val pol = SecurityPolicy(
            version = 302L,
            issuedAt = 1_700_000_000_000L,
            adminFingerprint = "FP302",
            telemetryBlacklist = listOf("com.miui.daemon"),
            allowedApps = emptyList(),
            allowedDomains = listOf("*.corp.internal"),
            enforceAlwaysOnVpn = false,
            packagePolicies = listOf(
                com.workguard.orgpolicy.OrgPackagePolicy(
                    packageName = "com.miui.daemon",
                    suspend = true,
                    hide = true,
                    lockManagement = true,
                    blockNetworkOnDisableFail = true,
                ),
            ),
        )
        OrgPolicyLockStore.applyOrgPolicy(pol.toOrgGovernancePolicy("sig302"), context.packageName, "telemetry-fallback")

        // Simulate DPM disable failure -> fallback network block + user manual standalone firewall block
        OrgPolicyLockStore.recordDisableOutcome(
            failedPackages = setOf("com.miui.daemon"),
            fallbackNetworkBlockPackages = setOf("com.miui.daemon"),
        )
        OrgPolicyLockStore.setUserNetworkBlockedPackage("com.user.nospy", true)
        assertTrue(exclaveBridge.syncNetworkBlockRules().isSuccess)

        val rules = io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
        val failRule = rules.firstOrNull { it.name == OrgPolicyLockStore.ORG_DISABLE_FAIL_BLOCK_RULE_NAME }
        val userRule = rules.firstOrNull { it.name == OrgPolicyLockStore.USER_NET_BLOCK_RULE_NAME }
        val personalRule = rules.firstOrNull { it.name == "User-Custom-Rule" }
        assertNotNull(failRule)
        assertNotNull(userRule)
        assertNotNull(personalRule)
        assertEquals(listOf("com.miui.daemon"), failRule!!.packages)
        assertEquals(-2L, failRule.outbound)
        assertEquals(listOf("com.user.nospy"), userRule!!.packages)
        assertEquals(-2L, userRule.outbound)
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_DISABLE_FAIL_BLOCK_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.USER_NET_BLOCK_RULE_NAME))
        assertTrue(rules.indexOf(failRule) < rules.indexOf(personalRule))
        assertTrue(rules.indexOf(userRule) < rules.indexOf(personalRule))

        // Downer clears org fallback lock while preserving user's own firewall block list
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_DISABLE_FAIL_BLOCK_RULE_NAME))
        assertTrue(OrgPolicyLockStore.reloadFromDisk().networkBlockedFallbackPackages.isEmpty())
        assertTrue(OrgPolicyLockStore.reloadFromDisk().userNetworkBlockedPackages.contains("com.user.nospy"))
        OrgPolicyLockStore.setUserNetworkBlockedPackage("com.user.nospy", false)
    }

    @Test
    fun `exclave overlaid routing pins locked ORG rules to ORG group while allowing foreign personal node for recommended domains`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!

        io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.reset()
        io.nekohasekai.sagernet.database.SagerDatabase.proxyDao.reset()
        io.nekohasekai.sagernet.database.SagerDatabase.groupDao.reset()

        val orgGroup = io.nekohasekai.sagernet.database.GroupManager.createGroup(
            io.nekohasekai.sagernet.database.ProxyGroup(
                name = "[ORG] AcmeCorp",
                type = io.nekohasekai.sagernet.GroupType.BASIC,
            )
        )
        val personalGroup = io.nekohasekai.sagernet.database.GroupManager.createGroup(
            io.nekohasekai.sagernet.database.ProxyGroup(
                name = "Personal Foreign Nodes",
                type = io.nekohasekai.sagernet.GroupType.BASIC,
            )
        )
        val orgNode = io.nekohasekai.sagernet.database.ProfileManager.createProfile(
            orgGroup.id,
            io.nekohasekai.sagernet.fmt.socks.SOCKSBean().apply {
                name = "Corp-Gateway-Node"
                serverAddress = "10.10.0.1"
                serverPort = 1080
            }
        )
        val personalForeignNode = io.nekohasekai.sagernet.database.ProfileManager.createProfile(
            personalGroup.id,
            io.nekohasekai.sagernet.fmt.socks.SOCKSBean().apply {
                name = "Personal-US-Foreign-Node"
                serverAddress = "198.51.100.25"
                serverPort = 1080
            }
        )

        // User selects personal foreign node while lockSelectedProxyToOrgGroup == false
        io.nekohasekai.sagernet.database.DataStore.selectedGroup = personalGroup.id
        io.nekohasekai.sagernet.database.DataStore.selectedProxy = personalForeignNode.id
        io.nekohasekai.sagernet.database.ProfileManager.createRule(
            io.nekohasekai.sagernet.database.RuleEntity(
                name = "User-Personal-DeepSeek",
                enabled = true,
                domains = "domain:example.net",
                outbound = 0L,
            ),
            post = false,
        )

        val policy = SecurityPolicy(
            version = 303L,
            issuedAt = 1_700_000_000_000L,
            adminFingerprint = "FP303",
            telemetryBlacklist = emptyList(),
            allowedApps = emptyList(),
            allowedDomains = listOf("*.corp.internal"),
            blockedDomains = listOf("*.tiktok.com"),
            recommendedDomains = listOf("*.deepseek.com", "*.proton.me"),
            subscriptionName = "AcmeCorp",
            enforceBlockNonWhitelist = false,
            enforceAlwaysOnVpn = false,
            lockSelectedProxyToOrgGroup = false,
        )
        val orgPol = policy.toOrgGovernancePolicy("sig303")
        OrgPolicyLockStore.applyOrgPolicy(orgPol, context.packageName, "overlaid-routing-test")

        val syncRes = exclaveBridge.syncOrgSubscriptionAndRules(
            subscriptionName = policy.subscriptionName,
            subscriptionUrl = "",
            allowlistDomains = policy.allowedDomains,
            bypassPackages = emptyList(),
            enforceBlockNonWhitelist = false,
            blocklistDomains = policy.blockedDomains,
            lockSelectedProxyToOrgGroup = false,
            packagePolicies = emptyList(),
        )
        assertTrue(syncRes.isSuccess)
        // Recommended rule is NOT auto-inserted during policy sync
        assertTrue(
            io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
                .none { it.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        )
        // User manually views and applies recommended domains
        assertTrue(
            exclaveBridge.applyManualRecommendedExclaveItems(
                recommendedDomains = policy.recommendedDomains,
            ).isSuccess
        )
        // Selected proxy stays on user's foreign IP node!
        assertEquals(personalForeignNode.id, io.nekohasekai.sagernet.database.DataStore.selectedProxy)

        val plan = io.nekohasekai.sagernet.fmt.resolveOrgOverlaidRoutingPlan(personalForeignNode, forTest = false)
        assertEquals(io.nekohasekai.sagernet.RouteMode.RULE, plan.effectiveRouteMode)
        assertEquals(orgNode.id, plan.orgFallbackProxyId)

        val blockEntry = plan.entries.firstOrNull { it.rule.name == OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME }
        val corpEntry = plan.entries.firstOrNull { it.rule.name == OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME }
        val deepseekEntry = plan.entries.firstOrNull { it.rule.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        val userEntry = plan.entries.firstOrNull { it.rule.name == "User-Personal-DeepSeek" }

        assertNotNull(blockEntry)
        assertNotNull(corpEntry)
        assertNotNull(deepseekEntry)
        assertNotNull(userEntry)
        assertEquals(-2L, blockEntry!!.effectiveOutbound)
        // Locked corp allowlist routes to [ORG] group node even when selectedProxy is user's personal foreign IP node
        assertEquals(orgNode.id, corpEntry!!.effectiveOutbound)
        // Recommended & personal rules resolve to 0L (selectedProxy = personalForeignNode)
        assertEquals(0L, deepseekEntry!!.effectiveOutbound)
        assertEquals(0L, userEntry!!.effectiveOutbound)

        assertTrue(plan.entries.indexOf(blockEntry) < plan.entries.indexOf(corpEntry))
        assertTrue(plan.entries.indexOf(corpEntry) < plan.entries.indexOf(deepseekEntry))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME))

        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `recommended configs are never auto-applied on sync and work on manual apply without overwriting user edits`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        com.example.policy.PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        val exclaveBridge = com.workguard.orgpolicy.OrgBridgeRegistry.exclaveBridge!!
        io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.reset()
        exclaveBridge.applyOrgGlobalPreferences(mapOf(io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT to "false"))

        val (_, armored) = com.example.admin.AdminPolicyManager.signPolicy(
            version = 404L,
            orgName = "Flexible Corp",
            enforceAlwaysOnVpn = false,
            allowedDomains = listOf("*.corp.internal"),
            recommendedDomains = listOf("*.deepseek.com", "*.proton.me"),
            recommendedRestrictions = listOf(UserManager.DISALLOW_FUN),
            recommendedSystemOptions = mapOf("sys_camera_disabled" to false),
            recommendedExclavePrefs = mapOf(io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT to "true"),
            packagePolicies = listOf(
                com.workguard.orgpolicy.OrgPackagePolicy(
                    packageName = "com.miui.analytics",
                    suspend = true,
                    hide = true,
                    lockManagement = false,
                    blockNetworkOnDisableFail = true,
                ),
            ),
        )
        val env = CryptoEngine.parseArmoredPolicyText(armored)!!
        val reparsed = SecurityPolicy.fromJson(env.payloadJson)
        assertEquals(listOf("*.deepseek.com", "*.proton.me"), reparsed.recommendedDomains)
        assertEquals(listOf(UserManager.DISALLOW_FUN), reparsed.recommendedRestrictions)
        assertEquals(false, reparsed.recommendedSystemOptions["sys_camera_disabled"])
        assertEquals("true", reparsed.recommendedExclavePrefs[io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT])
        assertTrue(reparsed.packagePolicies.first { it.packageName == "com.miui.analytics" }.blockNetworkOnDisableFail)

        // Apply policy via PolicyRepository -> enforced items only, recommended items NOT auto-applied
        val syncResult = com.example.policy.PolicyRepository.importFromArmoredText(context, armored)
        assertTrue("Expected PolicySyncResult.Success, got $syncResult", syncResult is com.example.policy.PolicySyncResult.Success)

        val lockState = OrgPolicyLockStore.reloadFromDisk()
        assertFalse(
            "Non-locked recommended package must NOT enter lockedPackagePolicies",
            lockState.lockedPackagePolicies.containsKey("com.miui.analytics"),
        )
        assertTrue(
            "Non-locked recommended package must remain available in recommendedPackagePolicies",
            lockState.recommendedPackagePolicies.any { it.packageName == "com.miui.analytics" },
        )
        assertTrue(
            "Effective enforced policies must exclude lockManagement=false entries",
            OrgPolicyLockStore.buildEffectivePackagePolicies().none { it.packageName == "com.miui.analytics" },
        )
        assertTrue(
            "Recommended domains must NOT be auto-applied during policy sync",
            io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
                .none { it.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        )
        assertEquals(
            "Recommended Exclave prefs must NOT be auto-applied during policy sync",
            "false",
            exclaveBridge.captureCurrentGlobalPrefs()[io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT]
        )

        // User manually applies recommended domains and Exclave prefs from UI
        assertTrue(com.example.policy.PolicyRepository.applyRecommendedDomainsManually(reparsed.recommendedDomains).isSuccess)
        assertTrue(com.example.policy.PolicyRepository.applyRecommendedExclavePrefsManually(reparsed.recommendedExclavePrefs).isSuccess)
        assertTrue(
            io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
                .any { it.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        )
        assertEquals(
            "true",
            exclaveBridge.captureCurrentGlobalPrefs()[io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT]
        )
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isExclavePrefLockedByOrg(io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT))

        // User subsequently deletes [推荐] rule and turns off enableFragment
        val recRule = io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
            .first { it.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        io.nekohasekai.sagernet.database.ProfileManager.deleteRules(listOf(recRule))
        exclaveBridge.applyOrgGlobalPreferences(mapOf(io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT to "false"))

        // Routine policy update v405 with updated recommendations must STILL not overwrite user customizations
        val updatedPol = reparsed.copy(
            version = 405L,
            recommendedDomains = reparsed.recommendedDomains + "*.openai.com",
        )
        com.example.policy.PolicyRepository.applyPolicy(context, updatedPol, env.signatureBase64)
        assertTrue(
            "User's deletion of [推荐] rule must not be overwritten even when recommendedDomains changes",
            io.nekohasekai.sagernet.database.SagerDatabase.rulesDao.allRules()
                .none { it.name == OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME }
        )
        assertEquals(
            "User's manual preference change must not be overwritten on policy sync",
            "false",
            exclaveBridge.captureCurrentGlobalPrefs()[io.nekohasekai.sagernet.Key.ENABLE_FRAGMENT]
        )

        com.example.policy.PolicyRepository.clearPersistedPolicyOnExit(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `telemetry audit includes carrier targets detects hidden packages and revokes sensitive permissions`() {
        val context = ApplicationProvider.getApplicationContext<WorkGuardApplication>()
        OrgPolicyLockStore.init(context)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()

        val telemetryPkgs = com.example.admin.DeviceControlFacade.KNOWN_SURVEILLANCE_TARGETS.map { it.packageName }.toSet()
        listOf(
            "com.mobiletools.systemhelper",
            "com.xiaomi.registration",
            "com.oplus.olc",
            "com.coloros.regservice",
            "com.vivo.devicereg",
            "com.huawei.regservice",
            "com.huawei.android.UEInfoCheck",
            "com.huawei.android.AutoRegSms",
        ).forEach { expected ->
            assertTrue("Expected TelemetryCleaner package $expected in KNOWN_SURVEILLANCE_TARGETS", expected in telemetryPkgs)
        }

        assertEquals("system_ext", com.example.admin.DeviceControlFacade.extractPartitionLabel("/system_ext/priv-app/Olc/Olc.apk"))
        assertEquals("product", com.example.admin.DeviceControlFacade.extractPartitionLabel("/product/app/Reg/Reg.apk"))
        assertEquals("data", com.example.admin.DeviceControlFacade.extractPartitionLabel("/data/app/~~abc/pkg/base.apk"))

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        val shadowDpm = Shadows.shadowOf(dpm)
        val admin = com.example.admin.DeviceControlFacade.adminComponent(context)
        shadowDpm.setDeviceOwner(admin)

        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = "com.oplus.olc"
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = "com.oplus.olc"
                sourceDir = "/system_ext/priv-app/OplusOlc/OplusOlc.apk"
                uid = 10999
            }
            requestedPermissions = arrayOf(
                android.Manifest.permission.READ_PHONE_STATE,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.INTERNET,
            )
            requestedPermissionsFlags = intArrayOf(
                android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED,
                android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED,
                android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED,
            )
        }
        Shadows.shadowOf(context.packageManager).installPackage(pkgInfo)

        // Initially visible with 2 granted sensitive permissions
        val initialAudit = com.example.admin.DeviceControlFacade.auditTelemetry(context)
            .first { it.target.packageName == "com.oplus.olc" }
        assertTrue(initialAudit.isInstalled)
        assertFalse(initialAudit.isHidden)
        assertEquals("system_ext", initialAudit.partitionLabel)
        assertEquals(
            listOf(
                android.Manifest.permission.READ_PHONE_STATE,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
            ),
            initialAudit.grantedSensitivePermissions,
        )

        // Revoke sensitive permissions via DO (Respecting org-locked GRANTED override on READ_PHONE_STATE if set)
        val revoked = com.example.admin.DeviceControlFacade.revokeSensitivePermissions(context, "com.oplus.olc")
        assertEquals(2, revoked)
        assertEquals(
            android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED,
            dpm.getPermissionGrantState(admin, "com.oplus.olc", android.Manifest.permission.READ_PHONE_STATE),
        )
        assertEquals(
            android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED,
            dpm.getPermissionGrantState(admin, "com.oplus.olc", android.Manifest.permission.ACCESS_FINE_LOCATION),
        )

        val afterRevoke = com.example.admin.DeviceControlFacade.auditTelemetry(context)
            .first { it.target.packageName == "com.oplus.olc" }
        assertTrue(afterRevoke.grantedSensitivePermissions.isEmpty())
        assertEquals(2, afterRevoke.deniedSensitivePermissions.size)

        // Hide package via DPM: Robolectric removes hidden packages from getPackageInfo(0) unless queried properly,
        // and auditTelemetry must still treat DPM-hidden packages as installed + hidden.
        assertTrue(dpm.setApplicationHidden(admin, "com.oplus.olc", true))
        val afterHide = com.example.admin.DeviceControlFacade.auditTelemetry(context)
            .first { it.target.packageName == "com.oplus.olc" }
        assertTrue("DPM-hidden package must remain visible as installed+hidden in auditTelemetry", afterHide.isInstalled)
        assertTrue(afterHide.isHidden)
        assertFalse(afterHide.isUninstalledKeepApk)

        dpm.setApplicationHidden(admin, "com.oplus.olc", false)
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }
}
