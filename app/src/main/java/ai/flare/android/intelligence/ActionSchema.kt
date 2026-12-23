package ai.flare.android.intelligence

/**
 * Android-adapted generic capability tool schemas and honest outcome records.
 *
 * Strictly distinguishes:
 *  - `actionOk`: whether the Android intent/API call ran without error
 *  - `subtaskVerified`: whether an observable local state change occurred
 *  - `objectiveComplete`: whether the user's full requested goal is satisfied
 *  - `doNotClaimDone`: explicit guard preventing premature completion claims
 */
data class ToolDefinition(
    val name: String,
    val description: String,
    val parametersJson: String
)

data class ToolCall(
    val id: String,
    val name: String,
    val args: Map<String, Any?>
)

data class ActionOutcome(
    val ok: Boolean,
    val actionOk: Boolean = ok,
    val subtaskVerified: Boolean = false,
    val objectiveComplete: Boolean = false,
    val doNotClaimDone: Boolean = !objectiveComplete,
    val summary: String,
    val unsupported: Boolean = false,
    val needsApproval: Boolean = false,
    val sessionEnded: Boolean = false,
    val metadata: Map<String, Any?> = emptyMap()
)

object ActionSchema {
    val tools: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "open_app",
            description = "Open an installed Android app resolved dynamically via PackageManager launch intents. Never guesses hardcoded package names; uses phonetic matching against installed launcher labels.",
            parametersJson = """{"type":"object","properties":{"app_name":{"type":"string","description":"App name spoken by the user."}},"required":["app_name"]}"""
        ),
        ToolDefinition(
            name = "open_url",
            description = "Open a verified https/http URL in the user's default Android browser via ACTION_VIEW.",
            parametersJson = """{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}"""
        ),
        ToolDefinition(
            name = "web_search",
            description = "Search the web via Android's standard ACTION_WEB_SEARCH or default browser.",
            parametersJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}"""
        ),
        ToolDefinition(
            name = "draft_email",
            description = "Prepare an email draft (recipients, cc, subject, body) and open the user's mail app via ACTION_SENDTO mailto: after explicit user approval. Never sends silently.",
            parametersJson = """{"type":"object","properties":{"to":{"type":"array","items":{"type":"string"}},"cc":{"type":"array","items":{"type":"string"}},"subject":{"type":"string"},"body":{"type":"string"},"reply_all":{"type":"boolean"}},"required":["body"]}"""
        ),
        ToolDefinition(
            name = "draft_sms",
            description = "Prepare an SMS message draft for a phone number/recipient via ACTION_SENDTO smsto: after explicit user approval. Hands off to the user's SMS app; never sends silently.",
            parametersJson = """{"type":"object","properties":{"recipient":{"type":"string"},"body":{"type":"string"}},"required":["recipient","body"]}"""
        ),
        ToolDefinition(
            name = "copy_to_clipboard",
            description = "Copy a drafted prompt (for Codex, Antigravity, or any AI), email, or note cleanly to the Android clipboard so the user can paste it without truncation.",
            parametersJson = """{"type":"object","properties":{"label":{"type":"string"},"text":{"type":"string"}},"required":["text"]}"""
        ),
        ToolDefinition(
            name = "share_text",
            description = "Open the Android system share sheet (ACTION_SEND) with a drafted text after explicit user confirmation.",
            parametersJson = """{"type":"object","properties":{"subject":{"type":"string"},"text":{"type":"string"}},"required":["text"]}"""
        ),
        ToolDefinition(
            name = "adjust_volume",
            description = "Read or adjust Android media volume via AudioManager with verified OS readback.",
            parametersJson = """{"type":"object","properties":{"action":{"type":"string","enum":["get","increase","decrease","set"]},"amount":{"type":"integer"},"level":{"type":"integer"}},"required":["action"]}"""
        ),
        ToolDefinition(
            name = "set_alarm",
            description = "Create an alarm using Android's official AlarmClock.ACTION_SET_ALARM intent.",
            parametersJson = """{"type":"object","properties":{"hour":{"type":"integer"},"minute":{"type":"integer"},"message":{"type":"string"}},"required":["hour","minute"]}"""
        ),
        ToolDefinition(
            name = "set_timer",
            description = "Start a countdown timer using Android's official AlarmClock.ACTION_SET_TIMER intent.",
            parametersJson = """{"type":"object","properties":{"seconds":{"type":"integer"},"message":{"type":"string"}},"required":["seconds"]}"""
        ),
        ToolDefinition(
            name = "open_settings_panel",
            description = "Open a specific Android Settings panel (wifi, display, sound, bluetooth, volume) when Android security policy restricts direct background toggling.",
            parametersJson = """{"type":"object","properties":{"panel":{"type":"string","enum":["display","sound","wifi","bluetooth","main"]}},"required":["panel"]}"""
        ),
        ToolDefinition(
            name = "manage_plan",
            description = "Track verifiable milestones and required components for multi-step objectives without restarting completed steps on partial failure.",
            parametersJson = """{"type":"object","properties":{"action":{"type":"string","enum":["start","complete","fail","status","clear"]},"goal":{"type":"string"},"milestones":{"type":"array","items":{"type":"string"}},"required_components":{"type":"array","items":{"type":"string"}},"completion_criterion":{"type":"string"},"index":{"type":"integer"},"evidence":{"type":"string"},"reason":{"type":"string"}},"required":["action"]}"""
        ),
        ToolDefinition(
            name = "end_session",
            description = "End Flare's own active voice session and release the microphone without closing the Android app. Use ONLY when the user clearly asks Flare to stop listening or end the conversation — NEVER for stopping only the current action, closing another app, or hanging up a phone/WhatsApp call.",
            parametersJson = """{"type":"object","properties":{"reason":{"type":"string"},"farewell":{"type":"string"}}}"""
        )
    )
}
