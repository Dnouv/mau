package dev.mau.assistant.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.mau.assistant.core.Models
import dev.mau.assistant.ui.theme.MauColors

// ------------------------------------------------------------------ helpers
fun appLabel(ctx: Context, pkg: String): String? = runCatching {
    val pm = ctx.packageManager; pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrNull()

fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
fun listenerOn(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
val CALL_PERMS = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)

fun ago(t: Long): String = DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** Icon for each agent tool, used in the live timeline and Activity. */
fun toolIcon(tool: String): ImageVector = when (tool) {
    "tap", "tap_point", "long_press" -> MauIcons.Touch
    "type_text" -> Icons.Filled.Edit
    "scroll", "wait", "observe" -> Icons.Filled.Refresh
    "open_app", "open_url", "press_key" -> MauIcons.Apps
    "set_alarm", "set_timer", "schedule_task", "list_schedules", "cancel_schedule" -> MauIcons.Clock
    "ask_user", "request_confirmation" -> Icons.Filled.Person
    "remember", "recall", "forget" -> MauIcons.Bulb
    "check_notifications", "reply_to_message", "wait_for_reply" -> MauIcons.Inbox
    "create_rule", "list_rules", "delete_rule" -> MauIcons.Bolt
    "make_call" -> Icons.Filled.Call
    "compare_prices", "report_quotes", "report_cart" -> Icons.Filled.ShoppingCart
    "finish" -> Icons.Filled.CheckCircle
    else -> if (tool.startsWith("mcp_")) MauIcons.Extension else Icons.Filled.Build
}

// ------------------------------------------------------------------ building blocks
@Composable
fun Avatar(name: String, size: Int = 40) {
    val palette = listOf(Color(0xFF0F766E), Color(0xFF7C3AED), Color(0xFFDB2777), Color(0xFF2563EB), Color(0xFFEA580C), Color(0xFF059669))
    val c = palette[(name.hashCode() and 0x7fffffff) % palette.size]
    val initial = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    Box(Modifier.size(size.dp).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
        Text(initial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size * 0.42).sp)
    }
}

@Composable
fun Pill(text: String, color: Color, onColor: Color = Color.White, icon: ImageVector? = null) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(12.dp), tint = onColor); Spacer(Modifier.width(3.dp)) }
        Text(text, color = onColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun ImportancePill(importance: String) = when (importance) {
    "urgent" -> Pill("Urgent", MauColors.Urgent, icon = Icons.Filled.Warning)
    "high" -> Pill("Important", MauColors.High, Color(0xFF1F1300))
    "low" -> Pill("Low", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    "normal" -> Pill("Normal", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    else -> Pill("New", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
}

@Composable
fun StatusIcon(status: String, size: Int = 36) {
    val (bg, fg, icon) = when (status) {
        "success" -> Triple(MauColors.Success.copy(alpha = 0.15f), MauColors.Success, Icons.Filled.Check)
        "answered" -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, MauIcons.Sparkle)
        "failed" -> Triple(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.error, Icons.Filled.Warning)
        "stopped" -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, MauIcons.Stop)
        "needs_user" -> Triple(MauColors.High.copy(alpha = 0.18f), MauColors.High, Icons.Filled.Person)
        "running" -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, Icons.Filled.Refresh)
        else -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, Icons.Filled.Info)
    }
    Box(Modifier.size(size.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size((size * 0.55).dp), tint = fg)
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            letterSpacing = 1.sp, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** A tappable settings row (title, subtitle, leading icon, trailing slot). */
@Composable
fun SettingRow(title: String, subtitle: String? = null, icon: ImageVector? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
        leadingContent = icon?.let { { Icon(it, null, tint = MaterialTheme.colorScheme.primary) } },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, icon: ImageVector? = null, checked: Boolean, onChange: (Boolean) -> Unit) =
    SettingRow(title, subtitle, icon, onClick = { onChange(!checked) }) { Switch(checked, onChange) }

@Composable
fun Group(content: @Composable () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp,
        shadowElevation = 0.dp, modifier = Modifier.fillMaxWidth()) { Column { content() } }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

/** A radio-list picker dialog (cleaner than dropdowns for important choices). */
@Composable
fun <T> ChoiceDialog(title: String, options: List<Triple<T, String, String?>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options) { (v, label, sub) ->
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onPick(v) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(v == selected, { onPick(v) })
                        Column { Text(label, fontWeight = FontWeight.Medium); sub?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
fun TextDialog(title: String, initial: String, label: String, password: Boolean = false, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(v, { v = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = !password || true,
                visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        },
        confirmButton = { Button(onClick = { onSave(v) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Searchable installed-app picker (labels, not package names). */
@Composable
fun AppPicker(selected: Set<String>, title: String, onDismiss: () -> Unit, onDone: (Set<String>) -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }
    var sel by remember { mutableStateOf(selected) }
    var q by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search apps") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) })
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(380.dp)) {
                    items(apps.filter { q.isBlank() || it.second.contains(q, true) }, key = { it.first }) { (pkg, label) ->
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { sel = if (pkg in sel) sel - pkg else sel + pkg },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(pkg in sel, { on -> sel = if (on) sel + pkg else sel - pkg })
                            Avatar(label, 28); Spacer(Modifier.width(10.dp)); Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onDone(sel) }) { Text("Done (${sel.size})") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Per-task model chip (sits in the composer). */
@Composable
fun ModelChip(model: String, effort: String, isOverride: Boolean, onPick: (String?, String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Surface(onClick = { open = true }, shape = RoundedCornerShape(50),
        color = if (isOverride) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MauIcons.Sparkle, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(4.dp))
            Text(Models.label(model) + if (effort.isNotBlank()) " · $effort" else "", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp))
        }
    }
    if (open) {
        val opts = Models.CHAT.map { Triple<String?, String, String?>(it.id, it.label, it.blurb) } + Triple(null, "Use default", "From Settings")
        ChoiceDialog("Model for the next task", opts, if (isOverride) model else null, onDismiss = { open = false }) { id -> onPick(id, effort.ifBlank { null }); open = false }
    }
}

/** Bottom-nav and screen icons in one place. */
object NavIcons {
    val Home = Icons.Filled.Home
    val Inbox = MauIcons.Inbox
    val Automations = MauIcons.Bolt
    val Activity = MauIcons.History
    val Settings = androidx.compose.material.icons.Icons.Filled.Settings
    val Back = Icons.AutoMirrored.Filled.ArrowBack
    val Send = Icons.AutoMirrored.Filled.Send
    val Notifications = Icons.Filled.Notifications
    val Email = Icons.Filled.Email
    val Schedule = Icons.Filled.DateRange
    val List = Icons.AutoMirrored.Filled.List
}

@Composable
fun Divider() = HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

/** A small inline empty state for a section inside a longer list. */
@Composable
fun CompactEmpty(icon: ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
