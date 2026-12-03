package dev.mau.assistant.core

/** The models offered in the UI, with rough prices so users can make an informed choice. */
data class ModelInfo(val id: String, val label: String, val blurb: String, val priceIn: Double, val priceCached: Double, val priceOut: Double)

object Models {
    // $/1M tokens; third-party price lists (Nov 2026) - shown as rough guidance only.
    val CHAT = listOf(
        ModelInfo("gpt-6-luna", "Luna", "fastest & cheapest · everyday tasks", 0.10, 0.01, 0.50),
        ModelInfo("gpt-5.4-mini", "GPT-5.4 mini", "cheap, solid reasoning", 0.75, 0.075, 4.50),
        ModelInfo("gpt-6.1-terra", "Terra", "smarter · ~10× Luna", 1.00, 0.10, 5.00),
        ModelInfo("gpt-6.1-sol", "Sol", "strongest reasoning · ~20× Luna", 2.00, 0.10, 10.00),
    )
    val EFFORTS = listOf("" to "Model default", "low" to "Low (fast)", "medium" to "Medium", "high" to "High (thorough)")

    const val VOICE_MODEL = "gpt-realtime-2.1-mini"   // speech-to-speech for phone calls
    const val VOICE_AUDIO_IN = 10.0
    const val VOICE_AUDIO_OUT = 20.0
    const val VOICE_TEXT_IN = 0.60
    const val VOICE_TEXT_OUT = 2.40

    fun info(id: String) = CHAT.firstOrNull { it.id == id }
    fun label(id: String) = info(id)?.label ?: id
    fun effortLabel(e: String) = EFFORTS.firstOrNull { it.first == e }?.second ?: e

    /** Tasks where a stronger model is worth offering before starting. */
    private val CHALLENGING = Regex(
        "\\b(chess|game|puzzle|play|win|strategy|plan|research|negotiat\\w*|analy[sz]e|debug|compare|investigate|" +
            "step[- ]by[- ]step|complex|difficult|hard|tricky)\\b", RegexOption.IGNORE_CASE,
    )
    fun looksChallenging(task: String) = CHALLENGING.containsMatchIn(task)
}
