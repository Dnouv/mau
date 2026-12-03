package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mau.assistant.MauApp
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.core.Models
import dev.mau.assistant.mcp.McpRegistry
import dev.mau.assistant.ui.components.AppPicker
import dev.mau.assistant.ui.components.ChoiceDialog
import dev.mau.assistant.ui.components.Divider
import dev.mau.assistant.ui.components.Group
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.NavIcons
import dev.mau.assistant.ui.components.SectionHeader
import dev.mau.assistant.ui.components.SettingRow
import dev.mau.assistant.ui.components.SwitchRow
import dev.mau.assistant.ui.components.TextDialog
import dev.mau.assistant.ui.components.appLabel
import dev.mau.assistant.ui.components.listenerOn
import kotlinx.coroutines.launch

private val AUTOPILOT_OPTIONS = listOf(
    Triple("off", "Off", "${Brand.name} only suggests replies; you tap to send." as String?),
    Triple("contacts", "Known contacts", "Replies on its own to people in your contacts." as String?),
    Triple("everyone", "Everyone", "Replies to anyone who messages you one-to-one (never groups)." as String?),
)

private fun autopilotLabel(v: String) = AUTOPILOT_OPTIONS.firstOrNull { it.first == v }?.second ?: v

private fun appsSummary(ctx: android.content.Context, pkgs: Set<String>, empty: String): String {
    if (pkgs.isEmpty()) return empty
    val labels = pkgs.mapNotNull { appLabel(ctx, it) }.sorted()
    val missing = pkgs.size - labels.size
    val shown = labels.take(4).joinToString(", ")
    val more = labels.size - 4
    return buildString {
        append("${pkgs.size} app${if (pkgs.size == 1) "" else "s"}")
        if (shown.isNotEmpty()) append(": ").append(shown)
        if (more > 0) append(" +$more more")
        if (missing > 0) append(if (shown.isNotEmpty()) " (+$missing not installed)" else " ($missing not installed)")
    }
}

private fun usd(v: Float) = "$" + "%.2f".format(v)

