@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.mau.assistant.call.Contacts
import dev.mau.assistant.core.InboxItem
import dev.mau.assistant.inbox.Replies
import dev.mau.assistant.ui.components.Avatar
import dev.mau.assistant.ui.components.EmptyState
import dev.mau.assistant.ui.components.ImportancePill
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.NavIcons
import dev.mau.assistant.ui.components.Pill
import dev.mau.assistant.ui.components.ago
import dev.mau.assistant.ui.components.appLabel
import dev.mau.assistant.ui.components.listenerOn

@Composable
fun InboxScreen(refresh: Int) {
    val ctx = LocalContext.current
    val app = MauApp.get(ctx)
    var tick by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf("important") }
    var open by remember { mutableStateOf<InboxItem?>(null) }
    val all = remember(tick, refresh) { app.db.inbox(System.currentTimeMillis() - 72 * 3600_000L, 400).filter { it.sender != "You" } }
    val items = when (filter) {
        "important" -> all.filter { it.importance in setOf("urgent", "high") && it.status != "dismissed" }
        "auto" -> all.filter { it.status == "auto-replied" }
        else -> all
    }
    val access = listenerOn(ctx)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("${Brand.name} reads notifications from ${app.prefs.watchedSet().count { appLabel(ctx, it) != null }} apps you chose, flags what matters, " +
                if (app.prefs.autopilot != "off") "and replies to ${if (app.prefs.autopilot == "contacts") "your contacts" else "people"} on its own." else "and drafts replies.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!access && !dev.mau.assistant.BuildConfig.DEMO) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Notification access is off", style = MaterialTheme.typography.titleSmall)
                        Text("${Brand.name} can't see new messages until you allow it.", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Allow") }
                }
            }
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val counts = mapOf("important" to all.count { it.importance in setOf("urgent", "high") && it.status != "dismissed" },
                    "all" to all.size, "auto" to all.count { it.status == "auto-replied" })
                items(listOf("important" to "Important", "all" to "All", "auto" to "Auto-replied")) { (k, l) ->
                    FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text("$l · ${counts[k]}") })
                }
            }
        }
        if (items.isEmpty()) item {
            EmptyState(MauIcons.Inbox, if (filter == "important") "You're all caught up" else "No messages yet",
                if (access) "Important messages and ${Brand.name}'s replies will show up here." else "Allow notification access to get started.")
        }
        items(items, key = { it.id }) { m -> InboxRow(m) { open = m } }
        item { Spacer(Modifier.height(24.dp)) }
    }

    open?.let { m -> InboxSheet(m, onClose = { open = null; tick++ }) }
}

@Composable
private fun InboxRow(m: InboxItem, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Avatar(m.sender)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.sender, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(ago(m.time), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(m.app, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(if (m.sensitive) "Security code (hidden from AI)" else m.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ImportancePill(m.importance)
                    when (m.status) {
                        "auto-replied" -> Pill("${Brand.name} replied", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, MauIcons.Sparkle)
                        "replied" -> Pill("Replied", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Icons.Filled.Check)
                        "dismissed" -> Pill("Dismissed", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxSheet(m: InboxItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val db = MauApp.get(ctx).db
    var reply by remember(m.id) { mutableStateOf(m.suggestedReply) }
    var note by remember { mutableStateOf("") }
    val canSend = Replies.canReply(m.id) || dev.mau.assistant.BuildConfig.DEMO
    val contact = remember(m.sender) { Contacts.find(ctx, Contacts.nameFrom(m.sender)).firstOrNull() }
    androidx.compose.runtime.LaunchedEffect(m.id) {
        if (m.status == "new" || m.status == "notified") { db.setInboxStatus(m.id, "seen"); dev.mau.assistant.control.Notifications.cancelImportant(ctx, m.id) }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(m.sender, 48); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.sender, style = MaterialTheme.typography.titleLarge)
                    Text("${m.app} · ${ago(m.time)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
                ImportancePill(m.importance)
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(if (m.sensitive) "Security code - hidden from AI." else m.text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyLarge)
            }
            if (m.reason.isNotBlank() && !m.sensitive) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(MauIcons.Sparkle, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp))
                Text(m.reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!m.sensitive && m.status != "auto-replied" && m.status != "replied") {
                OutlinedTextField(reply, { reply = it }, Modifier.fillMaxWidth(), label = { Text("Reply") }, minLines = 2,
                    supportingText = { Text(if (canSend) "Sent through ${m.app}'s notification - no need to open the app." else "This notification is gone - open ${m.app} to reply.") })
                Button(onClick = { note = if (Replies.send(ctx, m.id, reply)) "Sent ✓" else "Couldn't send - open ${m.app}"; if (note.startsWith("Sent")) onClose() },
                    enabled = canSend && reply.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Icon(NavIcons.Send, null); Spacer(Modifier.width(8.dp)); Text("Send reply")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                contact?.let { c ->
                    OutlinedButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.number, null))) }, Modifier.weight(1f)) {
                        Icon(Icons.Filled.Call, null); Spacer(Modifier.width(6.dp)); Text("Call back")
                    }
                }
                OutlinedButton(onClick = { ctx.packageManager.getLaunchIntentForPackage(m.pkg)?.let { ctx.startActivity(it) } }, Modifier.weight(1f)) { Text("Open ${m.app}") }
            }
            TextButton(onClick = { db.setInboxStatus(m.id, "dismissed"); onClose() }, modifier = Modifier.align(Alignment.End)) { Text("Dismiss") }
            if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
    }
}
