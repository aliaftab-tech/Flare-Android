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
import java.util.concurrent.TimeUnit

/**
 * Native Google Gemini REST provider with function calling and optional
 * user-consented MediaProjection screenshot grounding.
 */
class GeminiProvider(
    private val apiKey: String,
    private val model: String = ProviderVendor.GEMINI.defaultModel,
    private val baseUrl: String = ProviderVendor.GEMINI.defaultBaseUrl,
    private val client: OkHttpClient = defaultClient()
) : LlmProvider {

    override val name: String = "gemini:$model"

    override suspend fun complete(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray?
    ): LlmResponse = withContext(Dispatchers.IO) {
        val t0 = System.nanoTime()
        if (apiKey.isBlank()) {
            return@withContext LlmResponse(error = "Missing Gemini API key. Add your key in Settings.")
        }
        try {
            val body = buildRequestJson(systemPrompt, messages, tools, screenJpeg)
            val url = "${baseUrl.trimEnd('/')}/models/$model:generateContent"
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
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

    private fun buildRequestJson(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray?
    ): JSONObject {
        val contents = JSONArray()
        messages.forEachIndexed { idx, msg ->
            val parts = JSONArray()
            when (msg.role) {
                "tool" -> {
                    parts.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject()
                                .put("name", msg.toolName ?: "tool")
                                .put("response", JSONObject().put("result", msg.content))
                        )
                    )
                }
                else -> {
                    parts.put(JSONObject().put("text", msg.content))
                    if (idx == messages.lastIndex && msg.role == "user" && screenJpeg != null && screenJpeg.isNotEmpty()) {
                        parts.put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject()
                                    .put("mimeType", "image/jpeg")
                                    .put("data", Base64.encodeToString(screenJpeg, Base64.NO_WRAP))
                            )
                        )
                    }
                }
            }
            val role = if (msg.role == "assistant") "model" else "user"
            contents.put(JSONObject().put("role", role).put("parts", parts))
        }

        val decls = JSONArray()
        for (tool in tools) {
            decls.put(
                JSONObject()
                    .put("name", tool.name)
                    .put("description", tool.description)
                    .put("parameters", JSONObject(tool.parametersJson))
            )
        }

        return JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 1024))
    }

    private fun parseResponse(raw: String, latencyMs: Long): LlmResponse {
        val root = JSONObject(raw)
        val candidates = root.optJSONArray("candidates") ?: return LlmResponse(latencyMs = latencyMs, error = "Empty model response")
        val parts = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return LlmResponse(latencyMs = latencyMs)

        val textBuf = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val txt = part.optString("text", "")
            if (txt.isNotEmpty()) {
                if (textBuf.isNotEmpty()) textBuf.append("\n")
                textBuf.append(txt)
            }
            val fc = part.optJSONObject("functionCall")
            if (fc != null) {
                val name = fc.optString("name", "")
                val argsObj = fc.optJSONObject("args") ?: JSONObject()
                calls.add(ToolCall(id = "gem_${i}_${System.nanoTime()}", name = name, args = jsonObjectToMap(argsObj)))
            }
        }
        return LlmResponse(text = textBuf.toString().trim(), toolCalls = calls, latencyMs = latencyMs)
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        internal fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
            val map = mutableMapOf<String, Any?>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = unwrapJson(obj.opt(k))
            }
            return map
        }

        private fun unwrapJson(v: Any?): Any? = when (v) {
            null, JSONObject.NULL -> null
            is JSONObject -> jsonObjectToMap(v)
            is JSONArray -> (0 until v.length()).map { unwrapJson(v.opt(it)) }
            else -> v
        }
    }
}
