package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.workguard.orgpolicy.OrgConfigItem
import com.workguard.orgpolicy.OrgConfigValueType

enum class CatalogModuleFilter(val label: String) {
    ALL("全部配置"),
    OWNDROID_RESTRICTION("OwnDroid 限制"),
    OWNDROID_SYSTEM("OwnDroid 系统项"),
    EXCLAVE("Exclave 高级项"),
    LOCKED_ONLY("已锁定"),
    RECOMMENDED_ONLY("已推荐"),
}

private enum class CatalogEntryTier(val label: String) {
    UNCONTROLLED("未控·自管"),
    RECOMMENDED("💡 推荐(不锁死)"),
    LOCKED("🛡️ 强制锁死"),
}

@Composable
fun OrgConfigCatalogEditor(
    catalog: List<OrgConfigItem>,
    selectedRestrictions: Set<String>,
    onToggleRestriction: (String, Boolean) -> Unit,
    selectedSystemOptions: Map<String, Boolean>,
    onSetSystemOption: (String, Boolean?) -> Unit,
    selectedExclavePrefs: Map<String, String>,
    onSetExclavePref: (String, String?) -> Unit,
    recommendedRestrictions: Set<String> = emptySet(),
    onToggleRecommendedRestriction: (String, Boolean) -> Unit = { _, _ -> },
    recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
    onSetRecommendedSystemOption: (String, Boolean?) -> Unit = { _, _ -> },
    recommendedExclavePrefs: Map<String, String> = emptyMap(),
    onSetRecommendedExclavePref: (String, String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var moduleFilter by remember { mutableStateOf(CatalogModuleFilter.ALL) }
    val expandedCategories = remember { mutableStateMapOf<String, Boolean>() }

    fun isItemLocked(item: OrgConfigItem): Boolean = when (item.module) {
        "owndroid_restriction" -> item.key in selectedRestrictions
        "owndroid_system_option" -> item.key in selectedSystemOptions
        "exclave" -> item.key in selectedExclavePrefs
        else -> false
    }

    fun isItemRecommended(item: OrgConfigItem): Boolean = !isItemLocked(item) && when (item.module) {
        "owndroid_restriction" -> item.key in recommendedRestrictions
        "owndroid_system_option" -> item.key in recommendedSystemOptions
        "exclave" -> item.key in recommendedExclavePrefs
        else -> false
    }

    val filteredItems = remember(
        catalog,
        searchQuery,
        moduleFilter,
        selectedRestrictions,
        selectedSystemOptions,
        selectedExclavePrefs,
        recommendedRestrictions,
        recommendedSystemOptions,
        recommendedExclavePrefs,
    ) {
        val q = searchQuery.trim().lowercase()
        catalog.filter { item ->
            val moduleOk = when (moduleFilter) {
                CatalogModuleFilter.ALL -> true
                CatalogModuleFilter.OWNDROID_RESTRICTION -> item.module == "owndroid_restriction"
                CatalogModuleFilter.OWNDROID_SYSTEM -> item.module == "owndroid_system_option"
                CatalogModuleFilter.EXCLAVE -> item.module == "exclave"
                CatalogModuleFilter.LOCKED_ONLY -> isItemLocked(item)
                CatalogModuleFilter.RECOMMENDED_ONLY -> isItemRecommended(item)
            }
            val queryOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.key.lowercase().contains(q) ||
                item.categoryTitle.lowercase().contains(q) ||
                item.summary.lowercase().contains(q)
            moduleOk && queryOk
        }
    }

    val grouped = remember(filteredItems) {
        filteredItems.groupBy { "${it.module}::${it.categoryKey}::${it.categoryTitle}" }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val totalLocked = selectedRestrictions.size + selectedSystemOptions.size + selectedExclavePrefs.size
            val totalRec = recommendedRestrictions.size + recommendedSystemOptions.size + recommendedExclavePrefs.size
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "高级策略目录 (动态枚举 ${catalog.size} 项)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = "🛡️ 强制锁死 $totalLocked 项（自动生效·不可改） · 💡 组织推荐 $totalRec 项（不强改·可选用）",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusBadge(
                    text = "🛡️$totalLocked / 💡$totalRec",
                    isActive = totalLocked > 0 || totalRec > 0,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("搜索限制 / 系统项 / Exclave 配置键或标题...", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_catalog_search"),
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        listOf(
                            "disallow_usb_file_transfer",
                            "disallow_install_unknown_sources",
                            "disallow_bluetooth_sharing",
                            "disallow_add_user",
                        ).forEach { onToggleRestriction(it, true) }
                        onSetSystemOption("sys_camera_disabled", false)
                        onSetRecommendedExclavePref("enableFragment", "true")
                        onSetRecommendedSystemOption("sys_screencap_disabled", false)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_catalog_preset_office"),
                ) {
                    Text("模板：标准办公基线", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        listOf(
                            "disallow_usb_file_transfer",
                            "disallow_install_unknown_sources",
                            "disallow_bluetooth_sharing",
                            "disallow_add_user",
                        ).forEach {
                            onToggleRestriction(it, false)
                            onToggleRecommendedRestriction(it, false)
                        }
                        onSetRecommendedExclavePref("enableFragment", "true")
                        onSetRecommendedExclavePref("remoteDns", "https://1.1.1.1/dns-query")
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_catalog_preset_dev"),
                ) {
                    Text("模板：研发/外区学术推荐", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        val geoSplitPrefs = mapOf(
                            "domainStrategy" to "IPIfNonMatch",
                            "bypassLan" to "true",
                            "trafficSniffing" to "true",
                            "enableDnsRouting" to "true",
                            "outboundDomainStrategyForDirect" to "PreferIPv4",
                        )
                        geoSplitPrefs.forEach { (k, v) ->
                            if (k !in selectedExclavePrefs) {
                                onSetRecommendedExclavePref(k, v)
                            }
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_catalog_preset_geosplit"),
                ) {
                    Text("模板：GeoIP/DNS 智能分流推荐", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CatalogModuleFilter.entries.forEach { f ->
                    FilterChip(
                        selected = moduleFilter == f,
                        onClick = { moduleFilter = f },
                        label = { Text(f.label, fontSize = 11.sp) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (grouped.isEmpty()) {
                Text(
                    text = if (catalog.isEmpty()) "正在加载动态枚举配置目录..." else "没有匹配的动态配置项",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                grouped.forEach { (groupKey, items) ->
                    val first = items.first()
                    val lockedInGroup = items.count { isItemLocked(it) }
                    val recInGroup = items.count { isItemRecommended(it) }
                    val forceExpand = searchQuery.isNotBlank() ||
                        moduleFilter == CatalogModuleFilter.LOCKED_ONLY ||
                        moduleFilter == CatalogModuleFilter.RECOMMENDED_ONLY
                    val expanded = forceExpand || (expandedCategories[groupKey] == true)
                    val moduleTag = when (first.module) {
                        "owndroid_restriction" -> "OwnDroid 限制"
                        "owndroid_system_option" -> "OwnDroid 选项"
                        "exclave" -> "Exclave"
                        else -> first.module
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { expandedCategories[groupKey] = !expanded }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "[$moduleTag] ${first.categoryTitle}",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "共 ${items.size} 项 · 锁定 $lockedInGroup · 推荐 $recInGroup",
                                    fontSize = 11.sp,
                                    color = when {
                                        lockedInGroup > 0 -> GuardianEmerald
                                        recInGroup > 0 -> GuardianCyan
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Icon(
                                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (expanded) "收起分类" else "展开分类",
                            )
                        }

                        AnimatedVisibility(visible = expanded) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                                items.forEachIndexed { idx, item ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        )
                                    }
                                    CatalogItemRow(
                                        item = item,
                                        selectedRestrictions = selectedRestrictions,
                                        onToggleRestriction = onToggleRestriction,
                                        selectedSystemOptions = selectedSystemOptions,
                                        onSetSystemOption = onSetSystemOption,
                                        selectedExclavePrefs = selectedExclavePrefs,
                                        onSetExclavePref = onSetExclavePref,
                                        recommendedRestrictions = recommendedRestrictions,
                                        onToggleRecommendedRestriction = onToggleRecommendedRestriction,
                                        recommendedSystemOptions = recommendedSystemOptions,
                                        onSetRecommendedSystemOption = onSetRecommendedSystemOption,
                                        recommendedExclavePrefs = recommendedExclavePrefs,
                                        onSetRecommendedExclavePref = onSetRecommendedExclavePref,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogItemRow(
    item: OrgConfigItem,
    selectedRestrictions: Set<String>,
    onToggleRestriction: (String, Boolean) -> Unit,
    selectedSystemOptions: Map<String, Boolean>,
    onSetSystemOption: (String, Boolean?) -> Unit,
    selectedExclavePrefs: Map<String, String>,
    onSetExclavePref: (String, String?) -> Unit,
    recommendedRestrictions: Set<String>,
    onToggleRecommendedRestriction: (String, Boolean) -> Unit,
    recommendedSystemOptions: Map<String, Boolean>,
    onSetRecommendedSystemOption: (String, Boolean?) -> Unit,
    recommendedExclavePrefs: Map<String, String>,
    onSetRecommendedExclavePref: (String, String?) -> Unit,
) {
    val tier = when (item.module) {
        "owndroid_restriction" -> when {
            item.key in selectedRestrictions -> CatalogEntryTier.LOCKED
            item.key in recommendedRestrictions -> CatalogEntryTier.RECOMMENDED
            else -> CatalogEntryTier.UNCONTROLLED
        }
        "owndroid_system_option" -> when {
            item.key in selectedSystemOptions -> CatalogEntryTier.LOCKED
            item.key in recommendedSystemOptions -> CatalogEntryTier.RECOMMENDED
            else -> CatalogEntryTier.UNCONTROLLED
        }
        "exclave" -> when {
            item.key in selectedExclavePrefs -> CatalogEntryTier.LOCKED
            item.key in recommendedExclavePrefs -> CatalogEntryTier.RECOMMENDED
            else -> CatalogEntryTier.UNCONTROLLED
        }
        else -> CatalogEntryTier.UNCONTROLLED
    }

    fun defaultBoolValue(): Boolean = item.currentValue.toBooleanStrictOrNull() ?: true
    fun defaultStringValue(): String = item.currentValue.ifBlank {
        item.defaultValue.ifBlank {
            if (item.type == OrgConfigValueType.BOOLEAN) "true"
            else item.choiceValues.firstOrNull().orEmpty()
        }
    }

    fun selectTier(nextTier: CatalogEntryTier) {
        when (item.module) {
            "owndroid_restriction" -> when (nextTier) {
                CatalogEntryTier.UNCONTROLLED -> {
                    onToggleRestriction(item.key, false)
                    onToggleRecommendedRestriction(item.key, false)
                }
                CatalogEntryTier.RECOMMENDED -> {
                    onToggleRestriction(item.key, false)
                    onToggleRecommendedRestriction(item.key, true)
                }
                CatalogEntryTier.LOCKED -> {
                    onToggleRecommendedRestriction(item.key, false)
                    onToggleRestriction(item.key, true)
                }
            }
            "owndroid_system_option" -> {
                val carryBool = selectedSystemOptions[item.key]
                    ?: recommendedSystemOptions[item.key]
                    ?: defaultBoolValue()
                when (nextTier) {
                    CatalogEntryTier.UNCONTROLLED -> {
                        onSetSystemOption(item.key, null)
                        onSetRecommendedSystemOption(item.key, null)
                    }
                    CatalogEntryTier.RECOMMENDED -> {
                        onSetSystemOption(item.key, null)
                        onSetRecommendedSystemOption(item.key, carryBool)
                    }
                    CatalogEntryTier.LOCKED -> {
                        onSetRecommendedSystemOption(item.key, null)
                        onSetSystemOption(item.key, carryBool)
                    }
                }
            }
            "exclave" -> {
                val carryStr = selectedExclavePrefs[item.key]
                    ?: recommendedExclavePrefs[item.key]
                    ?: defaultStringValue()
                when (nextTier) {
                    CatalogEntryTier.UNCONTROLLED -> {
                        onSetExclavePref(item.key, null)
                        onSetRecommendedExclavePref(item.key, null)
                    }
                    CatalogEntryTier.RECOMMENDED -> {
                        onSetExclavePref(item.key, null)
                        onSetRecommendedExclavePref(item.key, carryStr)
                    }
                    CatalogEntryTier.LOCKED -> {
                        onSetRecommendedExclavePref(item.key, null)
                        onSetExclavePref(item.key, carryStr)
                    }
                }
            }
        }
    }

    fun updateBoolValue(newVal: Boolean) {
        if (item.module == "owndroid_system_option") {
            if (tier == CatalogEntryTier.LOCKED) onSetSystemOption(item.key, newVal)
            else onSetRecommendedSystemOption(item.key, newVal)
        } else {
            if (tier == CatalogEntryTier.LOCKED) onSetExclavePref(item.key, newVal.toString())
            else onSetRecommendedExclavePref(item.key, newVal.toString())
        }
    }

    fun updateStringValue(newVal: String) {
        if (tier == CatalogEntryTier.LOCKED) onSetExclavePref(item.key, newVal)
        else onSetRecommendedExclavePref(item.key, newVal)
    }

    val isControlled = tier != CatalogEntryTier.UNCONTROLLED
    val activeColor = when (tier) {
        CatalogEntryTier.LOCKED -> GuardianEmerald
        CatalogEntryTier.RECOMMENDED -> GuardianCyan
        CatalogEntryTier.UNCONTROLLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable {
                    val next = when (tier) {
                        CatalogEntryTier.UNCONTROLLED -> CatalogEntryTier.LOCKED
                        CatalogEntryTier.LOCKED -> CatalogEntryTier.RECOMMENDED
                        CatalogEntryTier.RECOMMENDED -> CatalogEntryTier.UNCONTROLLED
                    }
                    selectTier(next)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = isControlled,
                onCheckedChange = { checked ->
                    selectTier(if (checked) CatalogEntryTier.LOCKED else CatalogEntryTier.UNCONTROLLED)
                },
                colors = CheckboxDefaults.colors(checkedColor = activeColor),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    fontSize = 13.sp,
                    fontWeight = if (isControlled) FontWeight.SemiBold else FontWeight.Normal,
                )
                Text(
                    text = "${item.key} (当前: ${item.currentValue.ifBlank { "-" }})",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = GuardianCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.summary.isNotBlank() && item.summary != item.key) {
                    Text(
                        text = item.summary,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isControlled && item.type == OrgConfigValueType.BOOLEAN && item.module != "owndroid_restriction") {
                val boolVal = when (item.module) {
                    "owndroid_system_option" ->
                        (if (tier == CatalogEntryTier.LOCKED) selectedSystemOptions[item.key] else recommendedSystemOptions[item.key]) ?: false
                    "exclave" ->
                        (if (tier == CatalogEntryTier.LOCKED) selectedExclavePrefs[item.key] else recommendedExclavePrefs[item.key])
                            .equals("true", ignoreCase = true)
                    else -> false
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = boolVal,
                    onCheckedChange = { updateBoolValue(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = activeColor),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 40.dp, top = 2.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CatalogEntryTier.entries.forEach { t ->
                FilterChip(
                    selected = tier == t,
                    onClick = { selectTier(t) },
                    label = {
                        Text(
                            t.label,
                            fontSize = 10.sp,
                            color = if (tier == t && t == CatalogEntryTier.LOCKED) GuardianAmber else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        if (isControlled && item.module == "exclave") {
            val activeMap = if (tier == CatalogEntryTier.LOCKED) selectedExclavePrefs else recommendedExclavePrefs
            when (item.type) {
                OrgConfigValueType.CHOICE -> {
                    val currentChoice = activeMap[item.key] ?: item.defaultValue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 48.dp, top = 4.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.choiceValues.forEachIndexed { idx, value ->
                            val label = item.choiceLabels.getOrElse(idx) { value }
                            FilterChip(
                                selected = currentChoice == value,
                                onClick = { updateStringValue(value) },
                                label = { Text(label, fontSize = 11.sp) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                OrgConfigValueType.STRING -> {
                    val currentStr = activeMap[item.key] ?: ""
                    OutlinedTextField(
                        value = currentStr,
                        onValueChange = { updateStringValue(it) },
                        label = {
                            Text(
                                if (tier == CatalogEntryTier.LOCKED) "强制锁定值 (${item.key})" else "推荐初始值 (${item.key})",
                                fontSize = 11.sp,
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 48.dp, top = 4.dp),
                    )
                }
                OrgConfigValueType.BOOLEAN -> Unit
            }
        }
    }
}
