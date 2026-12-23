package ai.flare.android.providers

/**
 * BYOK provider catalog for Flare Android.
 * Zero API keys are embedded in source code or build config.
 * Users supply their own keys stored locally in Android Keystore.
 */
enum class ProviderVendor(
    val id: String,
    val displayName: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val requiresKey: Boolean = true
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        defaultModel = "gemini-2.5-flash",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        defaultModel = "gpt-4o-mini",
        defaultBaseUrl = "https://api.openai.com/v1"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultModel = "llama-3.3-70b-versatile",
        defaultBaseUrl = "https://api.groq.com/openai/v1"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultModel = "google/gemini-2.5-flash",
        defaultBaseUrl = "https://openrouter.ai/api/v1"
    ),
    NVIDIA(
        id = "nvidia",
        displayName = "NVIDIA NIM",
        defaultModel = "meta/llama-3.3-70b-instruct",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1"
    ),
    OPENAI_COMPATIBLE(
        id = "openai-compatible",
        displayName = "Local / Custom (Ollama)",
        defaultModel = "qwen2.5:7b",
        defaultBaseUrl = "http://127.0.0.1:11434/v1",
        requiresKey = false
    );

    companion object {
        fun fromId(id: String?): ProviderVendor =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: GEMINI
    }
}

data class ProviderSettings(
    val vendor: ProviderVendor = ProviderVendor.GEMINI,
    val model: String = ProviderVendor.GEMINI.defaultModel,
    val customBaseUrl: String = ""
) {
    fun effectiveBaseUrl(): String =
        customBaseUrl.trim().trimEnd('/').ifEmpty { vendor.defaultBaseUrl }
}
