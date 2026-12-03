@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mau.assistant.MauApp
import dev.mau.assistant.control.TaskRunner
import dev.mau.assistant.schedule.Scheduler
import dev.mau.assistant.ui.components.CompactEmpty
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.SectionHeader
import org.json.JSONObject
import java.text.DateFormat

private val ACTION_LABELS = linkedMapOf(
    "notify" to "Notify me", "ring" to "Ring me", "draft_reply" to "Draft a reply for me",
    "auto_reply" to "Reply automatically", "run_task" to "Run a task",
)

@Composable
fun AutomationsScreen() {
    val ctx = LocalContext.current
    val db = MauApp.get(ctx).db
    var tick by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    val rules = remember(tick) { db.triggers() }
    val schedules = remember(tick) { db.schedules() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Rules react to incoming messages. Schedules run at set times. Or just tell ${Brand.name}: \"when Mom messages, ring me\" " +
                    "or \"every evening, summarise my important messages\".", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { SectionHeader("Message rules") }
            if (rules.isEmpty()) item { CompactEmpty(MauIcons.Bolt, "No rules yet", "Create one with + or ask ${Brand.name} in plain words.") }
            items(rules, key = { "r${it.id}" }) { r ->
                AutomationCard(
                    icon = MauIcons.Bolt, title = r.name,
                    line = "When ${r.from.ifBlank { "anyone" }}${if (r.app.isNotBlank()) " on ${r.app}" else ""} messages" +
                        "${if (r.contains.isNotBlank()) " \"${r.contains}\"" else ""} → ${ACTION_LABELS[r.action] ?: r.action}",
                    detail = r.task.takeIf { it.isNotBlank() },
                    tag = if (r.once) "one-time" + if (r.expires > 0) " · until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(r.expires)}" else "" else null,
                    enabled = r.enabled, onToggle = { db.setTriggerEnabled(r.id, it); tick++ }, onDelete = { db.deleteTrigger(r.id); tick++ },
                )
            }
            item { SectionHeader("Schedules") }
            if (schedules.isEmpty()) item { CompactEmpty(MauIcons.Clock, "No schedules yet", "Daily digests, reminders and checks that run on their own.") }
            items(schedules, key = { "s${it.id}" }) { s ->
                AutomationCard(
                    icon = MauIcons.Clock, title = s.title, line = Scheduler.describe(s).substringBefore(" - "), detail = s.task,
                    tag = s.lastRun?.let { "last ran ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(it)}" },
                    enabled = s.enabled, onToggle = { Scheduler.setEnabled(ctx, db, s.id, it); tick++ }, onDelete = { Scheduler.cancel(ctx, db, s.id); tick++ },
                    onRun = { TaskRunner.submit(ctx, s.task, "schedule:${s.id}") },
                )
            }
        }
        ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp))
    }
    if (creating) NewAutomationSheet(onClose = { creating = false; tick++ })
}

@Composable
private fun AutomationCard(
    icon: ImageVector, title: String, line: String, detail: String?, tag: String?, enabled: Boolean,
    onToggle: (Boolean) -> Unit, onDelete: () -> Unit, onRun: (() -> Unit)? = null,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(1.dp)) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(line, style = MaterialTheme.typography.bodyMedium)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
                tag?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp)) }
                Row {
                    onRun?.let { IconButton(onClick = it) { Icon(Icons.Filled.PlayArrow, "Run now") } }
                    IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Switch(enabled, onToggle)
        }
    }
}

@Composable
private fun NewAutomationSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val db = MauApp.get(ctx).db
    var kind by remember { mutableStateOf("rule") }
    // rule fields
    var name by remember { mutableStateOf("") }
    var from by remember { mutableStateOf("") }
    var app by remember { mutableStateOf("") }
    var contains by remember { mutableStateOf("") }
    var action by remember { mutableStateOf("notify") }
    var task by remember { mutableStateOf("") }
    // schedule fields
    var when_ by remember { mutableStateOf("daily") }
    var time by remember { mutableStateOf("09:00") }
    var every by remember { mutableStateOf("120") }
    var msg by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("New automation", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(kind == "rule", { kind = "rule" }, label = { Text("When a message arrives") }, leadingIcon = { Icon(MauIcons.Bolt, null) })
                FilterChip(kind == "schedule", { kind = "schedule" }, label = { Text("On a schedule") }, leadingIcon = { Icon(MauIcons.Clock, null) })
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            if (kind == "rule") {
                OutlinedTextField(from, { from = it }, Modifier.fillMaxWidth(), label = { Text("From (contact name - blank for anyone)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(app, { app = it }, Modifier.weight(1f), label = { Text("App (optional)") }, singleLine = true)
                    OutlinedTextField(contains, { contains = it }, Modifier.weight(1f), label = { Text("Contains (optional)") }, singleLine = true)
                }
                Text("Then", style = MaterialTheme.typography.labelLarge)
                ACTION_LABELS.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (k, l) -> FilterChip(action == k, { action = k }, label = { Text(l) }) }
                    }
                }
                if (action in setOf("draft_reply", "auto_reply", "run_task")) OutlinedTextField(task, { task = it }, Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text(if (action == "run_task") "What should ${Brand.name} do?" else "How should ${Brand.name} reply? (or say: exact text)") })
                if (action == "auto_reply") Text("Replies go out without asking you.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            } else {
                OutlinedTextField(task, { task = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("What should ${Brand.name} do?") },
                    placeholder = { Text("e.g. Tell me what's important in my messages") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("daily" to "Every day", "weekdays" to "Weekdays", "interval" to "Every N min").forEach { (k, l) ->
                        FilterChip(when_ == k, { when_ = k }, label = { Text(l) })
                    }
                }
                if (when_ == "interval") OutlinedTextField(every, { every = it }, label = { Text("Minutes (≥15)") }, singleLine = true)
                else OutlinedTextField(time, { time = it }, label = { Text("Time (HH:MM)") }, singleLine = true)
            }
            Button(onClick = {
                if (kind == "rule") { db.addTrigger(name.trim(), app.trim(), from.trim(), contains.trim(), action, task.trim()); onClose() }
                else {
                    msg = Scheduler.createFromTool(ctx, db, JSONObject().put("title", name).put("task", task)
                        .put("kind", if (when_ == "weekdays") "daily" else when_).put("weekdays_only", when_ == "weekdays")
                        .put("time_of_day", time).put("every_minutes", every.toIntOrNull() ?: 60))
                    if (!msg.startsWith("Error")) onClose()
                }
            }, enabled = name.isNotBlank() && (kind == "rule" || task.isNotBlank()), modifier = Modifier.fillMaxWidth()) { Text("Create") }
            if (msg.isNotBlank()) Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
        }
    }
}
