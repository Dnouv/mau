package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mau.assistant.MauApp
import dev.mau.assistant.agent.AgentRunner
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.ui.components.EmptyState
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.StatusIcon
import dev.mau.assistant.ui.components.ago
import dev.mau.assistant.ui.components.toolIcon

@Composable
fun ActivityScreen(refresh: Int) {
    val ctx = LocalContext.current
    val db = MauApp.get(ctx).db
    val live by AgentBus.live.collectAsState()
    val finished by AgentBus.finished.collectAsState()
    var filter by remember { mutableStateOf("all") }
    val runs = remember(live, finished, refresh) { db.runs(200) }
    val today = remember(live, finished, refresh) { db.spentSince(AgentRunner.startOfDay()) }
    val shown = when (filter) {
        "attention" -> runs.filter { it.status in setOf("failed", "needs_user", "stopped") }
        "scheduled" -> runs.filter { it.origin.startsWith("schedule") || it.origin.startsWith("trigger") }
        "inbox" -> runs.filter { it.origin == "inbox" }
        else -> runs.filter { it.origin != "inbox" }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Spent today", style = MaterialTheme.typography.labelLarge)
                        Text("≈$${"%.3f".format(today)}", style = MaterialTheme.typography.headlineSmall)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${runs.count { it.started >= AgentRunner.startOfDay() && it.origin != "inbox" }} tasks", style = MaterialTheme.typography.titleMedium)
                        Text("daily cap $${"%.2f".format(MauApp.get(ctx).prefs.dailyUsd)}", fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("all" to "All tasks", "attention" to "Needs attention", "scheduled" to "Automations", "inbox" to "Inbox triage")) { (k, l) ->
                    FilterChip(filter == k, { filter = k }, label = { Text(l) })
                }
            }
        }
        if (shown.isEmpty()) item { EmptyState(MauIcons.History, "Nothing here yet", "Every task ${Brand.name} runs - with each step it took - shows up here.") }
        items(shown, key = { it.id }) { r ->
            var open by remember { mutableStateOf(false) }
            Card(Modifier.fillMaxWidth().clickable { open = !open }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(1.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        StatusIcon(r.status)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.task, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (r.summary.isNotBlank()) Text(r.summary, style = MaterialTheme.typography.bodySmall, maxLines = if (open) 20 else 2,
                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${ago(r.started)} · ${originLabel(r.origin)} · ≈$${"%.3f".format(r.costUsd)}", fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    AnimatedVisibility(open) {
                        Column(Modifier.padding(top = 10.dp, start = 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            db.steps(r.id).forEach { s ->
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(toolIcon(s.tool), null, Modifier.size(16.dp), tint = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(s.tool.replace('_', ' '), style = MaterialTheme.typography.labelMedium)
                                        Text(s.result.lineSequence().first().take(140), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun originLabel(o: String) = when {
    o == "chat" -> "typed"; o == "voice" || o == "tile" -> "voice"; o.startsWith("schedule") -> "scheduled"
    o.startsWith("trigger") -> "rule"; o == "inbox" -> "inbox"; o.startsWith("compare") -> "comparison"; else -> o
}
