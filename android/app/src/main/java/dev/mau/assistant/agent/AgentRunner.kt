package dev.mau.assistant.agent

import android.content.Context
import android.content.Intent
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.core.Db
import dev.mau.assistant.core.Prefs
import dev.mau.assistant.core.Step
import dev.mau.assistant.device.AgentA11yService
import dev.mau.assistant.mcp.McpRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class RunResult(
    val runId: Long, val status: String, val summary: String, val steps: Int, val seconds: Double,
    val costUsd: Double, val reports: JSONArray, val executor: Executor,
)

/** One agent run: the model picks one tool per turn until finish / budget / stop. */
class AgentRunner(private val ctx: Context, private val prefs: Prefs, private val db: Db, private val mcp: McpRegistry?) {

    suspend fun run(task: String, origin: String, executor: Executor, topLevel: Boolean, maxSteps: Int = prefs.maxSteps,
                    maxUsd: Double = prefs.perRunUsd.toDouble(), modelOverride: String? = null, effortOverride: String? = null): RunResult {
        val started = System.currentTimeMillis()
        val runId = db.startRun(task, origin)
        val client = OpenAiClient(prefs.openAiKey)
        val model = modelOverride ?: prefs.model
        val effort = (effortOverride ?: prefs.reasoningEffort).ifBlank { null }
        var cost = 0.0
        var status = "failed"; var summary = "step budget exhausted"
        fun overlay(text: String) = AgentA11yService.instance?.showOverlay(text)   // live instance, never a stale one
        try {
            val tools = ToolDefs.build(topLevel, mcp?.toolDefs() ?: emptyList())
            val input = JSONArray()
            input.put(userText(intro(task, origin)))
            val first = executor.observe()
            val screens = ArrayList<JSONObject>()        // items carrying a screen, oldest first
            val fullText = HashMap<JSONObject, String>()
            input.put(screenMessage(first).also { screens.add(it); fullText[it] = first.text })
            overlay("starting")

            for (turn in 1..maxSteps) {
                currentCoroutineContext().ensureActive()
                if (AgentBus.stopRequested) { status = "stopped"; summary = "Stopped by you."; break }
                if (cost >= maxUsd) { summary = "Stopped: per-task budget \$${"%.2f".format(maxUsd)} reached."; break }
                if (db.spentSince(startOfDay()) + cost >= prefs.dailyUsd) { summary = "Stopped: daily budget \$${prefs.dailyUsd} reached."; break }

                val resp = client.create(model, Prompts.SYSTEM.replace("You are Mau,", "You are ${dev.mau.assistant.core.Brand.name},"), input, tools, effort)
                executor.extraCost = 0.0
                cost += OpenAiClient.cost(model, resp.optJSONObject("usage"))
                AgentBus.status("step $turn", cost)
                val output = resp.optJSONArray("output") ?: JSONArray()
                val calls = ArrayList<JSONObject>()
                for (i in 0 until output.length()) {
                    val item = output.getJSONObject(i)
                    input.put(item)                                  // keep reasoning/messages/calls in context
                    when (item.optString("type")) {
                        "function_call" -> calls.add(item)
                        "message" -> messageText(item).takeIf { it.isNotBlank() }?.let { AgentBus.log("💭 $it") }
                    }
                }
                if (calls.isEmpty()) {
                    val said = (0 until output.length()).joinToString(" ") { messageText(output.getJSONObject(it)) }
                    status = if (said.isBlank()) "failed" else "answered"; summary = said.ifBlank { "The model stopped without finishing." }
                    break
                }
                var finished: Pair<String, String>? = null
                var newScreen: Pair<JSONObject, String>? = null
                for ((idx, c) in calls.withIndex()) {
                    val callId = c.getString("call_id")
                    if (idx > 0) { input.put(outputItem(callId, "Skipped: one action per turn.")); continue }
                    val name = c.getString("name")
                    val args = runCatching { JSONObject(c.optString("arguments", "{}")) }.getOrNull()
                    if (args == null) { input.put(outputItem(callId, "Error: arguments were not valid JSON")); continue }
                    AgentBus.log("→ $name ${args.toString().take(120)}")
                    overlay("$turn · $name")
                    val out = executor.run(name, args)
                    val head = out.text.lineSequence().first()
                    if (out.isError) AgentBus.log("   ⚠ $head")
                    db.addStep(Step(runId, turn, name, args.toString(), out.text.take(600), out.isError, System.currentTimeMillis()))
                    if (out.hasScreen) {
                        val item = outputItem(callId, null).put("output", screenParts(out))
                        newScreen = item to out.text
                    } else input.put(outputItem(callId, out.text))
                    finished = out.finished
                    cost += executor.extraCost; executor.extraCost = 0.0      // e.g. a phone call's voice-model usage
                }
                newScreen?.let { (item, text) ->
                    prune(screens, fullText)                         // older screens lose their screenshot
                    input.put(item); screens.add(item); fullText[item] = text
                }
                if (finished != null) { status = finished.first; summary = finished.second; break }
            }
        } catch (e: CancellationException) {
            status = "stopped"; summary = "Stopped by you."
        } catch (e: LlmError) {
            status = "failed"; summary = e.message ?: "LLM error"
        } catch (e: Exception) {
            status = "failed"; summary = "Error: ${e.message}"
        } finally {
            AgentA11yService.instance?.hideOverlay()
        }
        executor.lastReport?.let { summary = it }      // numbers come from code, never from the model's retelling
        val result = JSONObject().put("reports", executor.reports).put("adds", executor.adds).put("removes", executor.removes)
        db.finishRun(runId, status, summary, cost, result)
        AgentBus.log("${if (status == "success") "✅" else "•"} $status: $summary")
        return RunResult(runId, status, summary, executor.step, (System.currentTimeMillis() - started) / 1000.0, cost, executor.reports, executor)
    }

