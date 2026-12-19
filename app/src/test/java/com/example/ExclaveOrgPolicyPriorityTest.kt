package com.example

import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgGovernancePolicy
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExclaveOrgPolicyPriorityTest {

    @Before
    fun setUp() {
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `blocklistDomains locks trafficSniffing and rule routeMode and holds top priority 0`() {
        val policy = OrgGovernancePolicy(
            policyId = "pol-priority-1",
            orgName = "AcmeSec",
            version = 1L,
            blocklistDomains = listOf("domain:tracker.example.com"),
            allowlistDomains = listOf("geosite:cn"),
            enforceBlockNonWhitelist = true,
            packagePolicies = listOf(
                OrgPackagePolicy(packageName = "com.bad.app", trafficMode = OrgAppTrafficMode.ROUTE_BLOCK, lockManagement = true),
                OrgPackagePolicy(packageName = "com.work.app", trafficMode = OrgAppTrafficMode.ROUTE_PROXY, lockManagement = true),
                OrgPackagePolicy(packageName = "com.local.app", trafficMode = OrgAppTrafficMode.ROUTE_DIRECT, lockManagement = true),
            ),
        )
        OrgPolicyLockStore.applyOrgPolicy(
            policy = policy,
            selfPackageName = "com.example.workguard",
            summary = "test",
        )

        assertTrue(OrgPolicyLockStore.shouldEnforceTrafficSniffing())
        assertTrue(OrgPolicyLockStore.isExclavePrefLockedByOrg("trafficSniffing"))
        assertEquals("true", OrgPolicyLockStore.getLockedExclavePrefValue("trafficSniffing"))
        assertTrue(OrgPolicyLockStore.isExclavePrefLockedByOrg("routeMode"))
        assertEquals("0", OrgPolicyLockStore.getLockedExclavePrefValue("routeMode"))

        val blocklistPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME)
        val appBlockPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_APP_BLOCK_RULE_NAME)
        val disableFailPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_DISABLE_FAIL_BLOCK_RULE_NAME)
        val allowlistPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME)
        val appProxyPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_APP_PROXY_RULE_NAME)
        val appDirectPrio = OrgPolicyLockStore.orgTopRulePriority(OrgPolicyLockStore.ORG_APP_DIRECT_RULE_NAME)

        assertEquals(0, blocklistPrio)
        assertTrue(blocklistPrio < appBlockPrio)
        assertTrue(appBlockPrio < disableFailPrio)
        assertTrue(disableFailPrio < allowlistPrio)
        assertTrue(allowlistPrio < appProxyPrio)
        assertTrue(appProxyPrio < appDirectPrio)

        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isOrgBottomFallbackRule(OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME))
    }

    @Test
    fun `recommended GeoIP rules stay unlocked while reserved org rule names stay protected`() {
        val policy = OrgGovernancePolicy(
            policyId = "pol-rec-geo-1",
            orgName = "AcmeSec",
            version = 2L,
            blocklistDomains = listOf("domain:malicious.test"),
            allowlistDomains = listOf("domain:corp.internal"),
            enforceBlockNonWhitelist = false,
        )
        OrgPolicyLockStore.applyOrgPolicy(
            policy = policy,
            selfPackageName = "com.example.workguard",
            summary = "test-geo",
        )

        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_REC_GEOSITE_CN_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_REC_GEOIP_CN_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_REC_GEOIP_PRIVATE_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isReservedOrgRuleName(OrgPolicyLockStore.ORG_REC_GEOSITE_CN_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isReservedOrgRuleName(OrgPolicyLockStore.USER_NET_BLOCK_RULE_NAME))

        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName(OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName("${OrgPolicyLockStore.ORG_LOCKED_RULE_PREFIX}CustomRule"))
        assertTrue(OrgPolicyLockStore.isReservedOrgRuleName("${OrgPolicyLockStore.ORG_FALLBACK_RULE_PREFIX}Drop"))

        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME))
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg(OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME))
    }

    @Test
    fun `explicit three-tier rule names bind to tiers without depending on name prefixes`() {
        val policy = OrgGovernancePolicy(
            policyId = "pol-tier-3slot",
            orgName = "SecurityEnterprise",
            version = 10L,
            lockedTopRuleNames = listOf("CustomGateKeeper", "AuditDnsInterceptor"),
            lockedFallbackRuleNames = listOf("GlobalBottomSink"),
            recommendedRuleNames = listOf("DomesticAiTools", "BypassOfficeLan"),
            fallbackExclaveBackupJson = "{\"version\":1,\"rules\":[]}",
        )
        OrgPolicyLockStore.applyOrgPolicy(
            policy = policy,
            selfPackageName = "com.example.workguard",
            summary = "test-3slot",
        )

        // Tier 1: Top Enforced
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.TOP_ENFORCED, OrgPolicyLockStore.getRuleTier("CustomGateKeeper"))
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.TOP_ENFORCED, OrgPolicyLockStore.getRuleTier("AuditDnsInterceptor"))
        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule("CustomGateKeeper"))
        assertTrue(OrgPolicyLockStore.isOrgTopPriorityRule("AuditDnsInterceptor"))
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg("CustomGateKeeper"))

        // Tier 3: Bottom Fallback
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.BOTTOM_FALLBACK, OrgPolicyLockStore.getRuleTier("GlobalBottomSink"))
        assertTrue(OrgPolicyLockStore.isOrgBottomFallbackRule("GlobalBottomSink"))
        assertFalse(OrgPolicyLockStore.isOrgTopPriorityRule("GlobalBottomSink"))
        assertTrue(OrgPolicyLockStore.isExclaveRuleLockedByOrg("GlobalBottomSink"))

        // Tier 2: Recommended
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.RECOMMENDED, OrgPolicyLockStore.getRuleTier("DomesticAiTools"))
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.RECOMMENDED, OrgPolicyLockStore.getRuleTier("BypassOfficeLan"))
        assertTrue(OrgPolicyLockStore.isOrgRecommendedRule("DomesticAiTools"))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg("DomesticAiTools"))
        assertFalse(OrgPolicyLockStore.isOrgTopPriorityRule("DomesticAiTools"))
        assertFalse(OrgPolicyLockStore.isOrgBottomFallbackRule("DomesticAiTools"))

        // Unmanaged / User Custom
        assertEquals(com.workguard.orgpolicy.OrgRuleTier.USER_CUSTOM, OrgPolicyLockStore.getRuleTier("RandomUserRule"))
        assertFalse(OrgPolicyLockStore.isExclaveRuleLockedByOrg("RandomUserRule"))
    }

    @Test
    fun `SecurityPolicy maps fallback backup and three-tier lists cleanly to OrgGovernancePolicy`() {
        val original = com.example.policy.SecurityPolicy(
            version = 42L,
            issuedAt = 1700000000L,
            adminFingerprint = "FP-ABC123456789",
            telemetryBlacklist = listOf("com.miui.analytics"),
            allowedApps = listOf("com.google.android.apps.work"),
            allowedDomains = listOf("google.com"),
            exclaveBackupJson = "{\"slot\":1}",
            recommendedExclaveBackupJson = "{\"slot\":2}",
            fallbackExclaveBackupJson = "{\"slot\":3}",
            lockedTopRuleNames = listOf("TopRuleA"),
            lockedFallbackRuleNames = listOf("FallbackSinkZ"),
            recommendedRuleNames = listOf("RecRuleM"),
        )

        val gov = original.toOrgGovernancePolicy()
        assertEquals("{\"slot\":1}", gov.exclaveBackupJson)
        assertEquals("{\"slot\":2}", gov.recommendedExclaveBackupJson)
        assertEquals("{\"slot\":3}", gov.fallbackExclaveBackupJson)
        assertEquals(listOf("TopRuleA"), gov.lockedTopRuleNames)
        assertEquals(listOf("FallbackSinkZ"), gov.lockedFallbackRuleNames)
        assertEquals(listOf("RecRuleM"), gov.recommendedRuleNames)

        val jsonCodec = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val encodedGov = jsonCodec.encodeToString(OrgGovernancePolicy.serializer(), gov)
        val decodedGov = jsonCodec.decodeFromString(OrgGovernancePolicy.serializer(), encodedGov)
        assertEquals("{\"slot\":1}", decodedGov.exclaveBackupJson)
        assertEquals("{\"slot\":2}", decodedGov.recommendedExclaveBackupJson)
        assertEquals("{\"slot\":3}", decodedGov.fallbackExclaveBackupJson)
        assertEquals(listOf("TopRuleA"), decodedGov.lockedTopRuleNames)
        assertEquals(listOf("FallbackSinkZ"), decodedGov.lockedFallbackRuleNames)
        assertEquals(listOf("RecRuleM"), decodedGov.recommendedRuleNames)
    }

    @Test
    fun `Exclave normalizeExclaveDomainRule converts wildcards bare domains and sing-box prefixes to V2Ray syntax`() {
        assertEquals(
            "domain:umeng.com",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("*.umeng.com"),
        )
        assertEquals(
            "domain:hm.baidu.com",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("hm.baidu.com"),
        )
        assertEquals(
            "domain:talkingdata.com",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("domain_suffix:talkingdata.com"),
        )
        assertEquals(
            "regexp:^adlog\\..*\\.vivo\\.com\\.cn$",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("domain_regex:^adlog\\..*\\.vivo\\.com\\.cn$"),
        )
        assertEquals(
            "beacon",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("domain_keyword:beacon"),
        )
        assertEquals(
            "full:log.snssdk.com",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("full:log.snssdk.com"),
        )
        assertEquals(
            "geosite:cn",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("geosite:cn"),
        )
        assertEquals(
            "",
            io.nekohasekai.sagernet.ExclavePolicyBridgeImpl.normalizeExclaveDomainRule("domain:"),
        )
    }

    @Test
    fun `collectBlackholeDnsHostKeys derives domain and full keys while respecting precedence and shadowing`() {
        val entries = listOf(
            // Unconditional block at top -> should be included (except regexp/geosite)
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "org_blocklist",
                    domains = "domain:umeng.com\nfull:log.snssdk.com\n*.tracking.miui.com\nregexp:^ad\\..*\ngeosite:category-ads-all\ndomain:userhosts.example.com",
                    outbound = -2L,
                ),
                effectiveOutbound = -2L,
            ),
            // Conditional block (has port) -> must NOT become global DNS host
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "port_only_block",
                    domains = "domain:onlyport443.example.com",
                    port = "443",
                    outbound = -2L,
                ),
                effectiveOutbound = -2L,
            ),
            // Allowlist ahead of later domain block rules
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "org_allowlist",
                    domains = "domain:safe.example.com\nfull:exact.keep.com",
                    outbound = 0L,
                ),
                effectiveOutbound = 0L,
            ),
            // Later block rule: safe.example.com and sub.safe.example.com are shadowed, exact.keep.com shadowed,
            // domain:keep.com shadowed because prefix matches prevHost ending with .keep.com,
            // whereas unrelated.tracker.cn is not shadowed.
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "later_block",
                    domains = "domain:sub.safe.example.com\nfull:exact.keep.com\ndomain:keep.com\ndomain:unrelated.tracker.cn",
                    outbound = -2L,
                ),
                effectiveOutbound = -2L,
            ),
            // Non-domain UID rule -> stops further global DNS blackholing for subsequent rules
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "org_app_proxy",
                    packages = listOf("com.work.browser"),
                    outbound = 0L,
                ),
                effectiveOutbound = 0L,
            ),
            io.nekohasekai.sagernet.fmt.OrgOverlaidRoutingEntry(
                rule = io.nekohasekai.sagernet.database.RuleEntity(
                    name = "after_uid_rule_block",
                    domains = "domain:late.telemetry.example.com",
                    outbound = -2L,
                ),
                effectiveOutbound = -2L,
            ),
        )

        val hostKeys = io.nekohasekai.sagernet.fmt.collectBlackholeDnsHostKeys(
            entries = entries,
            existingHostKeys = setOf("domain:userhosts.example.com"),
        )
        assertEquals(
            listOf(
                "domain:umeng.com",
                "full:log.snssdk.com",
                "domain:tracking.miui.com",
                "domain:unrelated.tracker.cn",
            ),
            hostKeys,
        )
    }

    @Test
    fun `buildTagBlockOutbound uses silent freedom redirect at runtime and blackhole for test or export`() {
        val runtimeOutbound = io.nekohasekai.sagernet.fmt.buildTagBlockOutbound(
            forTest = false,
            forExport = false,
            silentBlackholeRedirect = "127.0.0.1:43210",
        )
        assertEquals(io.nekohasekai.sagernet.fmt.TAG_BLOCK, runtimeOutbound.tag)
        assertEquals("freedom", runtimeOutbound.protocol)
        val freedomSettings = runtimeOutbound.settings.value as io.nekohasekai.sagernet.fmt.v2ray.V2RayConfig.FreedomOutboundConfigurationObject
        assertEquals("127.0.0.1:43210", freedomSettings.redirect)
        assertEquals(2, freedomSettings.userLevel)

        val testOutbound = io.nekohasekai.sagernet.fmt.buildTagBlockOutbound(
            forTest = true,
            forExport = false,
            silentBlackholeRedirect = "127.0.0.1:43210",
        )
        assertEquals("blackhole", testOutbound.protocol)

        val exportOutbound = io.nekohasekai.sagernet.fmt.buildTagBlockOutbound(
            forTest = false,
            forExport = true,
            silentBlackholeRedirect = "127.0.0.1:43210",
        )
        assertEquals("blackhole", exportOutbound.protocol)
    }

    @Test
    fun `SilentBlackholeSink accepts TCP and drains UDP silently without premature RST or FIN`() {
        val sink = io.nekohasekai.sagernet.bg.proto.SilentBlackholeSink.start()
        assertTrue("Expected SilentBlackholeSink to start", sink != null)
        sink!!
        try {
            assertTrue(sink.port in 1..65535)
            assertEquals("127.0.0.1:${sink.port}", sink.redirectAddress)

            // TCP client connects, sends telemetry payload, and waits for response -> must time out cleanly (no EOF/RST)
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress("127.0.0.1", sink.port), 1_000)
                socket.soTimeout = 150
                socket.getOutputStream().write("POST /track HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                socket.getOutputStream().flush()
                var timedOut = false
                try {
                    val readResult = socket.getInputStream().read()
                    org.junit.Assert.fail("Expected SocketTimeoutException, but got read()=$readResult")
                } catch (_: java.net.SocketTimeoutException) {
                    timedOut = true
                }
                assertTrue("TCP sink must hold connection silently until caller timeout", timedOut)
            }

            // UDP client sends datagram to sink port -> no ICMP PortUnreachableException
            java.net.DatagramSocket().use { udpSocket ->
                udpSocket.connect(java.net.InetAddress.getByName("127.0.0.1"), sink.port)
                udpSocket.soTimeout = 120
                val payload = byteArrayOf(1, 2, 3, 4)
                udpSocket.send(java.net.DatagramPacket(payload, payload.size))
                val recvBuf = ByteArray(16)
                var udpTimedOut = false
                try {
                    udpSocket.receive(java.net.DatagramPacket(recvBuf, recvBuf.size))
                    org.junit.Assert.fail("Expected silent UDP timeout with zero reply")
                } catch (_: java.net.SocketTimeoutException) {
                    udpTimedOut = true
                }
                assertTrue("UDP sink must absorb packets silently without PortUnreachable", udpTimedOut)
            }
        } finally {
            sink.close()
        }
    }
}
