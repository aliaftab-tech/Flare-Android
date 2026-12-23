package ai.flare.android.ui

import ai.flare.android.capabilities.AndroidCapabilityExecutor
import ai.flare.android.capabilities.ScreenCaptureSession
import ai.flare.android.intelligence.ActionOutcome
import ai.flare.android.intelligence.ConversationContext
import ai.flare.android.intelligence.FlareAgent
import ai.flare.android.intelligence.PreferredLanguage
import ai.flare.android.providers.GeminiProvider
import ai.flare.android.providers.LlmProvider
import ai.flare.android.providers.OpenAiCompatibleProvider
import ai.flare.android.providers.ProviderSettings
import ai.flare.android.providers.ProviderVendor
import ai.flare.android.providers.SecureKeyStore
import ai.flare.android.safety.ApprovalRequest
import ai.flare.android.voice.AndroidSpeechEngine
import ai.flare.android.voice.VoiceSessionService
import ai.flare.android.voice.VoiceSessionState
import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedItem(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val outcomes: List<ActionOutcome> = emptyList(),
    val latencyMs: Long = 0L
)

data class FlareUiState(
    val sessionState: VoiceSessionState = VoiceSessionState.IDLE,
    val partialTranscript: String = "",
    val feed: List<FeedItem> = emptyList(),
    val pendingApproval: ApprovalRequest? = null,
    val selectedVendor: ProviderVendor = ProviderVendor.GEMINI,
    val hasApiKey: Boolean = false,
    val modelName: String = ProviderVendor.GEMINI.defaultModel,
    val customBaseUrl: String = "",
    val preferredLanguage: String = "roman_urdu",
    val darkThemeOverride: Boolean? = null,
    val speakReplies: Boolean = false,
    val screenAwarenessEnabled: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val statusNotice: String = ""
)

class FlareViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val keyStore = SecureKeyStore(appContext)
    private val capabilityExecutor = AndroidCapabilityExecutor(appContext)
    val screenCapture = ScreenCaptureSession(appContext)

    private var activeTurnJob: Job? = null
    private var nextFeedId = 1L

    private val _uiState = MutableStateFlow(loadInitialUiState())
    val uiState: StateFlow<FlareUiState> = _uiState.asStateFlow()

    private val speechEngine = AndroidSpeechEngine(
        context = appContext,
        onPartialText = { partial ->
            _uiState.update { it.copy(partialTranscript = partial) }
        },
        onFinalResult = { primary, alternatives ->
            _uiState.update { it.copy(partialTranscript = "") }
            submitCommand(primary, alternatives)
        },
        onError = { err ->
            _uiState.update {
                if (it.sessionState == VoiceSessionState.SESSION_ENDED) it
                else it.copy(sessionState = VoiceSessionState.IDLE, partialTranscript = "", statusNotice = err)
            }
        }
    )

    private val agent = FlareAgent(
        providerFactory = { buildProvider() },
        capabilities = capabilityExecutor,
        context = ConversationContext(),
        onSessionEnd = { teardownVoiceResources() }
    )

    init {
        speechEngine.initTts()
    }

    private fun loadInitialUiState(): FlareUiState {
        val vendor = keyStore.getSelectedVendor()
        val model = keyStore.getModelOverride(vendor).ifBlank { vendor.defaultModel }
        return FlareUiState(
            selectedVendor = vendor,
            hasApiKey = !vendor.requiresKey || keyStore.hasApiKey(vendor),
            modelName = model,
            customBaseUrl = keyStore.getCustomBaseUrl()
        )
    }

    private fun buildProvider(): LlmProvider {
        val vendor = keyStore.getSelectedVendor()
        val model = keyStore.getModelOverride(vendor).ifBlank { vendor.defaultModel }
        val settings = ProviderSettings(
            vendor = vendor,
            model = model,
            customBaseUrl = if (vendor == ProviderVendor.OPENAI_COMPATIBLE) keyStore.getCustomBaseUrl() else ""
        )
        val key = keyStore.getApiKey(vendor)
        return when (vendor) {
            ProviderVendor.GEMINI -> GeminiProvider(
                apiKey = key,
                model = settings.model,
                baseUrl = settings.effectiveBaseUrl()
            )
            else -> OpenAiCompatibleProvider(
                vendor = vendor,
                apiKey = key,
                model = settings.model,
                baseUrl = settings.effectiveBaseUrl()
            )
        }
    }

    fun onMicPermissionChanged(granted: Boolean) {
        _uiState.update { it.copy(micPermissionGranted = granted) }
    }

    fun onScreenCaptureConsentResult(resultCode: Int, data: Intent?) {
        val ok = data != null && screenCapture.attachGrant(resultCode, data)
        _uiState.update {
            it.copy(
                screenAwarenessEnabled = ok,
                statusNotice = if (ok) "Screen awareness enabled (revocable anytime)." else "Screen awareness cancelled."
            )
        }
    }

    fun revokeScreenAwareness() {
        screenCapture.release()
        _uiState.update {
            it.copy(screenAwarenessEnabled = false, statusNotice = "Screen awareness stopped.")
        }
    }

    fun startVoiceSession() {
        if (!_uiState.value.micPermissionGranted) {
            _uiState.update { it.copy(statusNotice = "Microphone permission required to start a voice session.") }
            return
        }
        if (!_uiState.value.hasApiKey) {
            _uiState.update { it.copy(statusNotice = "Settings mein apni API key add karein pehle.") }
            return
        }
        if (agent.sessionEnded) {
            agent.resetForFreshSession()
        }
        VoiceSessionService.start(appContext)
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.LISTENING,
                partialTranscript = "",
                statusNotice = ""
            )
        }
        val langTag = if (_uiState.value.preferredLanguage == "english") "en-US" else "ur-PK"
        speechEngine.startListening(langTag)
    }

    /** Stops ONLY the current in-flight action; keeps the session ready without ending it. */
    fun stopCurrentAction() {
        activeTurnJob?.cancel()
        speechEngine.stopSpeaking()
        val res = agent.stopCurrentActionOnly()
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.IDLE,
                pendingApproval = null,
                statusNotice = res.replyText
            )
        }
    }

    /** Explicitly ends Flare's voice session, releases mic & foreground service, keeps app open. */
    fun endVoiceSession(reason: String = "user tapped end session") {
        activeTurnJob?.cancel()
        val out = agent.endVoiceSession(reason = reason)
        appendFeed(isUser = false, text = out.summary, outcomes = listOf(out))
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.SESSION_ENDED,
                partialTranscript = "",
                pendingApproval = null,
                statusNotice = "Voice session ended — microphone released."
            )
        }
    }

    private fun teardownVoiceResources() {
        speechEngine.stopAndRelease()
        screenCapture.release()
        VoiceSessionService.stop(appContext)
        _uiState.update { it.copy(screenAwarenessEnabled = false) }
    }

    fun submitCommand(text: String, alternatives: List<String> = emptyList()) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!_uiState.value.hasApiKey) {
            _uiState.update { it.copy(statusNotice = "Settings mein apni ${_uiState.value.selectedVendor.displayName} API key save karein.") }
            return
        }
        if (agent.sessionEnded) {
            agent.resetForFreshSession()
        }

        appendFeed(isUser = true, text = clean)
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.THINKING,
                pendingApproval = null,
                statusNotice = ""
            )
        }

        activeTurnJob?.cancel()
        activeTurnJob = viewModelScope.launch {
            val frame = if (_uiState.value.screenAwarenessEnabled) {
                screenCapture.captureSingleFrameJpeg()
            } else {
                null
            }
            _uiState.update { it.copy(sessionState = VoiceSessionState.WORKING) }
            val result = agent.handleUserTurn(
                transcript = clean,
                alternatives = alternatives,
                screenJpeg = frame
            )

            if (result.replyText.isNotBlank()) {
                appendFeed(
                    isUser = false,
                    text = result.replyText,
                    outcomes = result.outcomes,
                    latencyMs = result.latencyMs
                )
                if (_uiState.value.speakReplies && !result.sessionEnded) {
                    speechEngine.speak(result.replyText)
                }
            }

            _uiState.update {
                it.copy(
                    sessionState = when {
                        result.sessionEnded -> VoiceSessionState.SESSION_ENDED
                        result.pendingApproval != null -> VoiceSessionState.AWAITING_APPROVAL
                        else -> VoiceSessionState.IDLE
                    },
                    pendingApproval = result.pendingApproval
                )
            }
        }
    }

    fun approvePendingAction() {
        val req = _uiState.value.pendingApproval ?: return
        _uiState.update { it.copy(pendingApproval = null, sessionState = VoiceSessionState.WORKING) }
        activeTurnJob = viewModelScope.launch {
            val res = agent.executeApprovedAction(req)
            if (res.replyText.isNotBlank()) {
                appendFeed(isUser = false, text = res.replyText, outcomes = res.outcomes, latencyMs = res.latencyMs)
            }
            _uiState.update {
                it.copy(
                    sessionState = if (res.sessionEnded) VoiceSessionState.SESSION_ENDED else VoiceSessionState.IDLE
                )
            }
        }
    }

    fun denyPendingAction() {
        _uiState.update {
            it.copy(
                pendingApproval = null,
                sessionState = VoiceSessionState.IDLE,
                statusNotice = "Action cancelled — nothing was sent or shared."
            )
        }
    }

    fun saveProviderConfig(
        vendor: ProviderVendor,
        apiKey: String,
        model: String,
        customBaseUrl: String
    ) {
        keyStore.setSelectedVendor(vendor)
        if (apiKey.isNotBlank()) {
            keyStore.setApiKey(vendor, apiKey)
        }
        keyStore.setModelOverride(vendor, model)
        if (vendor == ProviderVendor.OPENAI_COMPATIBLE) {
            keyStore.setCustomBaseUrl(customBaseUrl)
        }
        _uiState.update {
            it.copy(
                selectedVendor = vendor,
                hasApiKey = !vendor.requiresKey || keyStore.hasApiKey(vendor),
                modelName = model.trim().ifEmpty { vendor.defaultModel },
                customBaseUrl = customBaseUrl.trim(),
                statusNotice = "${vendor.displayName} settings saved securely in Android Keystore."
            )
        }
    }

    fun clearCurrentApiKey() {
        val vendor = _uiState.value.selectedVendor
        keyStore.clearApiKey(vendor)
        _uiState.update {
            it.copy(
                hasApiKey = !vendor.requiresKey,
                statusNotice = "${vendor.displayName} API key removed."
            )
        }
    }

    fun setPreferredLanguage(lang: String) {
        agent.context.preferredLanguage = if (lang == "english") {
            PreferredLanguage.ENGLISH
        } else {
            PreferredLanguage.ROMAN_URDU
        }
        _uiState.update { it.copy(preferredLanguage = lang) }
    }

    fun setDarkThemeOverride(dark: Boolean?) {
        _uiState.update { it.copy(darkThemeOverride = dark) }
    }

    fun setSpeakReplies(enabled: Boolean) {
        if (!enabled) speechEngine.stopSpeaking()
        _uiState.update { it.copy(speakReplies = enabled) }
    }

    private fun appendFeed(
        isUser: Boolean,
        text: String,
        outcomes: List<ActionOutcome> = emptyList(),
        latencyMs: Long = 0L
    ) {
        val item = FeedItem(
            id = nextFeedId++,
            isUser = isUser,
            text = text,
            outcomes = outcomes,
            latencyMs = latencyMs
        )
        _uiState.update { it.copy(feed = (it.feed + item).takeLast(40)) }
    }

    override fun onCleared() {
        super.onCleared()
        activeTurnJob?.cancel()
        teardownVoiceResources()
        speechEngine.shutdown()
    }
}
