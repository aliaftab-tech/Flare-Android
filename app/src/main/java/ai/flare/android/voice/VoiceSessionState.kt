package ai.flare.android.voice

/**
 * Explicit, calm, zero-vibration voice session states for Flare Android.
 */
enum class VoiceSessionState(val label: String) {
    IDLE("Ready"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    WORKING("Working"),
    AWAITING_APPROVAL("Needs Approval"),
    SESSION_ENDED("Session Ended"),
    ERROR("Needs Attention")
}
