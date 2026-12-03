package dev.mau.assistant.control

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

data class LiveRun(
    val runId: Long,
    val task: String,
    val origin: String,
    val status: String = "starting",
    val lines: List<String> = emptyList(),
    val costUsd: Double = 0.0,
)

/** A question or approval the agent is waiting on. Answered from whichever surface the user uses first. */
data class Prompt(
    val id: Long,
    val kind: String,              // "ask" | "confirm"
    val text: String,
    val options: List<String> = emptyList(),
    val answer: CompletableDeferred<String?> = CompletableDeferred(),
)

/** Process-wide live state shared by the service, the UI, the overlay and notification actions. */
object AgentBus {
    val live = MutableStateFlow<LiveRun?>(null)
    val prompt = MutableStateFlow<Prompt?>(null)
    val finished = MutableStateFlow<List<String>>(emptyList())   // recent result summaries for the UI

    @Volatile var stopRequested = false
    @Volatile var currentJob: Job? = null
    private val ids = AtomicLong(1)

    fun nextId() = ids.getAndIncrement()

    fun log(line: String) = live.update { it?.copy(lines = (it.lines + line).takeLast(200)) }
    fun status(s: String, cost: Double? = null) = live.update { it?.copy(status = s, costUsd = cost ?: it.costUsd) }

    /** The big red button: stops the running task and cancels anything queued. */
    fun stopAll(reason: String = "Stopped by you") {
        stopRequested = true
        prompt.value?.answer?.complete(null)
        currentJob?.cancel()
        log("■ $reason")
        StopSignals.listeners.forEach { it() }
    }

    fun answer(promptId: Long, value: String?) {
        val p = prompt.value ?: return
        if (p.id == promptId) p.answer.complete(value)
    }
}

object StopSignals {
    val listeners = mutableListOf<() -> Unit>()
}
