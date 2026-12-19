package com.bintianqi.owndroid.feature.user_restriction

import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.bintianqi.owndroid.R
import com.bintianqi.owndroid.ui.FunctionItem
import com.bintianqi.owndroid.ui.MyLazyScaffold
import com.bintianqi.owndroid.ui.MyScaffold
import com.bintianqi.owndroid.ui.navigation.Destination
import com.bintianqi.owndroid.utils.BottomPadding
import com.bintianqi.owndroid.utils.HorizontalPadding

@OptIn(ExperimentalMaterial3Api::class)
@RequiresApi(24)
@Composable
fun UserRestrictionScreen(
    vm: UserRestrictionViewModel, onNavigateUp: () -> Unit, onNavigate: (Destination) -> Unit
) {
    val rawPrivilege by vm.privilegeState.collectAsStateWithLifecycle()
    val privilege = OwnDroidOrgHooks.effectivePrivilege(rawPrivilege)
    val status by vm.restrictionsState.collectAsStateWithLifecycle()
    val lockState by OwnDroidOrgHooks.lockState.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        vm.getRestrictions()
    }
    MyScaffold(
        R.string.user_restriction, onNavigateUp, 0.dp,
        {
            IconButton({ onNavigate(Destination.UserRestrictionEditor) }) {
                Icon(Icons.Default.Edit, null)
            }
        }
    ) {
        Spacer(Modifier.padding(vertical = 2.dp))
        Text(
            stringResource(R.string.switch_to_disable_feature),
            Modifier.padding(start = 16.dp)
        )
        if (privilege.profile && !privilege.work) {
            Text(
                stringResource(R.string.profile_owner_is_restricted),
                Modifier.padding(start = 16.dp)
            )
        }
        if (privilege.work) {
            Text(
                stringResource(R.string.some_features_invalid_in_work_profile),
                Modifier.padding(start = 16.dp)
            )
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HorizontalPadding, vertical = 8.dp)
                .testTag("owndroid_restriction_global_search"),
            placeholder = { Text("全局搜索限制项名称或 Key (如 camera / usb / no_sms)...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                    }
                }
            },
            singleLine = true,
        )
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            UserRestrictionCategory.entries.forEach {
                FunctionItem(it.title, icon = it.icon) {
                    onNavigate(Destination.UserRestrictionOptions(it.name))
                }
            }
        } else {
            val matched = UserRestrictionCategory.entries
                .flatMap { UserRestrictionsRepository.getData(it.name).second }
                .distinctBy { it.id }
                .filter { r ->
                    r.id.lowercase().contains(q) ||
                        context.getString(r.name).lowercase().contains(q)
                }
            if (matched.isEmpty()) {
                Text(
                    "未找到匹配 \"$searchQuery\" 的限制项",
                    Modifier.padding(HorizontalPadding, 12.dp),
                    color = colorScheme.onSurfaceVariant,
                )
            } else {
                matched.forEach { restriction ->
                    val lockedByOrg = OwnDroidOrgHooks.isRestrictionLocked(restriction.id, lockState)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = {}, onLongClick = {
                                vm.createShortcut(restriction.id)
                            })
                            .padding(15.dp, 6.dp),
                        Arrangement.SpaceBetween, Alignment.CenterVertically
                    ) {
                        Row(Modifier.weight(1F), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painterResource(restriction.icon), null,
                                Modifier.padding(start = 6.dp, end = 16.dp)
                            )
                            Column {
                                Text(stringResource(restriction.name), style = typography.titleMedium)
                                Text(
                                    if (lockedByOrg) "${restriction.id} · 组织策略已锁定" else restriction.id,
                                    style = typography.bodyMedium,
                                    color = if (lockedByOrg) colorScheme.error else colorScheme.onBackground.copy(alpha = 0.8F)
                                )
                            }
                        }
                        Switch(
                            status[restriction.id] == true,
                            { vm.setRestriction(restriction.id, it) },
                            Modifier.padding(start = 8.dp),
                            enabled = !lockedByOrg
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(BottomPadding))
    }
}