@Composable
fun SettingsScreen(onOpenMemory: () -> Unit, onOpenSetup: () -> Unit) {
    val ctx = LocalContext.current
    val app = MauApp.get(ctx)
    val p = app.prefs
    val db = app.db
    val scope = rememberCoroutineScope()

    // Mirrors of prefs so the UI recomposes; every change is written to prefs immediately.
    var paused by remember { mutableStateOf(p.paused) }
    var keySet by remember { mutableStateOf(p.openAiKey) }
    var model by remember { mutableStateOf(p.model) }
    var effort by remember { mutableStateOf(p.reasoningEffort) }
    var askHard by remember { mutableStateOf(p.askModelForHard) }
    var owner by remember { mutableStateOf(p.ownerName) }
    var inboxOn by remember { mutableStateOf(p.inboxEnabled) }
    var watched by remember { mutableStateOf(p.watchedSet()) }
    var autopilot by remember { mutableStateOf(p.autopilot) }
    var signAuto by remember { mutableStateOf(p.signAutoReplies) }
    var autoSend by remember { mutableStateOf(p.autoSendMessages) }
    var ringUrgent by remember { mutableStateOf(p.ringUrgent) }
    var perRun by remember { mutableStateOf(p.perRunUsd) }
    var daily by remember { mutableStateOf(p.dailyUsd) }
    var steps by remember { mutableStateOf(p.maxSteps) }
    var vision by remember { mutableStateOf(p.vision) }
    var voice by remember { mutableStateOf(p.voiceReplies) }
    var blocked by remember { mutableStateOf(p.blockedSet()) }

    var tick by remember { mutableIntStateOf(0) }
    val servers = remember(tick) { db.mcpServers() }
    val memCount = remember(tick) { db.memories().size }
    var mcpResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    var dialog by remember { mutableStateOf<String?>(null) }
    var showAddMcp by remember { mutableStateOf(false) }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }

    fun runTest(url: String, token: String) {
        testing = true; mcpResult = "Testing…"
        scope.launch { mcpResult = runCatching { McpRegistry.test(url, token) }.getOrElse { "Failed: ${it.message}" }; testing = false }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // ------------------------------------------------------------ Pause
        item {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = MaterialTheme.shapes.large,
                color = if (paused) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MauIcons.Pause, null, tint = if (paused) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(if (paused) "${Brand.name} is paused" else "Pause ${Brand.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (paused) "Nothing runs, including schedules and auto-replies, until you turn this off."
                            else "Kill switch: stops the current task and blocks all new and scheduled tasks.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(paused, { on ->
                        paused = on; p.paused = on
                        if (on) AgentBus.stopAll("Paused from Settings")
                    })
                }
            }
        }

        // ------------------------------------------------------------ Assistant
        item {
            SectionHeader("Assistant")
            Group {
                SettingRow(
                    "OpenAI API key",
                    if (keySet.isNotBlank()) "Saved (…${keySet.takeLast(4)}) · encrypted with Android Keystore" else "Not set · tap to add",
                    MauIcons.Key, onClick = { dialog = "key" },
                )
                Divider()
                SettingRow("Default model", Models.info(model)?.let { "${it.label} · ${it.blurb}" } ?: model, MauIcons.Sparkle, onClick = { dialog = "model" })
                Divider()
                SettingRow("Reasoning effort", Models.effortLabel(effort), Icons.Filled.Refresh, onClick = { dialog = "effort" })
                Divider()
                SwitchRow(
                    "Offer a stronger model for challenging tasks",
                    "${Brand.name} asks before starting tasks like research or comparisons.",
                    MauIcons.Bolt, askHard,
                ) { askHard = it; p.askModelForHard = it }
                Divider()
                SettingRow("Assistant name", "${Brand.name} · what your assistant calls itself", MauIcons.Sparkle, onClick = { dialog = "assistantName" })
                Divider()
                SettingRow("Your name", owner.ifBlank { "Not set · used when ${Brand.name} writes for you" }, Icons.Filled.Person, onClick = { dialog = "owner" })
            }
        }

        // ------------------------------------------------------------ Smart inbox
        item {
            SectionHeader("Smart inbox")
            Group {
                SwitchRow(
                    "Watch notifications", "Read notifications from chosen apps, flag what matters and draft replies.",
                    MauIcons.Inbox, inboxOn,
                ) { inboxOn = it; p.inboxEnabled = it }
                Divider()
                SettingRow("Apps to watch", appsSummary(ctx, watched, "No apps selected"), MauIcons.Apps, onClick = { dialog = "watched" })
                Divider()
                SettingRow(
                    "Reply on its own", autopilotLabel(autopilot) + if (autopilot != "off") " · max 1 per person per 10 min, ${p.autopilotDailyCap}/day" else "",
                    Icons.Filled.Notifications, onClick = { dialog = "autopilot" },
                )
                if (autopilot != "off") {
                    Divider()
                    SwitchRow("Sign auto-replies", "Adds \"— ${Brand.name} 🤖\" so people know an assistant wrote it.", Icons.Filled.Edit, signAuto) {
                        signAuto = it; p.signAutoReplies = it
                    }
                }
                Divider()
                SwitchRow(
                    "Send messages without asking", "When you ask ${Brand.name} to message or reply to someone. Payments still ask.",
                    NavIcons.Send, autoSend,
                ) { autoSend = it; p.autoSendMessages = it }
                Divider()
                SwitchRow("Ring for urgent messages", "Ring the phone, not just notify, when ${Brand.name} rates a message urgent.", NavIcons.Notifications, ringUrgent) {
                    ringUrgent = it; p.ringUrgent = it
                }
                Divider()
                SettingRow(
                    "Your privacy",
                    "Security codes (OTPs) and never-touch apps are never sent to the AI. Auto-replies skip groups, codes and promos.",
                    Icons.Filled.Lock,
                )
            }
        }

        // ------------------------------------------------------------ Safety & limits
        item {
            SectionHeader("Safety & limits")
            Group {
                SettingRow("Budget per task", usd(perRun), MauIcons.Wallet, onClick = { dialog = "perRun" })
                Divider()
                SettingRow("Budget per day", usd(daily), MauIcons.Wallet, onClick = { dialog = "daily" })
                Divider()
                SettingRow("Max steps per task", "$steps steps", MauIcons.Touch, onClick = { dialog = "steps" })
                Divider()
                SwitchRow("Screenshots", "Better accuracy, uses more tokens.", Icons.Filled.Face, vision) { vision = it; p.vision = it }
                Divider()
                SwitchRow("Speak replies", "Read replies and questions aloud.", MauIcons.Mic, voice) { voice = it; p.voiceReplies = it }
                Divider()
                SettingRow(
                    "Never-touch apps", appsSummary(ctx, blocked, "None") + " · ${Brand.name} refuses to operate these",
                    MauIcons.Shield, onClick = { dialog = "blocked" },
                )
            }
        }

        // ------------------------------------------------------------ MCP
        item {
            SectionHeader("Tools (MCP)")
            Group {
                SettingRow(
                    "External tool servers",
                    "Every call asks your approval unless the server is trusted and the tool is read-only.",
                    MauIcons.Extension,
                )
                servers.forEach { s ->
                    Divider()
                    SettingRow(
                        s.name + if (s.trusted) " · trusted" else "", s.url, null,
                        trailing = { Switch(s.enabled, { on -> db.setMcpEnabled(s.id, on); tick++ }) },
                    )
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { db.setMcpTrusted(s.id, !s.trusted); tick++ }) { Text(if (s.trusted) "Untrust" else "Trust") }
                        TextButton(onClick = { runTest(s.url, s.token) }, enabled = !testing) { Text("Test") }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { confirmDeleteId = s.id }) { Icon(Icons.Filled.Delete, "Delete ${s.name}", tint = MaterialTheme.colorScheme.error) }
                    }
                }
                if (mcpResult.isNotBlank()) {
                    Divider()
                    SettingRow("Test result", mcpResult, Icons.Filled.Info)
                }
                Divider()
                SettingRow("Add server", "Streamable HTTP endpoint", Icons.Filled.Add, onClick = { showAddMcp = true })
            }
        }

        // ------------------------------------------------------------ Memory
        item {
            SectionHeader("Memory")
            Group {
                SettingRow(
                    "Memories", if (memCount == 0) "Nothing remembered yet" else "$memCount thing${if (memCount == 1) "" else "s"} ${Brand.name} remembers · stored on this phone",
                    MauIcons.Bulb, onClick = onOpenMemory,
                )
            }
        }

        // ------------------------------------------------------------ Phone integration
        item {
            SectionHeader("Phone integration")
            val listenerEnabled = listenerOn(ctx)
            Group {
                SettingRow("Accessibility", "Lets ${Brand.name} operate other apps for you", MauIcons.Touch,
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
                Divider()
                SettingRow("Default digital assistant", "Set ${Brand.name} as the assistant (power button / gesture)", Icons.Filled.Settings,
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) })
                Divider()
                SettingRow("Notification access", if (listenerEnabled) "On" else "Off · needed for the smart inbox", Icons.Filled.Notifications,
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) })
                Divider()
                SettingRow("App info", "Permissions and restricted settings for sideloaded apps", Icons.Filled.Info,
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) })
                Divider()
                SettingRow("Quick Settings tile", "Add the \"Ask ${Brand.name}\" tile for one-tap voice.", MauIcons.Mic)
            }
        }

        // ------------------------------------------------------------ About
        item {
            SectionHeader("About")
            val version = remember {
                runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "unknown"
            }
            Group {
                SettingRow("${Brand.name}", "Version $version · Sideload-only build", Icons.Filled.Info)
                Divider()
                SettingRow("Re-run setup", "Walk through permissions and API key again", Icons.Filled.Refresh, onClick = onOpenSetup)
                Divider()
                SettingRow("Delete all memories", "Permanently erases everything ${Brand.name} remembers", Icons.Filled.Warning, onClick = { dialog = "wipe" })
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    // ================================================================ dialogs
    when (dialog) {
        "key" -> TextDialog("OpenAI API key", "", "Paste a new key (write-only)", password = true, onDismiss = { dialog = null }) { v ->
            if (v.isNotBlank()) { p.openAiKey = v; keySet = p.openAiKey }
            dialog = null
        }
        "model" -> ChoiceDialog(
            "Default model",
            Models.CHAT.map { Triple<String, String, String?>(it.id, it.label, it.blurb) },
            model, onDismiss = { dialog = null },
        ) { model = it; p.model = it; dialog = null }
        "effort" -> ChoiceDialog(
            "Reasoning effort",
            Models.EFFORTS.map { Triple<String, String, String?>(it.first, it.second, null) },
            effort, onDismiss = { dialog = null },
        ) { effort = it; p.reasoningEffort = it; dialog = null }
        "assistantName" -> TextDialog("Assistant name", Brand.name, "e.g. Jarvis, Nova, Max", onDismiss = { dialog = null }) { v ->
            p.assistantName = v; dialog = null
        }
        "owner" -> TextDialog("Your name", owner, "Used when ${Brand.name} writes for you", onDismiss = { dialog = null }) { v ->
            owner = v.trim(); p.ownerName = owner; dialog = null
        }
        "watched" -> AppPicker(watched, "Apps ${Brand.name} may read notifications from", onDismiss = { dialog = null }) {
            watched = it; p.watchedApps = it.joinToString(","); dialog = null
        }
        "blocked" -> AppPicker(blocked, "Never-touch apps", onDismiss = { dialog = null }) {
            blocked = it; p.blockedPackages = it.joinToString(","); dialog = null
        }
        "autopilot" -> ChoiceDialog("Reply to messages on its own", AUTOPILOT_OPTIONS, autopilot, onDismiss = { dialog = null }) {
            autopilot = it; p.autopilot = it; dialog = null
        }
        "perRun" -> TextDialog("Budget per task", "%.2f".format(perRun), "US dollars", onDismiss = { dialog = null }) { v ->
            v.trim().toFloatOrNull()?.takeIf { it > 0f }?.let { perRun = it; p.perRunUsd = it }; dialog = null
        }
        "daily" -> TextDialog("Budget per day", "%.2f".format(daily), "US dollars", onDismiss = { dialog = null }) { v ->
            v.trim().toFloatOrNull()?.takeIf { it > 0f }?.let { daily = it; p.dailyUsd = it }; dialog = null
        }
        "steps" -> TextDialog("Max steps per task", steps.toString(), "5 to 80", onDismiss = { dialog = null }) { v ->
            v.trim().toIntOrNull()?.let { val c = it.coerceIn(5, 80); steps = c; p.maxSteps = c }; dialog = null
        }
        "wipe" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete all memories?") },
            text = { Text("Everything ${Brand.name} remembers about you will be erased from this phone. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    db.memories().forEach { db.deleteMemory(it.id) }; tick++; dialog = null
                }) { Text("Delete all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }

    confirmDeleteId?.let { id ->
        val name = servers.firstOrNull { it.id == id }?.name ?: "server"
        AlertDialog(
            onDismissRequest = { confirmDeleteId = null },
            title = { Text("Remove $name?") },
            text = { Text("${Brand.name} will no longer be able to use this server's tools.") },
            confirmButton = { TextButton(onClick = { db.deleteMcp(id); confirmDeleteId = null; tick++ }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDeleteId = null }) { Text("Cancel") } },
        )
    }

    if (showAddMcp) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var token by remember { mutableStateOf("") }
        var trusted by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddMcp = false },
            title = { Text("Add MCP server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Server name") }, singleLine = true)
                    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("URL (https://…/mcp)") }, singleLine = true)
                    OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Bearer token (optional)") },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Trusted")
                            Text("Read-only tools run without asking", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(trusted, { trusted = it })
                    }
                    if (mcpResult.isNotBlank()) Text(mcpResult, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { runTest(url.trim(), token.trim()) }, enabled = url.isNotBlank() && !testing) { Text("Test connection") }
                }
            },
            confirmButton = {
                Button(onClick = {
                    db.addMcp(name.trim().ifBlank { "server" }, url.trim(), token.trim(), trusted)
                    showAddMcp = false; tick++
                }, enabled = url.trim().startsWith("http")) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddMcp = false }) { Text("Cancel") } },
        )
    }
}
