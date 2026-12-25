package com.aras.client

import android.app.Application
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import androidx.work.WorkManager
import com.aras.client.AppConfig.ANG_PACKAGE
import com.aras.client.handler.AppLocaleManager
import com.aras.client.handler.MmkvManager
import com.aras.client.util.LogUtil
import com.aras.client.handler.SettingsManager
import com.aras.client.ui.compose.LegacyDynamicColors
import com.aras.client.ui.compose.ThemeManager

class AngApplication : Application() {
    companion object {
        lateinit var application: AngApplication
    }

    /**
     * Attaches the base context to the application.
     * @param base The base context.
     */
    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base?.let(ContextCompat::getContextForLanguage))
        application = this
    }

    private val workManagerConfiguration: Configuration = Configuration.Builder()
        .setDefaultProcessName("${ANG_PACKAGE}:bg")
        .build()

    /**
     * Initializes the application.
     */
    override fun onCreate() {
        super.onCreate()

        MmkvManager.initialize(this)

        AppLocaleManager.initialize(this)

        // Initialize WorkManager with the custom configuration
        WorkManager.initialize(this, workManagerConfiguration)

        // Ensure critical preference defaults are present in MMKV early
        SettingsManager.initApp(this)

        // The log level is read once and cached; without this a change to it during a
        // session would only take effect on the next launch.
        LogUtil.refreshLogLevel()

        // Initialize theme state from MMKV
        ThemeManager.refresh()

        // Dynamic colours below Android 12 are derived from the wallpaper
        LegacyDynamicColors.start(this)
    }
}
