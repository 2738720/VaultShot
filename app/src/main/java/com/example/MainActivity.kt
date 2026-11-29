package com.example

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.preferences.VaultSettingsState
import com.example.domain.worker.ReminderScheduler
import com.example.ui.navigation.VaultShotApp
import com.example.ui.theme.VaultShotTheme

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as VaultShotApplication).container
        val deepLinkScreenshotId = intent?.getLongExtra(ReminderScheduler.EXTRA_SCREENSHOT_ID, -1L)
            ?.takeIf { it > 0L }

        setContent {
            val settings by container.preferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = VaultSettingsState())

            VaultShotTheme(
                darkTheme = settings.darkModeEnabled,
                dynamicColor = settings.dynamicColorEnabled
            ) {
                VaultShotApp(
                    container = container,
                    initialScreenshotId = deepLinkScreenshotId
                )
            }
        }
    }
}
