package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mau.assistant.MauApp
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.control.LiveRun
import dev.mau.assistant.control.TaskRunner
import dev.mau.assistant.core.Run
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.ModelChip
import dev.mau.assistant.ui.components.NavIcons
import dev.mau.assistant.ui.components.StatusIcon
import dev.mau.assistant.ui.components.ago
import dev.mau.assistant.ui.components.granted
import dev.mau.assistant.ui.components.toolIcon
import dev.mau.assistant.voice.Voice

private val USER_ORIGINS = Regex("^(chat|voice|tile|schedule:.*|trigger:.*)$")

@Composable
fun HomeScreen(listenRequest: Int, setupMissing: Int, onOpenSetup: () -> Unit) {
    val ctx = LocalContext.current
    val app = MauApp.get(ctx)
    val live by AgentBus.live.collectAsState()
    val finished by AgentBus.finished.collectAsState()
    val history = remember(live, finished) { app.db.runs(60).filter { USER_ORIGINS.matches(it.origin) } }
    var input by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var pickModel by remember { mutableStateOf<String?>(null) }
    var pickEffort by remember { mutableStateOf<String?>(null) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // Newest message sits at index 0 (reverse layout): jump there whenever a task starts or finishes.
    LaunchedEffect(history.firstOrNull()?.id, live?.task, finished.size) { listState.animateScrollToItem(0) }

    fun send(text: String, origin: String) {
        if (text.isBlank()) return
        TaskRunner.nextModel = pickModel; TaskRunner.nextEffort = pickEffort
        TaskRunner.submit(ctx, text.trim(), origin); input = ""; pickModel = null; pickEffort = null
        focus.clearFocus()
    }
    fun listen() {
        if (!granted(ctx, Manifest.permission.RECORD_AUDIO)) { micPerm.launch(Manifest.permission.RECORD_AUDIO); return }
        listening = true
        Voice.listen(ctx, onPartial = { input = it }) { heard -> listening = false; heard?.let { input = it; send(it, "voice") } }
    }
    LaunchedEffect(listenRequest) { if (listenRequest > 0) listen() }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            live?.let { l -> item(key = "live") { LiveCard(l) } }
            if (history.isEmpty() && live == null) item(key = "welcome") { Welcome(app.prefs.ownerName) { input = it } }
            items(history, key = { it.id }) { r ->
                if (live?.task == r.task && r.status == "running") return@items
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    UserBubble(r.task, r.started, r.origin)
                    if (r.status != "running") MauBubble(r)
                }
            }
            if (app.prefs.paused) item(key = "paused") { Banner("${Brand.name} is paused", "Nothing runs - not even schedules or autopilot - until you resume in Settings.", true) }
            if (setupMissing > 0) item(key = "setup") {
                Banner("Finish setup", "$setupMissing step${if (setupMissing > 1) "s" else ""} left so ${Brand.name} can work fully.", false, "Continue", onOpenSetup)
            }
        }
        Composer(input, { input = it }, listening, pickModel ?: app.prefs.model, pickEffort ?: app.prefs.reasoningEffort, pickModel != null,
            onModel = { m, e -> pickModel = m; pickEffort = e }, onMic = { if (listening) Voice.stopSpeaking() else listen() },
            onSend = { send(input, "chat") }, showSuggestions = input.isBlank() && history.isNotEmpty() && live == null) { input = it }
    }
}

