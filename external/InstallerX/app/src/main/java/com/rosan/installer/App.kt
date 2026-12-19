package com.rosan.installer

import android.app.Application
import android.os.Build
import com.kieronquinn.monetcompat.core.MonetCompat
import com.rosan.installer.core.crash.CrashHandler
import com.rosan.installer.core.env.AppConfig
import com.rosan.installer.di.init.appModules
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.lsposed.hiddenapibypass.HiddenApiBypass
import timber.log.Timber

object InstallerXInitializer {
    @Volatile
    var appPackageName: String = "com.rosan.installer"
        private set

    fun init(app: Application) {
        appPackageName = app.packageName
        CrashHandler.init()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            runCatching {
                MonetCompat.setup(app)
                MonetCompat.enablePaletteCompat()
                MonetCompat.getInstance().updateMonetColors()
            }
        }

        if (AppConfig.isLogEnabled && Timber.forest().isEmpty()) {
            Timber.plant(object : Timber.DebugTree() {
                override fun createStackElementTag(element: StackTraceElement) = super.createStackElementTag(element)
                    ?.substringBefore('$')
                    ?.take(23)
            })
        }

        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidLogger()
                androidContext(app)
                modules(appModules)
            }
        }
    }
}

open class App : Application() {
    override fun onCreate() {
        super.onCreate()
        InstallerXInitializer.init(this)
    }
}
