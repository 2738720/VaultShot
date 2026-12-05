package com.vaultshot.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.domain.intents.IncomingIntentParser
import com.vaultshot.app.domain.intents.IncomingSystemIntent
import com.vaultshot.app.ui.navigation.VaultShotApp
import com.vaultshot.app.ui.theme.VaultShotTheme
import com.vaultshot.app.ui.viewmodel.VaultViewModel
import com.vaultshot.app.widget.WidgetDeepLinkRequest
import com.vaultshot.app.widget.WidgetDeepLinks
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {

    private val pendingDeepLink = MutableStateFlow<WidgetDeepLinkRequest?>(null)
    private val pendingSystemIntent = MutableStateFlow<IncomingSystemIntent?>(null)
    private val vaultViewModel: VaultViewModel by viewModels {
        val container = (application as VaultShotApplication).container
        VaultViewModel.Factory(
            repository = container.repository,
            shareLinkManager = container.shareLinkManager
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val launchTimeMs = System.currentTimeMillis()
        val viewModel = vaultViewModel
        splashScreen.setKeepOnScreenCondition {
            !viewModel.hasLoadedInitialMedia.value &&
                (System.currentTimeMillis() - launchTimeMs < 1500L)
        }

        pendingDeepLink.value = WidgetDeepLinks.parseIntent(intent)
        pendingSystemIntent.value = IncomingIntentParser.parse(intent)

        val container = (application as VaultShotApplication).container

        setContent {
            val settings by container.preferences.settingsFlow
                .collectAsStateWithLifecycle(initialValue = VaultSettingsState())
            val deepLink by pendingDeepLink.collectAsStateWithLifecycle()
            val systemIntent by pendingSystemIntent.collectAsStateWithLifecycle()

            VaultShotTheme(
                darkTheme = settings.darkModeEnabled,
                dynamicColor = settings.dynamicColorEnabled
            ) {
                VaultShotApp(
                    container = container,
                    deepLinkRequest = deepLink,
                    onConsumeDeepLink = { pendingDeepLink.value = null },
                    incomingSystemIntent = systemIntent,
                    onConsumeSystemIntent = { pendingSystemIntent.value = null },
                    onReturnPickedMedia = { uris -> returnPickedMediaResult(uris) },
                    onCancelPicker = { cancelPickerResult() },
                    vaultViewModel = viewModel
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as VaultShotApplication).container.repository.triggerInstantMediaSync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        WidgetDeepLinks.parseIntent(intent)?.let { request ->
            pendingDeepLink.value = request
        }
        IncomingIntentParser.parse(intent)?.let { sysIntent ->
            pendingSystemIntent.value = sysIntent
        }
    }

    private fun returnPickedMediaResult(uris: List<Uri>) {
        if (uris.isEmpty()) {
            cancelPickerResult()
            return
        }
        val resultIntent = Intent().apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.size == 1) {
                data = uris.first()
                clipData = ClipData.newRawUri("VaultShot", uris.first())
            } else {
                val clip = ClipData.newRawUri("VaultShot", uris.first())
                uris.drop(1).forEach { uri ->
                    clip.addItem(ClipData.Item(uri))
                }
                clipData = clip
            }
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }

    private fun cancelPickerResult() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }
}
