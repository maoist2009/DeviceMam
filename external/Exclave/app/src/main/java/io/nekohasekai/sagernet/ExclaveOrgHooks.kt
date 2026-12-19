package io.nekohasekai.sagernet

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.workguard.orgpolicy.OrgPolicyLockStore
import com.workguard.orgpolicy.OrgStagingSession
import com.workguard.orgpolicy.StagingTarget
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.ui.MainActivity

/**
 * Single-point hook adapter for Exclave upstream merge maintainability.
 * Centralizes all OrgPolicyLockStore guards and OrgStagingSession ("配置者演示/Diff 录制")
 * behaviors so upstream UI/DB files only carry minimal single-line calls.
 */
object ExclaveOrgHooks {
    fun isStaging(): Boolean = OrgStagingSession.isExclaveStaging()

    fun isGroupLocked(group: ProxyGroup?): Boolean {
        if (isStaging() || group == null) return false
        return OrgPolicyLockStore.isExclaveGroupLockedByOrg(group.name, group.subscription?.link)
    }

    fun isGroupLocked(name: String?, subscriptionLink: String?): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.isExclaveGroupLockedByOrg(name, subscriptionLink)
    }

    fun isRuleLocked(ruleName: String?): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.isExclaveRuleLockedByOrg(ruleName)
    }

    fun isReservedRuleName(ruleName: String?): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.isReservedOrgRuleName(ruleName)
    }

    fun isTopPriorityRule(ruleName: String?): Boolean {
        return OrgPolicyLockStore.isOrgTopPriorityRule(ruleName)
    }

    fun isBottomFallbackRule(ruleName: String?): Boolean {
        return OrgPolicyLockStore.isOrgBottomFallbackRule(ruleName)
    }

    fun isRecommendedRule(ruleName: String?): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.isOrgRecommendedRule(ruleName)
    }

    fun getRuleTierBadge(ruleName: String?): String {
        if (isStaging()) return ""
        return when {
            isTopPriorityRule(ruleName) -> " [组织锁定·置顶]"
            isBottomFallbackRule(ruleName) -> " [组织锁定·兜底]"
            isRecommendedRule(ruleName) -> " [组织推荐]"
            else -> ""
        }
    }

    fun hasLockedRules(): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.reloadFromDisk().lockedExclaveRuleNames.isNotEmpty()
    }

    fun hasActiveOrgPolicy(): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.reloadFromDisk().activePolicyId.isNotBlank()
    }

    fun shouldEnforceTrafficSniffing(): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.shouldEnforceTrafficSniffing()
    }

    fun sanitizePersonalGroupName(name: String?): String? {
        if (isStaging() || name == null) return name
        var clean = name.trimStart()
        while (clean.startsWith(OrgPolicyLockStore.ORG_LOCKED_GROUP_PREFIX)) {
            clean = clean.removePrefix(OrgPolicyLockStore.ORG_LOCKED_GROUP_PREFIX).trimStart()
        }
        val candidate = clean.ifBlank { "个人分组" }
        return if (OrgPolicyLockStore.isExclaveGroupLockedByOrg(candidate, null)) {
            "$candidate (个人)"
        } else {
            candidate
        }
    }

    fun shouldLockProxyToOrgGroup(): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.shouldLockSelectedProxyToOrgGroup()
    }

    fun isPrefLocked(key: String?): Boolean {
        if (isStaging() || key.isNullOrBlank()) return false
        return OrgPolicyLockStore.isExclavePrefLockedByOrg(key)
    }

    fun getLockedPrefValue(key: String?): String? {
        if (isStaging() || key.isNullOrBlank()) return null
        return OrgPolicyLockStore.getLockedExclavePrefValue(key)
    }

    fun isVpnAppLocked(packageName: String): Boolean {
        if (isStaging()) return false
        return OrgPolicyLockStore.isVpnAppLockedByOrg(packageName)
    }

    fun getLockedVpnBypassMode(): Boolean? {
        if (isStaging()) return null
        return OrgPolicyLockStore.getLockedVpnBypassMode()
    }

    fun getLockedVpnAppPackages(): Set<String> {
        if (isStaging()) return emptySet()
        return OrgPolicyLockStore.getLockedVpnAppPackages()
    }

    fun mergeVpnIndividualPackages(
        existingIndividual: String,
        effectiveBypass: Boolean,
        previousBypass: Boolean? = null,
    ): List<String> {
        if (isStaging()) {
            return existingIndividual.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }
        return OrgPolicyLockStore.mergeVpnIndividualPackages(
            existingIndividual = existingIndividual,
            effectiveBypass = effectiveBypass,
            previousBypass = previousBypass,
        )
    }

    fun recordPreferenceIfStaging(key: String?) {
        if (!isStaging() || key.isNullOrBlank()) return
        if (key == Key.PROFILE_ID || key == Key.PROFILE_CURRENT || key == Key.PROFILE_STARTED ||
            key == Key.PROFILE_GROUP || key == Key.INDIVIDUAL || key == Key.PROXY_APPS || key == Key.BYPASS_MODE
        ) {
            return
        }
        val pair = runCatching { PublicDatabase.kvPairDao.get(key) }.getOrNull() ?: return
        val valueStr = when (pair.valueType) {
            KeyValuePair.TYPE_BOOLEAN -> (pair.boolean ?: false).toString()
            KeyValuePair.TYPE_STRING -> pair.string ?: return
            KeyValuePair.TYPE_LONG, KeyValuePair.TYPE_INT -> (pair.long ?: 0L).toString()
            KeyValuePair.TYPE_FLOAT -> (pair.float ?: 0f).toString()
            else -> pair.toString()
        }
        OrgStagingSession.recordExclavePref(key, valueStr)
    }

    fun attachStagingBannerIfNeeded(
        activity: MainActivity,
        onFinish: () -> Unit,
        onCancel: () -> Unit,
    ) {
        if (OrgStagingSession.target.value != StagingTarget.EXCLAVE) return
        val drawer = activity.binding.drawerLayout
        val coordinator = activity.binding.coordinator
        if (drawer.indexOfChild(coordinator) < 0) return

        val dp = activity.resources.displayMetrics.density
        fun Int.dpPx(): Int = (this * dp).toInt()

        val banner = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(
                MaterialColors.getColor(
                    activity,
                    com.google.android.material.R.attr.colorTertiaryContainer,
                    0xFFE0F2FE.toInt(),
                )
            )
            setPadding(12.dpPx(), 8.dpPx(), 12.dpPx(), 8.dpPx())
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val top = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
                v.updatePadding(top = top + 8.dpPx())
                WindowInsetsCompat.CONSUMED
            }
        }

        val tier = OrgStagingSession.stagingTier.value
        val textColor = MaterialColors.getColor(
            activity,
            com.google.android.material.R.attr.colorOnTertiaryContainer,
            0xFF0F172A.toInt(),
        )
        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 8.dpPx()
            }
        }
        textCol.addView(TextView(activity).apply {
            text = "Exclave 演示录制（${tier.label}）· Diff 不改本机"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textColor)
        })
        textCol.addView(TextView(activity).apply {
            text = if (tier == com.workguard.orgpolicy.StagingTier.ENFORCED) {
                "变更写入「强制基线」草稿（下发后只读锁定）；隧道启动已拦截"
            } else {
                "变更写入「组织推荐」草稿（终端可自愿选用或修改）；隧道启动已拦截"
            }
            textSize = 12f
            setTextColor(textColor)
        })
        banner.addView(textCol)

        banner.addView(MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "取消"
            minHeight = 48.dpPx()
            setOnClickListener { onCancel() }
        })
        banner.addView(MaterialButton(activity).apply {
            text = "完成"
            minHeight = 48.dpPx()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 6.dpPx()
            }
            setOnClickListener { onFinish() }
        })

        drawer.removeView(coordinator)
        val wrapper = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        wrapper.addView(
            banner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        wrapper.addView(
            coordinator,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        drawer.addView(wrapper, 0)
    }
}