    // ------------------------------------------------------------------ context
    private fun intro(task: String, origin: String): String {
        val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm z", Locale.getDefault()).format(Date())
        val mem = (db.searchMemories(task, 8) + db.memories(6)).distinctBy { it.id }.take(12)
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() }.distinct().sorted().joinToString(", ")
        return buildString {
            append("Task: $task\n")
            if (origin == "voice" || origin == "tile") append("(This request was spoken; the text is a speech-recognition transcript and may contain errors.)\n")
            append("\nDevice time: $now\n")
            if (mem.isNotEmpty()) append("What you remember about the user:\n" + mem.joinToString("\n") { "- (#${it.id}) ${it.text}" } + "\n")
            append("Never-touch apps: ${prefs.blockedPackages}\n")
            append("Installed apps: $apps\n\nCurrent screen follows.")
        }
    }

    private fun userText(t: String) = JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", t)))

    private fun screenMessage(o: ToolOutcome) = JSONObject().put("role", "user").put("content", screenParts(o))

    private fun screenParts(o: ToolOutcome): JSONArray {
        val a = JSONArray().put(JSONObject().put("type", "input_text").put("text", o.text))
        o.jpegB64?.let { a.put(JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,$it").put("detail", "high")) }
        return a
    }

    private fun outputItem(callId: String, text: String?) = JSONObject().put("type", "function_call_output").put("call_id", callId).apply { text?.let { put("output", it) } }

    /** Called before a new screen is appended: drop old screenshots; keep element lists of the last 3 screens. */
    private fun prune(screens: List<JSONObject>, fullText: Map<JSONObject, String>) {
        screens.asReversed().forEachIndexed { age, item ->
            var text = fullText[item] ?: return@forEachIndexed
            if (age >= KEEP_TEXT_SCREENS) text = text.lineSequence().take(2).joinToString(" ").take(240)
            val short = "(older screen, screenshot removed) $text"
            if (item.optString("type") == "function_call_output") item.put("output", short)
            else item.put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", short)))
        }
    }

    private fun messageText(item: JSONObject): String {
        if (item.optString("type") != "message") return ""
        val c = item.optJSONArray("content") ?: return ""
        return (0 until c.length()).mapNotNull { c.optJSONObject(it)?.optString("text") }.joinToString(" ").trim()
    }

    companion object {
        const val KEEP_TEXT_SCREENS = 3
        fun startOfDay(): Long = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
