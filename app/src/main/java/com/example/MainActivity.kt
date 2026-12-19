package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.DeviceControlFacade
import com.example.keepalive.KeepAliveGuardian
import com.example.ui.components.StatusBadge
import com.example.ui.screens.AdbGuideDialog
import com.example.ui.screens.AdminConsoleScreen
import com.example.ui.screens.AppInstallerScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.OwnDroidControlScreen
import com.example.ui.screens.PolicyScreen
import com.example.ui.screens.SafeExitScreen
import com.example.ui.screens.TelemetryScreen
import com.example.ui.screens.VpnFirewallScreen
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.MyApplicationTheme
import com.workguard.orgpolicy.AppLockSessionTracker
import com.workguard.orgpolicy.AppLockStatus
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                val appLockBridge = OrgBridgeRegistry.appLockBridge
                val isAppLocked by AppLockSessionTracker.isLocked.collectAsStateWithLifecycle()
                val lockStatus by (appLockBridge?.status?.collectAsStateWithLifecycle()
                    ?: remember { mutableStateOf(AppLockStatus()) })
                val hideContent = isAppLocked && lockStatus.isConfigured

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (hideContent) 0f else 1f)
                ) {
                    MainScreen()
                }
            }
        }
    }
}

private data class DrawerNavItem(
    val index: Int,
    val title: String,
    val icon: ImageVector,
    val testTag: String,
    val tint: Color = GuardianEmerald
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    var selectedScreen by remember { mutableIntStateOf(0) }
    var showAdbGuide by remember { mutableStateOf(false) }
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val isDeviceOwner = privilege.isPrivilegeActive

    fun syncRuntimeState() {
        DeviceControlFacade.refreshPrivilegeState(context)
        OrgPolicyLockStore.reloadFromDisk()
        KeepAliveGuardian.refreshStatus(context)
        OrgBridgeRegistry.appLockBridge?.refreshStatus()
    }

    LaunchedEffect(Unit) {
        syncRuntimeState()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncRuntimeState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = drawerState.isOpen || selectedScreen != 0) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            selectedScreen = 0
        }
    }

    val navItems = remember {
        listOf(
            DrawerNavItem(0, "安全合规总览", Icons.Default.Dashboard, "nav_dashboard"),
            DrawerNavItem(6, "OwnDroid 自主设备管控", Icons.Default.Security, "nav_owndroid", GuardianCyan),
            DrawerNavItem(2, "Exclave 零信任专网网关", Icons.Default.VpnLock, "nav_exclave"),
            DrawerNavItem(7, "InstallerX 特权安装器", Icons.Default.InstallMobile, "nav_installerx", GuardianCyan),
            DrawerNavItem(1, "后台服务休眠治理", Icons.Default.Block, "nav_telemetry"),
            DrawerNavItem(3, "企业安全策略同步", Icons.Default.Policy, "nav_policy"),
            DrawerNavItem(4, "设备解绑与清算 (Downer)", Icons.Default.DeleteSweep, "nav_downer"),
            DrawerNavItem(5, "IT 管理员控制台", Icons.Default.AdminPanelSettings, "nav_admin"),
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(304.dp)
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(20.dp)
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(GuardianEmerald.copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        tint = GuardianEmerald,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text("企业移动安全合规", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("WorkGuard EMM", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            StatusBadge(
                                text = if (isDeviceOwner) "Device Owner 已就绪" else "设备待配置托管",
                                isActive = isDeviceOwner
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(8.dp))

                    for (item in navItems) {
                        NavigationDrawerItem(
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.title, fontWeight = FontWeight.Medium) },
                            selected = selectedScreen == item.index,
                            onClick = {
                                selectedScreen = item.index
                                scope.launch { drawerState.close() }
                            },
                            colors = NavigationDrawerItemDefaults.colors(
                                selectedContainerColor = item.tint.copy(alpha = 0.18f),
                                selectedTextColor = item.tint,
                                selectedIconColor = item.tint
                            ),
                            modifier = Modifier
                                .padding(NavigationDrawerItemDefaults.ItemPadding)
                                .testTag(item.testTag)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(6.dp))

                    NavigationDrawerItem(
                        icon = { Icon(Icons.Default.OpenInNew, contentDescription = null, tint = GuardianEmerald) },
                        label = { Text("打开完整 Exclave 客户端", color = GuardianEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            context.startActivity(Intent(context, io.nekohasekai.sagernet.ui.MainActivity::class.java))
                        },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("nav_launch_exclave")
                    )

                    NavigationDrawerItem(
                        icon = { Icon(Icons.Default.OpenInNew, contentDescription = null, tint = GuardianCyan) },
                        label = { Text("打开完整 OwnDroid 面板", color = GuardianCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            context.startActivity(Intent(context, com.bintianqi.owndroid.MainActivity::class.java))
                        },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("nav_launch_owndroid")
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = when (selectedScreen) {
                                0 -> "企业安全合规中心"
                                1 -> "后台服务与能耗合规治理"
                                2 -> "Exclave 零信任专网网关"
                                3 -> "企业安全策略同步"
                                4 -> "设备解绑与应用清算"
                                5 -> "IT 安全管理员中心"
                                6 -> "OwnDroid 自主设备管控"
                                7 -> "InstallerX DO 特权安装器"
                                else -> "企业移动安全管理"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.testTag("btn_drawer_toggle")
                        ) {
                            Icon(imageVector = Icons.Default.Menu, contentDescription = "打开菜单")
                        }
                    },
                    actions = {
                        StatusBadge(
                            text = if (isDeviceOwner) "DO 运行中" else "未提权",
                            isActive = isDeviceOwner,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        IconButton(
                            onClick = { showAdbGuide = true },
                            modifier = Modifier.testTag("btn_top_help")
                        ) {
                            Icon(imageVector = Icons.Default.HelpOutline, contentDescription = "托管激活指引")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedScreen) {
                    0 -> DashboardScreen(
                        onNavigateTo = { screenIndex -> selectedScreen = screenIndex },
                        onShowAdbGuide = { showAdbGuide = true }
                    )
                    1 -> TelemetryScreen()
                    2 -> VpnFirewallScreen()
                    3 -> PolicyScreen(onNavigateToDowner = { selectedScreen = 4 })
                    4 -> SafeExitScreen(onExitCompleted = {
                        syncRuntimeState()
                        selectedScreen = 0
                    })
                    5 -> AdminConsoleScreen()
                    6 -> OwnDroidControlScreen()
                    7 -> AppInstallerScreen()
                }
            }
        }
    }

    if (showAdbGuide) {
        AdbGuideDialog(
            onDismiss = {
                syncRuntimeState()
                showAdbGuide = false
            },
            onActivationSuccess = {
                syncRuntimeState()
                showAdbGuide = false
            }
        )
    }
}
