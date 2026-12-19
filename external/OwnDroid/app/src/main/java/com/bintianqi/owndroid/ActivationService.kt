package com.bintianqi.owndroid

import android.app.admin.IDevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.ServiceManager
import android.util.Log
import androidx.annotation.Keep
import com.workguard.orgpolicy.ManagedUserSummary
import kotlin.system.exitProcess

@Keep
class ActivationService : IActivationService.Stub() {
    override fun execute(command: String): Bundle? {
        if (!checkUid()) return null
        return try {
            val bundle = Bundle()
            val process = Runtime.getRuntime().exec(command)
            val exitCode = process.waitFor()
            bundle.putInt("code", exitCode)
            bundle.putString("output", process.inputStream.readBytes().decodeToString())
            bundle.putString("error", process.errorStream.readBytes().decodeToString())
            bundle
        } catch (e: Exception) {
            Log.e(TAG, null, e)
            null
        }
    }

    override fun activateDeviceOwner(): Bundle? {
        return activateDeviceOwnerForPackage("com.bintianqi.owndroid")
    }

    override fun activateDeviceOwnerForPackage(packageName: String): Bundle? {
        val defaultOpts = Bundle().apply {
            putBoolean(KEY_AUTO_HANDLE_LEGACY_ACCOUNTS, true)
        }
        return activateDeviceOwnerWithOptions(packageName, defaultOpts)
    }

    override fun activateDeviceOwnerWithOptions(packageName: String, options: Bundle?): Bundle? {
        if (!checkUid()) return null
        val component = "$packageName/com.bintianqi.owndroid.Receiver"
        val autoHandleLegacyAccounts = options?.getBoolean(KEY_AUTO_HANDLE_LEGACY_ACCOUNTS, true) ?: true

        // Android < 12 (API < 31, e.g. 7.1.2 / API 25): dpm set-device-owner fails if any account exists.
        // We enumerate existing accounts + authenticator packages from both AccountManager (passed via Bundle)
        // and `dumpsys account`, temporarily disable safe non-critical authenticator packages, activate DO,
        // and unconditionally re-enable them in finally.
        val disabledPackages = ArrayList<String>()
        val restoredPackages = ArrayList<String>()
        val remainingAccounts = ArrayList<String>()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && autoHandleLegacyAccounts) {
            val clientAuthMap = mutableMapOf<String, String>()
            val authBundle = options?.getBundle(KEY_AUTHENTICATOR_MAP)
            if (authBundle != null) {
                for (typeKey in authBundle.keySet()) {
                    val pkg = authBundle.getString(typeKey)?.trim().orEmpty()
                    if (typeKey.isNotBlank() && pkg.isNotBlank()) {
                        clientAuthMap[typeKey] = pkg
                    }
                }
            }
            val accountsDump = execute("dumpsys account")?.getString("output", "").orEmpty()
            val mergedMap = clientAuthMap + parseAuthenticatorMapFromDumpsys(accountsDump)
            val candidates = resolvePackagesToTempDisable(accountsDump, mergedMap, packageName)

            for (pkg in candidates) {
                if (tempDisablePackage(pkg)) {
                    disabledPackages += pkg
                }
            }
            if (disabledPackages.isNotEmpty()) {
                Log.d(TAG, "Temporarily disabled account authenticator packages for legacy AOSP: $disabledPackages")
                runCatching { Thread.sleep(800L) }
                val afterDump = execute("dumpsys account")?.getString("output", "").orEmpty()
                remainingAccounts += parseAccountsCompat(afterDump)
            }
        }

        val result = try {
            executeActivateDeviceOwnerInternal(component)
        } finally {
            for (pkg in disabledPackages) {
                if (enablePackageCompat(pkg)) {
                    restoredPackages += pkg
                } else {
                    Log.e(TAG, "Failed to re-enable package $pkg after DO attempt")
                }
            }
        }

