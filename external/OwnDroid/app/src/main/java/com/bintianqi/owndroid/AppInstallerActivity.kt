package com.bintianqi.owndroid

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import com.bintianqi.owndroid.feature.applications.AppInstaller
import com.bintianqi.owndroid.feature.applications.AppInstallerViewModel
import com.bintianqi.owndroid.ui.theme.OwnDroidTheme
import com.bintianqi.owndroid.utils.viewModelFactory

class AppInstallerActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = OwnDroidInitializer.getContainer(this)
        val vm by viewModels<AppInstallerViewModel> {
            viewModelFactory {
                AppInstallerViewModel(application, container.settingsRepo)
            }
        }
        vm.initialize(intent)
        val themeState = container.themeState
        setContent {
            val theme by themeState.collectAsState()
            OwnDroidTheme(theme) {
                AppInstaller(vm)
            }
        }
    }
}
