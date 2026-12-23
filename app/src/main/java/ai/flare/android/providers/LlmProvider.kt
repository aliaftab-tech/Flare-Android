package ai.flare.android.providers

import ai.flare.android.intelligence.ToolCall
import ai.flare.android.intelligence.ToolDefinition

data class ChatMessage(
    val role: String, // "user" | "assistant" | "tool"
    val content: String,
    val toolCallId: String? = null,
    val toolName: String? = null
)

data class LlmResponse(
    val text: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val latencyMs: Long = 0L,
    val error: String? = null
)

interface LlmProvider {
    val name: String
    suspend fun complete(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray? = null
    ): LlmResponse
}
