package ai.flare.android.providers

import ai.flare.android.intelligence.ToolCall
import ai.flare.android.intelligence.ToolDefinition
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI-compatible Chat Completions adapter supporting OpenAI, Groq,
 * OpenRouter, NVIDIA NIM, and local Ollama / LM Studio endpoints.
 */
class OpenAiCompatibleProvider(
    private val vendor: ProviderVendor,
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String,
    private val client: OkHttpClient = GeminiProvider.defaultClient()
) : LlmProvider {

    override val name: String = "${vendor.id}:$model"

    override suspend fun complete(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray?
    ): LlmResponse = withContext(Dispatchers.IO) {
        val t0 = System.nanoTime()
        if (vendor.requiresKey && apiKey.isBlank()) {
            return@withContext LlmResponse(error = "Missing ${vendor.displayName} API key. Add your key in Settings.")
        }
        try {
            val payload = buildPayload(systemPrompt, messages, tools, screenJpeg)
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/chat/completions")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val ms = (System.nanoTime() - t0) / 1_000_000L
                if (!resp.isSuccessful) {
                    val safe = SecureKeyStore.scrubSecrets("HTTP ${resp.code}: ${raw.take(220)}")
                    return@withContext LlmResponse(latencyMs = ms, error = safe)
                }
                parseResponse(raw, ms)
            }
        } catch (e: Exception) {
            val ms = (System.nanoTime() - t0) / 1_000_000L
            LlmResponse(latencyMs = ms, error = SecureKeyStore.scrubSecrets("${e.javaClass.simpleName}: ${e.message}"))
        }
    }

    private fun buildPayload(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray?
    ): JSONObject {
        val arr = JSONArray()
        arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
        messages.forEachIndexed { idx, msg ->
            val obj = JSONObject().put("role", msg.role)
            if (msg.role == "tool" && msg.toolCallId != null) {
                obj.put("tool_call_id", msg.toolCallId)
                obj.put("content", msg.content)
            } else if (idx == messages.lastIndex && msg.role == "user" && screenJpeg != null && screenJpeg.isNotEmpty()) {
                val b64 = Base64.encodeToString(screenJpeg, Base64.NO_WRAP)
                val parts = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", msg.content))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                    )
                obj.put("content", parts)
            } else {
                obj.put("content", msg.content)
            }
            arr.put(obj)
        }

        val toolArr = JSONArray()
        for (tool in tools) {
            toolArr.put(
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", tool.name)
                            .put("description", tool.description)
                            .put("parameters", JSONObject(tool.parametersJson))
                    )
            )
        }

        return JSONObject()
            .put("model", model)
            .put("messages", arr)
            .put("tools", toolArr)
            .put("temperature", 0.2)
            .put("max_tokens", 1024)
    }

    private fun parseResponse(raw: String, latencyMs: Long): LlmResponse {
        val root = JSONObject(raw)
        val msg = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: return LlmResponse(latencyMs = latencyMs, error = "Empty model choices")
        val content = msg.optString("content", "").trim()
        val calls = mutableListOf<ToolCall>()
        val tcArr = msg.optJSONArray("tool_calls")
        if (tcArr != null) {
            for (i in 0 until tcArr.length()) {
                val tc = tcArr.optJSONObject(i) ?: continue
                val id = tc.optString("id", "oai_$i")
                val fn = tc.optJSONObject("function") ?: continue
                val name = fn.optString("name", "")
                val argsRaw = fn.optString("arguments", "{}")
                val argsObj = runCatching { JSONObject(argsRaw) }.getOrDefault(JSONObject())
                calls.add(ToolCall(id = id, name = name, args = GeminiProvider.jsonObjectToMap(argsObj)))
            }
        }
        return LlmResponse(text = content, toolCalls = calls, latencyMs = latencyMs)
    }
}
