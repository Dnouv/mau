package dev.mau.assistant.agent

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class LlmError(msg: String) : Exception(msg)

/** OpenAI Responses API (stateless: store=false, encrypted reasoning carried across turns). */
class OpenAiClient(private val apiKey: String) {
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
    private val dropped = HashSet<String>()

    suspend fun create(model: String, instructions: String, input: JSONArray, tools: JSONArray, effort: String?): JSONObject {
        if (apiKey.isBlank()) throw LlmError("No OpenAI API key set. Add it in Settings.")
        val body = JSONObject()
            .put("model", model).put("instructions", instructions).put("input", input).put("tools", tools)
            .put("tool_choice", "auto").put("parallel_tool_calls", false).put("max_output_tokens", 4000)
            .put("store", false).put("include", JSONArray().put("reasoning.encrypted_content"))
            .put("prompt_cache_key", "mau-android-v1")
        if (!effort.isNullOrBlank()) body.put("reasoning", JSONObject().put("effort", effort))
        dropped.forEach { body.remove(it) }
        repeat(5) {
            val (code, text) = post(body)
            if (code in 200..299) return JSONObject(text)
            val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(300))
            if (code == 400) {   // drop optional params this model rejects (400s are not billed)
                val bad = listOf("parallel_tool_calls", "reasoning", "prompt_cache_key", "include").firstOrNull { body.has(it) && msg.lowercase().contains(it.substringBefore('_')) }
                if (bad != null) { dropped.add(bad); body.remove(bad); return@repeat }
            }
            if (code == 429 || code >= 500) { kotlinx.coroutines.delay(2000L * (it + 1)); return@repeat }
            throw LlmError(if (code == 401) "OpenAI rejected the API key (401)." else "OpenAI error $code: $msg")
        }
        throw LlmError("OpenAI request failed after retries")
    }

    /** One-shot structured call (no tools): returns the parsed JSON object and its cost. */
    suspend fun json(model: String, instructions: String, input: String, schema: JSONObject): Pair<JSONObject, Double> {
        if (apiKey.isBlank()) throw LlmError("No OpenAI API key set.")
        val body = JSONObject().put("model", model).put("instructions", instructions).put("input", input).put("store", false)
            .put("max_output_tokens", 2000)
            .put("text", JSONObject().put("format", JSONObject().put("type", "json_schema").put("name", "out").put("schema", schema).put("strict", true)))
        val (code, text) = post(body)
        if (code !in 200..299) throw LlmError("OpenAI error $code: ${text.take(200)}")
        val resp = JSONObject(text)
        val out = resp.optJSONArray("output") ?: JSONArray()
        val msg = (0 until out.length()).map { out.getJSONObject(it) }.firstOrNull { it.optString("type") == "message" }
        val content = msg?.optJSONArray("content")
        val txt = (0 until (content?.length() ?: 0)).mapNotNull { content!!.getJSONObject(it).optString("text").takeIf { t -> t.isNotBlank() } }.joinToString("")
        return (runCatching { JSONObject(txt) }.getOrDefault(JSONObject())) to cost(model, resp.optJSONObject("usage"))
    }

    private suspend fun post(body: JSONObject): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val req = Request.Builder().url("https://api.openai.com/v1/responses")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val call = http.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(LlmError("Network error: ${e.message}")) }
            override fun onResponse(call: Call, response: Response) { response.use { if (cont.isActive) cont.resume(it.code to it.body.string()) } }
        })
    }

    companion object {
        fun cost(model: String, usage: JSONObject?): Double {
            usage ?: return 0.0
            val m = dev.mau.assistant.core.Models.info(model)
            val (pi, pc, po) = if (m != null) Triple(m.priceIn, m.priceCached, m.priceOut) else Triple(2.0, 0.2, 10.0)  // pessimistic for unknown
            val inTok = usage.optInt("input_tokens"); val outTok = usage.optInt("output_tokens")
            val cached = usage.optJSONObject("input_tokens_details")?.optInt("cached_tokens") ?: 0
            return ((inTok - cached) * pi + cached * pc + outTok * po) / 1e6
        }
    }
}
