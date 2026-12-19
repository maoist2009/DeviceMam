package com.bintianqi.owndroid

import android.Manifest
import android.content.BroadcastReceiver
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.bintianqi.owndroid.feature.applications.AppChooserViewModel
import com.bintianqi.owndroid.ui.ConfirmTextButton
import com.bintianqi.owndroid.ui.NavTransition
import com.bintianqi.owndroid.ui.navigation.Destination
import com.bintianqi.owndroid.ui.navigation.myEntryProvider
import com.bintianqi.owndroid.ui.navigation.rememberSharedViewModelStoreNavEntryDecorator
import com.bintianqi.owndroid.ui.theme.OwnDroidTheme
import com.bintianqi.owndroid.utils.DhizukuError
import com.bintianqi.owndroid.utils.popToast
import com.bintianqi.owndroid.utils.registerPackageRemovedReceiver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bintianqi.owndroid.utils.viewModelFactory
import com.workguard.orgpolicy.AppLockSessionTracker
import com.workguard.orgpolicy.OrgStagingSession
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    lateinit var appChooserVm: AppChooserViewModel
    lateinit var packageRemoveReceiver: BroadcastReceiver

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val context = this
        val container = OwnDroidInitializer.getContainer(this)
        val settingsRepo = container.settingsRepo
        if (
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            val launcher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        appChooserVm = viewModels<AppChooserViewModel>(
            factoryProducer = {
                viewModelFactory { AppChooserViewModel(application, container.privilegeHelper) }
            }
        ).value
        if (
            container.privilegeState.value.work &&
            !settingsRepo.data.privilege.managedProfileActivated
        ) {
            container.privilegeHelper.dpm.setProfileEnabled(
                container.privilegeHelper.dar
            )
            settingsRepo.update {
                it.privilege.managedProfileActivated = true
            }
            context.popToast(R.string.work_profile_activated)
        }
        lifecycleScope.launch {
            while (true) {
                val text = container.toastChannel.channel.receive()
                context.popToast(text)
            }
        }
        val startDest = intent?.getStringExtra("extra_start_destination")
        setContent {
            val dhizukuError by container.dhizukuErrorState.collectAsState()
            val appLockDialog by AppLockSessionTracker.isLocked.collectAsStateWithLifecycle()
            val theme by container.themeState.collectAsState()
            OwnDroidTheme(theme) {
                val stagingMode = OwnDroidOrgHooks.isStaging()
                val hasPrivilegeOrStaging = container.privilegeState.value.activated || stagingMode
                val mappedStartDest = when (startDest) {
                    "app_lock_settings" -> Destination.AppLockSettings
                    "users" -> Destination.Users
                    "work_profile" -> Destination.WorkProfile
                    "working_modes" -> Destination.WorkingModes(hasPrivilegeOrStaging)
                    "system" -> Destination.System
                    "system_options" -> Destination.SystemOptions
                    "lock_task_mode" -> Destination.LockTaskMode
                    "password" -> Destination.Password
                    "security_logging" -> Destination.SecurityLogging
                    "applications_features" -> Destination.ApplicationFeatures
                    else -> null
                }
                val initialDest = mappedStartDest ?: if (hasPrivilegeOrStaging) {
                    Destination.Home
                } else {
                    Destination.WorkingModes(false)
                }
                val backstack = rememberNavBackStack(initialDest)
                val blurMod = if (appLockDialog) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(10.dp)
                    else Modifier.alpha(0F)
                } else Modifier
                val getEntry = remember {
                    myEntryProvider(backstack, appChooserVm, container) {
                        if (startDest != null || stagingMode) {
                            if (stagingMode) OrgStagingSession.cancelStaging()
                            finish()
                        }
                    }
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    OwnDroidStagingBanner(
                        onFinish = {
                            OrgStagingSession.finishOwnDroidStaging()
                            finish()
                        },
                        onCancel = {
                            OrgStagingSession.cancelStaging()
                            finish()
                        },
                    )
                    val navContentMod = if (stagingMode) {
                        blurMod.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars)
                    } else {
                        blurMod.weight(1f).fillMaxWidth()
                    }
                    Box(modifier = navContentMod) {
                        NavDisplay(
                            backstack, Modifier.fillMaxSize(),
                            onBack = {
                                if (backstack.size > 1) {
                                    backstack.removeLastOrNull()
                                } else if (startDest != null || stagingMode) {
                                    if (stagingMode) OrgStagingSession.cancelStaging()
                                    finish()
                                }
                            },
                            entryDecorators = listOf(
                                rememberSaveableStateHolderNavEntryDecorator(),
                                rememberSharedViewModelStoreNavEntryDecorator()
                            ),
                            transitionSpec = {
                                NavTransition.transition
                            },
                            popTransitionSpec = {
                                NavTransition.popTransition
                            },
                            predictivePopTransitionSpec = {
                                NavTransition.popTransition
                            }
                        ) {
                            getEntry(it as Destination) as NavEntry<NavKey>
                        }
                    }
                }
                if (dhizukuError != null) DhizukuErrorDialog(
                    dhizukuError!!, {
                        container.dhizukuErrorState.value = null
                    }, {
                        container.dhizukuErrorState.value = null
                        settingsRepo.update { it.privilege.dhizuku = false }
                        backstack += Destination.WorkingModes(false)
                        repeat(backstack.size - 1) {
                            backstack.removeFirstOrNull()
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        packageRemoveReceiver = registerPackageRemovedReceiver(this) {
            appChooserVm.onPackageRemoved(it)
        }
    }

    override fun onPause() {
        super.onPause()
        if (::packageRemoveReceiver.isInitialized) {
            runCatching { unregisterReceiver(packageRemoveReceiver) }
        }
    }
}

@Composable
private fun DhizukuErrorDialog(error: DhizukuError, onClose: () -> Unit, onDisable: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {
            Button(onDisable) {
                Text(stringResource(R.string.disable))
            }
        },
        dismissButton = {
            ConfirmTextButton(onClick = onClose)
        },
        title = { Text(stringResource(R.string.error)) },
        text = {
            val text = stringResource(
                when (error) {
                    DhizukuError.Init -> R.string.failed_to_init_dhizuku
                    DhizukuError.Permission -> R.string.dhizuku_permission_not_granted
                    else -> R.string.failed_to_init_dhizuku
                }
            )
            Text(text)
        },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    )
}
