package ai.flare.android

import ai.flare.android.ui.FlareViewModel
import ai.flare.android.ui.screens.HomeScreen
import ai.flare.android.ui.screens.SettingsScreen
import ai.flare.android.ui.theme.FlareTheme
import ai.flare.android.voice.VoiceSessionService
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private val viewModel: FlareViewModel by viewModels()

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micOk = results[Manifest.permission.RECORD_AUDIO] == true
        viewModel.onMicPermissionChanged(micOk)
        if (micOk) {
            viewModel.startVoiceSession()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onScreenCaptureConsentResult(result.resultCode, result.data)
    }

    private val sessionEndedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VoiceSessionService.BROADCAST_SESSION_ENDED) {
                viewModel.endVoiceSession("stopped from foreground notification")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val micAlreadyGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onMicPermissionChanged(micAlreadyGranted)

        val filter = IntentFilter(VoiceSessionService.BROADCAST_SESSION_ENDED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(sessionEndedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(sessionEndedReceiver, filter)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            var showSettings by remember { mutableStateOf(false) }
            val darkTheme = uiState.darkThemeOverride ?: isSystemInDarkTheme()

            FlareTheme(darkTheme = darkTheme) {
                if (showSettings) {
                    SettingsScreen(
                        uiState = uiState,
                        onSaveProvider = { vendor, key, model, url ->
                            viewModel.saveProviderConfig(vendor, key, model, url)
                        },
                        onClearApiKey = { viewModel.clearCurrentApiKey() },
                        onSelectLanguage = { viewModel.setPreferredLanguage(it) },
                        onSelectTheme = { viewModel.setDarkThemeOverride(it) },
                        onToggleSpeakReplies = { viewModel.setSpeakReplies(it) },
                        onRequestScreenAwareness = {
                            screenCaptureLauncher.launch(viewModel.screenCapture.createConsentIntent())
                        },
                        onRevokeScreenAwareness = { viewModel.revokeScreenAwareness() },
                        onBack = { showSettings = false }
                    )
                } else {
                    HomeScreen(
                        uiState = uiState,
                        onStartVoice = { requestVoicePermissionsAndStart() },
                        onStopAction = { viewModel.stopCurrentAction() },
                        onEndSession = { viewModel.endVoiceSession() },
                        onSubmitTyped = { viewModel.submitCommand(it) },
                        onApprove = { viewModel.approvePendingAction() },
                        onDeny = { viewModel.denyPendingAction() },
                        onOpenSettings = { showSettings = true }
                    )
                }
            }
        }
    }

    private fun requestVoicePermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) {
            viewModel.onMicPermissionChanged(true)
            viewModel.startVoiceSession()
        } else {
            micPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(sessionEndedReceiver)
        } catch (_: Throwable) {
        }
    }
}
