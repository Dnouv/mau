package dev.mau.assistant.control

import dev.mau.assistant.core.Brand

import android.content.Context
import android.content.Intent
import dev.mau.assistant.device.AgentA11yService
import dev.mau.assistant.ui.MainActivity
import dev.mau.assistant.voice.Voice
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How the agent talks to the user mid-task. Every prompt is shown at once as an in-app dialog, a heads-up
 * notification (works from the lock screen / other apps) and, if enabled, spoken aloud. First answer wins.
 * Approvals that time out count as DECLINED - silence never authorises anything.
 */
class UserChannel(private val ctx: Context, private val speak: Boolean) {

    suspend fun ask(question: String, options: List<String> = emptyList(), timeoutMs: Long = 180_000, speak: Boolean? = null): String? =
        prompt("ask", question, options, timeoutMs, speak)

    suspend fun confirm(summary: String, timeoutMs: Long = 120_000): Boolean =
        prompt("confirm", summary, emptyList(), timeoutMs)?.let { it.equals("yes", true) || it.equals("approve", true) } ?: false

    private suspend fun prompt(kind: String, text: String, options: List<String>, timeoutMs: Long, speakOverride: Boolean? = null): String? {
        val p = Prompt(AgentBus.nextId(), kind, text, options)
        AgentBus.prompt.value = p
        if (!floatingCard(p)) Notifications.prompt(ctx, p)      // one alert: floating card if visible, else notification
        if (speakOverride ?: speak) Voice.speak(ctx, if (kind == "confirm") "I need your approval. $text" else text)
        val answer = withTimeoutOrNull(timeoutMs) { p.answer.await() }
        if (AgentBus.prompt.value?.id == p.id) AgentBus.prompt.value = null
        Notifications.clearPrompt(ctx)
        AgentA11yService.instance?.hideCard("prompt:${p.id}")
        return answer
    }

    /** Same prompt as a floating on-screen card, so it isn't missed while Mau is working inside another app. */
    private fun floatingCard(p: Prompt): Boolean {
        if (MainActivity.visible) return true                    // the in-app sheet is already showing it
        if (!dev.mau.assistant.inbox.FloatingCards.canShow(ctx)) return false
        val svc = AgentA11yService.instance ?: return false
        val buttons = mutableListOf<Pair<String, () -> Unit>>()
        if (p.kind == "confirm") {
            buttons += "Approve" to { AgentBus.answer(p.id, "yes") }
            buttons += "Decline" to { AgentBus.answer(p.id, null) }
        } else {
            p.options.take(3).forEach { o -> buttons += o.take(24) to { AgentBus.answer(p.id, o) } }
            buttons += "Answer…" to {
                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
        svc.showCard(if (p.kind == "confirm") "🛡 ${Brand.name} needs your approval" else "✦ ${Brand.name} has a question", p.text.take(300), buttons, autoHideMs = 0, tag = "prompt:${p.id}")
        return true
    }
}