@RequiresApi(24)
@Composable
fun UserRestrictionOptionsScreen(
    args: Destination.UserRestrictionOptions, vm: UserRestrictionViewModel,
    onNavigateUp: () -> Unit
) {
    val status by vm.restrictionsState.collectAsStateWithLifecycle()
    val lockState by OwnDroidOrgHooks.lockState.collectAsStateWithLifecycle()
    val (title, items) = UserRestrictionsRepository.getData(args.id)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        vm.getRestrictions()
    }
    val q = searchQuery.trim().lowercase()
    val filteredItems = if (q.isEmpty()) {
        items
    } else {
        items.filter { r ->
            r.id.lowercase().contains(q) ||
                context.getString(r.name).lowercase().contains(q)
        }
    }
    MyLazyScaffold(title, onNavigateUp) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HorizontalPadding, vertical = 6.dp)
                    .testTag("owndroid_restriction_category_search"),
                placeholder = { Text("过滤本分类限制项...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                        }
                    }
                },
                singleLine = true,
            )
        }
        items(filteredItems) { restriction ->
            val lockedByOrg = OwnDroidOrgHooks.isRestrictionLocked(restriction.id, lockState)
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(onClick = {}, onLongClick = {
                        vm.createShortcut(restriction.id)
                    })
                    .padding(15.dp, 6.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                Row(Modifier.weight(1F), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(restriction.icon), null,
                        Modifier.padding(start = 6.dp, end = 16.dp)
                    )
                    Column {
                        Text(stringResource(restriction.name), style = typography.titleMedium)
                        Text(
                            if (lockedByOrg) "${restriction.id} · 组织策略已锁定" else restriction.id,
                            style = typography.bodyMedium,
                            color = if (lockedByOrg) colorScheme.error else colorScheme.onBackground.copy(alpha = 0.8F)
                        )
                    }
                }
                Switch(
                    status[restriction.id] == true,
                    {
                        vm.setRestriction(restriction.id, it)
                    },
                    Modifier.padding(start = 8.dp),
                    enabled = !lockedByOrg
                )
            }
        }
        item {
            Row(
                Modifier
                    .padding(HorizontalPadding, 10.dp)
                    .fillMaxWidth()
                    .background(colorScheme.primaryContainer, RoundedCornerShape(8.dp))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Info, null, Modifier.padding(end = 8.dp),
                    colorScheme.onPrimaryContainer
                )
                Text(
                    stringResource(R.string.user_restriction_tip),
                    color = colorScheme.onPrimaryContainer
                )
            }
            Spacer(Modifier.height(BottomPadding))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@RequiresApi(24)
@Composable
fun UserRestrictionEditorScreen(
    vm: UserRestrictionViewModel, onNavigateUp: () -> Unit
) {
    val map by vm.restrictionsState.collectAsStateWithLifecycle()
    val lockState by OwnDroidOrgHooks.lockState.collectAsStateWithLifecycle()
    val list = map.filter { it.value }.map { it.key }
    MyLazyScaffold(
        R.string.edit, onNavigateUp
    ) {
        items(list, { it }) {
            val lockedByOrg = OwnDroidOrgHooks.isRestrictionLocked(it, lockState)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(HorizontalPadding, 2.dp)
                    .animateItem(),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1F)) {
                    Text(it)
                    if (lockedByOrg) {
                        Text("组织策略已锁定", style = typography.labelSmall, color = colorScheme.error)
                    }
                }
                IconButton({
                    vm.setRestriction(it, false)
                }, enabled = !lockedByOrg) {
                    Icon(Icons.Outlined.Delete, null)
                }
            }
        }
        item {
            var input by rememberSaveable { mutableStateOf("") }
            fun add() {
                vm.setRestriction(input, true)
            }
            OutlinedTextField(
                input, { input = it }, Modifier
                    .fillMaxWidth()
                    .padding(HorizontalPadding, 8.dp),
                label = { Text("id") },
                trailingIcon = {
                    IconButton(::add, enabled = input.isNotBlank()) {
                        Icon(Icons.Default.Add, null)
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions { add() }
            )
            Spacer(Modifier.height(BottomPadding))
        }
    }
}