        return (result ?: Bundle().apply { putInt("code", -1) }).apply {
            putStringArrayList("disabledPackages", disabledPackages)
            putStringArrayList("restoredPackages", restoredPackages)
            putStringArrayList("remainingAccounts", remainingAccounts)
        }
    }

    private fun tempDisablePackage(pkg: String): Boolean {
        val primary = execute("pm disable-user --user 0 $pkg")
        if (primary != null && primary.getInt("code", -1) == 0) return true
        val fallback = execute("pm disable $pkg")
        return fallback != null && fallback.getInt("code", -1) == 0
    }

    private fun enablePackageCompat(pkg: String): Boolean {
        val primary = execute("pm enable $pkg")
        if (primary != null && primary.getInt("code", -1) == 0) return true
        val fallback = execute("pm enable --user 0 $pkg")
        return fallback != null && fallback.getInt("code", -1) == 0
    }

    private fun executeActivateDeviceOwnerInternal(component: String): Bundle? {
        // Dhizuku/AOSP behavior: unconditional user_setup_complete bypass is only required on Android 12+ (API 31+).
        // On Android < 12 (e.g. Android 7.1.2 / API 25), execute dpm directly first to avoid mutating setup state
        // or calling missing forceUpdateUserSetupComplete() stubs; only attempt setup bypass if the ROM rejects for setup state.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return executeSetDeviceOwnerWithSetupBypass(component)
        }
        val directResult = executeDpmSetDeviceOwner(component)
        if (directResult != null && directResult.getInt("code", -1) != 0) {
            val combined = (directResult.getString("error", "") + "\n" + directResult.getString("output", ""))
            if (combined.contains("setup", ignoreCase = true) ||
                combined.contains("provisioned", ignoreCase = true)
            ) {
                Log.d(TAG, "Older AOSP rejected DO due to setup state, retrying with user_setup_complete bypass")
                return executeSetDeviceOwnerWithSetupBypass(component)
            }
        }
        return directResult
    }

    private fun executeDpmSetDeviceOwner(component: String): Bundle? {
        Log.d(TAG, "Setting device owner for $component (SDK=${Build.VERSION.SDK_INT})")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            // AOSP < 7.0 (API < 24) dpm does not support --user
            return execute("dpm set-device-owner $component")
        }
        var result = execute("dpm set-device-owner --user 0 $component")
        if (result != null && result.getInt("code", -1) != 0) {
            val errText = result.getString("error", "") + "\n" + result.getString("output", "")
            if (errText.contains("Unknown option", ignoreCase = true) ||
                errText.contains("illegal argument", ignoreCase = true) ||
                errText.contains("--user", ignoreCase = true)
            ) {
                Log.d(TAG, "--user 0 unsupported, falling back to plain dpm set-device-owner")
                result = execute("dpm set-device-owner $component")
            }
        }
        return result
    }

    private fun executeSetDeviceOwnerWithSetupBypass(component: String): Bundle? {
        var bypassed = false
        try {
            Log.d(TAG, "Trying to bypass user_setup_complete restriction")
            val getCmd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                "settings --user 0 get secure user_setup_complete"
            } else {
                "settings get secure user_setup_complete"
            }
            var getOutput = execute(getCmd)?.getString("output", "").orEmpty().trim()
            if (getOutput != "1" && getOutput != "0") {
                getOutput = execute("settings get secure user_setup_complete")?.getString("output", "").orEmpty().trim()
            }
            if (getOutput == "1") {
                val putCmd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    "settings --user 0 put secure user_setup_complete 0"
                } else {
                    "settings put secure user_setup_complete 0"
                }
                var putRes = execute(putCmd)
                if (putRes == null || putRes.getInt("code", -1) != 0) {
                    putRes = execute("settings put secure user_setup_complete 0")
                }
                val exitCode = putRes?.getInt("code", -1) ?: -1
                Log.d(TAG, "Setting user_setup_complete=0, exit code $exitCode")
                bypassed = exitCode == 0
            } else {
                Log.w(TAG, "Get user_setup_complete, expected 1, actual '$getOutput'")
            }

            if (bypassed) forceUpdateSetupComplete()
            return executeDpmSetDeviceOwner(component)
        } finally {
            if (bypassed) {
                Log.d(TAG, "Restoring user_setup_complete=1")
                runCatching {
                    val restoreCmd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        "settings --user 0 put secure user_setup_complete 1"
                    } else {
                        "settings put secure user_setup_complete 1"
                    }
                    val res = execute(restoreCmd)
                    if (res == null || res.getInt("code", -1) != 0) {
                        execute("settings put secure user_setup_complete 1")
                    }
                    forceUpdateSetupComplete()
                }.onFailure {
                    Log.e(TAG, "Failed to restore user_setup_complete", it)
                }
            }
        }
    }

    override fun inspectEnvironment(): Bundle? {
        if (!checkUid()) return null
        val bundle = Bundle()
        val usersRes = execute("pm list users")
        val accountsRes = execute("dumpsys account")
        val ownersRaw = inspectOwnersCompat()
        val miuiRes = execute("getprop ro.miui.ui.version.name")
        val setupRes = execute("settings get secure user_setup_complete")
        val provisionedRes = execute("settings get global device_provisioned")

        bundle.putInt("code", 0)
        bundle.putString("usersRaw", usersRes?.getString("output", "").orEmpty())
        bundle.putString("accountsRaw", accountsRes?.getString("output", "").orEmpty())
        bundle.putString("ownersRaw", ownersRaw)
        bundle.putString("miuiVersion", miuiRes?.getString("output", "").orEmpty().trim())
        bundle.putString("userSetupComplete", setupRes?.getString("output", "").orEmpty().trim())
        bundle.putString("deviceProvisioned", provisionedRes?.getString("output", "").orEmpty().trim())
        return bundle
    }

    private fun inspectOwnersCompat(): String {
        // `dpm list-owners` was introduced in Android 10 (API 29).
        // On Android < 10 (e.g. Android 7.1.2 / API 25), calling `dpm list-owners` errors with unknown command.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ownersRes = execute("dpm list-owners")
            val combined = (ownersRes?.getString("output", "").orEmpty() + "\n" + ownersRes?.getString("error", "").orEmpty()).trim()
            val code = ownersRes?.getInt("code", -1) ?: -1
            if (code == 0 &&
                !combined.contains("unknown command", ignoreCase = true) &&
                !combined.contains("usage:", ignoreCase = true)
            ) {
                return combined
            }
        }
        val dumpRes = execute("dumpsys device_policy")
        val dumpOut = dumpRes?.getString("output", "").orEmpty()
        return parseOwnersFromDevicePolicyDumpCompat(dumpOut)
    }

    override fun removeUser(userId: Int): Bundle? {
        if (!checkUid()) return null
        if (userId <= 0) {
            return Bundle().apply {
                putInt("code", -1)
                putString("output", "")
                putString("error", "拒绝操作：不允许移除主用户 (ID=$userId)")
            }
        }
        return execute("pm remove-user $userId")
    }

    private fun forceUpdateSetupComplete() {
        try {
            Log.d(TAG, "Trying to force update DPMS state")
            val binder = ServiceManager.getService(Context.DEVICE_POLICY_SERVICE)
            val dpm = IDevicePolicyManager.Stub.asInterface(binder)
            if (Build.VERSION.SDK_INT >= 31) {
                dpm.forceUpdateUserSetupComplete(0)
            } else {
                dpm.forceUpdateUserSetupComplete()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to force update DPMS state", t)
        }
    }

    /** Used by Shizuku */
    override fun destroy() {
        exitProcess(0)
    }

    private fun checkUid(): Boolean {
        val uid = Process.myUid()
        return uid == 0 || uid == 2000
    }

    companion object {
        const val TAG = "ActivationService"
        const val KEY_AUTO_HANDLE_LEGACY_ACCOUNTS = "autoHandleLegacyAccounts"
        const val KEY_AUTHENTICATOR_MAP = "authenticatorMap"

        private val USER_INFO_REGEX = Regex("""UserInfo\{(\d+):([^:}]*):([^}]*)\}(.*)""")
        private val ACCOUNT_REGEX = Regex("""Account\s*\{name=([^,]+),\s*type=([^}]+)\}""")
        private val AUTH_DUMP_REGEX = Regex(
            """AuthenticatorDescription\s*\{type=([^},]+).*?ComponentInfo\{([^/]+)/"""
        )

        private val PROTECTED_SYSTEM_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.shell",
            "com.android.providers.settings",
            "moe.shizuku.privileged.api",
            "com.bintianqi.owndroid",
        )

        fun normalizeOwnersRawCompat(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.contains("No owners", ignoreCase = true) ||
                trimmed.equals("none", ignoreCase = true) ||
                trimmed.contains("unknown command", ignoreCase = true) ||
                trimmed.contains("usage: dpm", ignoreCase = true)
            ) {
                return ""
            }
            return trimmed
        }

        fun parseOwnersFromDevicePolicyDumpCompat(dumpText: String): String {
            if (dumpText.isBlank()) return ""
            val owners = mutableListOf<String>()
            var currentSection: String? = null
            for (rawLine in dumpText.lineSequence()) {
                val line = rawLine.trim()
                when {
                    line.startsWith("Current Device Owner:", ignoreCase = true) -> {
                        currentSection = "DeviceOwner"
                    }
                    line.startsWith("Profile Owner (", ignoreCase = true) -> {
                        currentSection = line.removeSuffix(":")
                    }
                    currentSection != null && line.startsWith("admin=") -> {
                        val adminComp = line.removePrefix("admin=").trim()
                        owners += "$currentSection: $adminComp"
                        currentSection = null
                    }
                    currentSection != null && line.isEmpty() -> {
                        currentSection = null
                    }
                }
            }
            return owners.joinToString("\n")
        }

        fun parseSecondaryUsersCompat(usersRaw: String): List<ManagedUserSummary> {
            return usersRaw.lineSequence()
                .mapNotNull { line ->
                    val match = USER_INFO_REGEX.find(line) ?: return@mapNotNull null
                    val id = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                    if (id == 0) return@mapNotNull null
                    val name = match.groupValues[2].ifBlank { "User $id" }
                    val flags = match.groupValues[3]
                    val tail = match.groupValues[4]
                    val flagInt = flags.toIntOrNull(16) ?: 0
                    ManagedUserSummary(
                        userId = id,
                        serialNumber = -1L,
                        name = name,
                        isRunning = tail.contains("running", ignoreCase = true),
                        isManagedProfile = (flagInt and 0x20) != 0,
                    )
                }
                .toList()
        }

        fun parseAccountsCompat(accountsRaw: String): List<String> {
            return ACCOUNT_REGEX.findAll(accountsRaw)
                .map { match -> "${match.groupValues[1].trim()} (${match.groupValues[2].trim()})" }
                .distinct()
                .toList()
        }

        fun parseAccountTypesCompat(accountsRaw: String): Set<String> {
            return ACCOUNT_REGEX.findAll(accountsRaw)
                .map { it.groupValues[2].trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        }

        fun parseAuthenticatorMapFromDumpsys(accountsRaw: String): Map<String, String> {
            val out = linkedMapOf<String, String>()
            for (match in AUTH_DUMP_REGEX.findAll(accountsRaw)) {
                val type = match.groupValues[1].trim()
                val pkg = match.groupValues[2].trim()
                if (type.isNotEmpty() && pkg.isNotEmpty()) {
                    out[type] = pkg
                }
            }
            return out
        }

        fun isSafeToTempDisablePackage(pkg: String, targetPackageName: String): Boolean {
            val clean = pkg.trim()
            if (clean.isEmpty()) return false
            if (clean == targetPackageName) return false
            if (clean in PROTECTED_SYSTEM_PACKAGES) return false
            return true
        }

        fun resolvePackagesToTempDisable(
            accountsRaw: String,
            authenticatorMap: Map<String, String>,
            targetPackageName: String,
        ): List<String> {
            val activeTypes = parseAccountTypesCompat(accountsRaw)
            if (activeTypes.isEmpty()) return emptyList()
            return activeTypes
                .mapNotNull { type -> authenticatorMap[type] }
                .filter { pkg -> isSafeToTempDisablePackage(pkg, targetPackageName) }
                .distinct()
        }
    }
}
