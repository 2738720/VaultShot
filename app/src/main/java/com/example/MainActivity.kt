package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.preferences.VaultSettingsState
import com.example.ui.navigation.VaultShotApp
import com.example.ui.theme.VaultShotTheme
import com.example.widget.WidgetDeepLinkRequest
import com.example.widget.WidgetDeepLinks
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {

    private val pendingDeepLink = MutableStateFlow<WidgetDeepLinkRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        pendingDeepLink.value = WidgetDeepLinks.parseIntent(intent)

        val container = (application as VaultShotApplication).container

        setContent {
            val settings by container.preferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = VaultSettingsState())
            val deepLink by pendingDeepLink.collectAsStateWithLifecycle()

            VaultShotTheme(
                darkTheme = settings.darkModeEnabled,
                dynamicColor = settings.dynamicColorEnabled
            ) {
                VaultShotApp(
                    container = container,
                    deepLinkRequest = deepLink,
                    onConsumeDeepLink = { pendingDeepLink.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        WidgetDeepLinks.parseIntent(intent)?.let { request ->
            pendingDeepLink.value = request
        }
    }
}
