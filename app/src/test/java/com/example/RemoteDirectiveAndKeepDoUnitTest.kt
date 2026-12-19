package com.example

import com.example.downer.DownerCleaner
import com.example.policy.DirectiveAction
import com.example.policy.EnrolledDeviceRecord
import com.example.policy.RemoteWipeDirective
import com.workguard.orgpolicy.OrgGovernancePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteDirectiveAndKeepDoUnitTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Before
    fun setUp() {
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
    }

    @Test
    fun `remote directive serialization supports keepDeviceOwner with backward-compatible default false`() {
        val directiveWithKeepDo = RemoteWipeDirective(
            targetDeviceId = "dev-seized-001",
            action = DirectiveAction.REMOTE_WIPE_CLEAN_EXIT,
            wipeSideloaded = true,
            keepDeviceOwner = true,
            directiveNonce = "nonce-123",
            issuedAt = 1700000000000L,
            adminFingerprint = "FP500",
            reason = "管理员远程停管并保留DO",
        )
        val encoded = json.encodeToString(directiveWithKeepDo)
        val decoded = json.decodeFromString<RemoteWipeDirective>(encoded)
        assertTrue(decoded.wipeSideloaded)
        assertTrue(decoded.keepDeviceOwner)
        assertEquals("dev-seized-001", decoded.targetDeviceId)

        val legacyJson = """
            {
              "schemaVersion": 2,
              "targetDeviceId": "dev-legacy",
              "action": "REMOTE_WIPE_CLEAN_EXIT",
              "wipeSideloaded": true,
              "directiveNonce": "nonce-old",
              "issuedAt": 1700000000000,
              "adminFingerprint": "FP500"
            }
        """.trimIndent()
        val legacyDecoded = json.decodeFromString<RemoteWipeDirective>(legacyJson)
        assertTrue(legacyDecoded.wipeSideloaded)
        assertFalse(legacyDecoded.keepDeviceOwner)

        val deviceRecord = EnrolledDeviceRecord(
            deviceId = "dev-seized-001",
            devicePublicKey = "pub",
            deviceFingerprint = "FP",
            deviceAlias = "FieldPhone",
            enrolledAt = 1700000000000L,
            markedForRemoteWipe = true,
            wipeSideloadedOnCommand = true,
            keepDeviceOwnerOnCommand = true,
        )
        assertTrue(deviceRecord.keepDeviceOwnerOnCommand)
        assertTrue(deviceRecord.wipeSideloadedOnCommand)
    }

    @Test
    fun `exit wipe enforcement remains active when org policy specifies exitWipeSideloaded`() {
        val govWipe = OrgGovernancePolicy(
            policyId = "pol-wipe-keep-do",
            orgName = "OpsSec",
            version = 501L,
            exitWipeSideloaded = true,
        )
        OrgPolicyLockStore.applyOrgPolicy(
            policy = govWipe,
            selfPackageName = "com.example.workguard",
            summary = "test-wipe-keep-do",
        )

        assertTrue(DownerCleaner.hasActiveOrgPolicy())
        assertTrue(DownerCleaner.shouldWipeSideloadedOnExit())

        val govPreserve = govWipe.copy(policyId = "pol-preserve-keep-do", version = 502L, exitWipeSideloaded = false)
        OrgPolicyLockStore.applyOrgPolicy(
            policy = govPreserve,
            selfPackageName = "com.example.workguard",
            summary = "test-preserve-keep-do",
        )

        assertTrue(DownerCleaner.hasActiveOrgPolicy())
        assertFalse(DownerCleaner.shouldWipeSideloadedOnExit())
    }
}