@Composable
private fun Welcome(name: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(MauIcons.Sparkle, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(Modifier.height(16.dp))
        Text(if (name.isNotBlank()) "Hi ${name.split(" ").first()}, I'm ${Brand.name}." else "Hi, I'm ${Brand.name}.", style = MaterialTheme.typography.headlineMedium)
        Text("I can use your apps for you, watch your messages and run things on a schedule. You stay in control.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        SUGGESTIONS.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                row.forEach { (title, prompt) ->
                    Card(Modifier.weight(1f).clickable { onPick(prompt) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Text(title, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private val SUGGESTIONS = listOf(
    "💬 Anything important in my messages?" to "Anything important in my messages today?",
    "🚕 Compare cab prices" to "Compare cab prices to ",
    "🛒 Cheapest groceries" to "Compare grocery prices for ",
    "⏰ Set an alarm" to "Set an alarm for ",
    "🔔 Ring me when Mom messages" to "When Mom messages me, ring me",
    "📅 Daily digest" to "Every day at 9pm, tell me what's important in my messages",
)

@Composable
private fun UserBubble(text: String, time: Long, origin: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(horizontalAlignment = Alignment.End) {
            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp), color = MaterialTheme.colorScheme.primary) {
                Text(text, Modifier.widthIn(max = 300.dp).padding(horizontal = 14.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onPrimary)
            }
            val via = when { origin == "voice" -> "🎙 · "; origin.startsWith("schedule") -> "⏰ scheduled · "; origin.startsWith("trigger") -> "⚡ rule · "; else -> "" }
            Text(via + ago(time), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, end = 4.dp))
        }
    }
}

@Composable
private fun MauBubble(r: Run) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.Top) {
        StatusIcon(r.status, 30)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Surface(shape = RoundedCornerShape(4.dp, 20.dp, 20.dp, 20.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.clickable { open = !open }) {
                Column(Modifier.widthIn(max = 300.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(r.summary.ifBlank { r.status }, style = MaterialTheme.typography.bodyMedium)
                    AnimatedVisibility(open) {
                        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MauApp.get(ctx).db.steps(r.id).forEach { s ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(toolIcon(s.tool), null, Modifier.size(14.dp), tint = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("${s.tool.replace('_', ' ')} · ${s.result.lineSequence().first().take(70)}", fontSize = 12.sp, maxLines = 1,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            Text("≈$${"%.3f".format(r.costUsd)} · tap for steps", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, start = 4.dp))
        }
    }
}

@Composable
private fun LiveCard(l: LiveRun) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Working on it…", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(l.task, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                }
                Button(onClick = { AgentBus.stopAll() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Icon(MauIcons.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop")
                }
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)))
            Spacer(Modifier.height(10.dp))
            l.lines.filter { it.startsWith("→") || it.startsWith("💭") || it.startsWith("📞") || it.startsWith("⚠") }.takeLast(6).forEach { line ->
                val tool = line.removePrefix("→ ").substringBefore(" ")
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                    Icon(if (line.startsWith("→")) toolIcon(tool) else MauIcons.Sparkle, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(line.removePrefix("→ ").removePrefix("💭 ").replace('_', ' ').take(90), fontSize = 12.sp, maxLines = 1)
                }
            }
            Text("${l.status} · ≈$${"%.3f".format(l.costUsd)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun Banner(title: String, body: String, danger: Boolean, action: String? = null, onAction: (() -> Unit)? = null) {
    Card(colors = CardDefaults.cardColors(containerColor = if (danger) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall)
            }
            if (action != null && onAction != null) Button(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun Composer(
    input: String, onInput: (String) -> Unit, listening: Boolean, model: String, effort: String, override: Boolean,
    onModel: (String?, String?) -> Unit, onMic: () -> Unit, onSend: () -> Unit, showSuggestions: Boolean, onSuggestion: (String) -> Unit,
) {
    Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (showSuggestions) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                items(SUGGESTIONS) { (t, p) -> AssistChip(onClick = { onSuggestion(p) }, label = { Text(t, fontSize = 12.sp) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModelChip(model, effort, override, onModel)
                Spacer(Modifier.weight(1f))
                if (listening) Text("Listening…", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                TextField(
                    input, onInput, Modifier.weight(1f),
                    placeholder = { Text(if (listening) "Listening…" else "Ask ${Brand.name} to do something") },
                    shape = RoundedCornerShape(24.dp), maxLines = 5,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                if (input.isBlank()) {
                    val pulse = rememberInfiniteTransition(label = "mic").animateFloat(1f, 1.15f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "s")
                    FilledIconButton(onClick = onMic, Modifier.size(52.dp).scale(if (listening) pulse.value else 1f)) {
                        Icon(MauIcons.Mic, "Speak", Modifier.size(26.dp))
                    }
                } else FilledIconButton(onClick = onSend, Modifier.size(52.dp)) { Icon(NavIcons.Send, "Send", Modifier.size(24.dp)) }
            }
        }
    }
}
