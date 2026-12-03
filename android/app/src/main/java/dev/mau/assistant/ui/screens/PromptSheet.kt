@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.NavIcons
import dev.mau.assistant.ui.components.granted
import dev.mau.assistant.voice.Voice

/** Mau's questions and approval requests, shown as a bottom sheet. Swiping away = skip/decline (never approve). */
@Composable
fun PromptSheet() {
    val p by AgentBus.prompt.collectAsState()
    val prompt = p ?: return
    val ctx = LocalContext.current
    var reply by remember(prompt.id) { mutableStateOf("") }
    var listening by remember(prompt.id) { mutableStateOf(false) }
    val confirm = prompt.kind == "confirm"
    ModalBottomSheet(onDismissRequest = { AgentBus.answer(prompt.id, null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(if (confirm) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center) {
                    Icon(if (confirm) MauIcons.Shield else MauIcons.Sparkle, null,
                        tint = if (confirm) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(12.dp))
                Text(if (confirm) "Approve this action?" else "${Brand.name} needs your input", style = MaterialTheme.typography.titleLarge)
            }
            Text(prompt.text, style = MaterialTheme.typography.bodyLarge)
            if (confirm) {
                Button(onClick = { AgentBus.answer(prompt.id, "yes") }, Modifier.fillMaxWidth().height(52.dp)) { Text("Approve") }
                OutlinedButton(onClick = { AgentBus.answer(prompt.id, null) }, Modifier.fillMaxWidth().height(48.dp)) { Text("Decline") }
                Text("If you don't answer, ${Brand.name} treats it as declined.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                prompt.options.forEach { o -> OutlinedButton(onClick = { AgentBus.answer(prompt.id, o) }, Modifier.fillMaxWidth()) { Text(o) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(reply, { reply = it }, Modifier.weight(1f), placeholder = { Text(if (listening) "Listening…" else "Type or speak your answer") }, maxLines = 4)
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = {
                        if (granted(ctx, Manifest.permission.RECORD_AUDIO)) {
                            listening = true
                            Voice.listen(ctx, onPartial = { reply = it }) { heard -> listening = false; if (!heard.isNullOrBlank()) AgentBus.answer(prompt.id, heard) }
                        }
                    }) { Icon(MauIcons.Mic, "Answer by voice") }
                }
                Row {
                    TextButton(onClick = { AgentBus.answer(prompt.id, null) }) { Text("Skip") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { AgentBus.answer(prompt.id, reply) }, enabled = reply.isNotBlank()) {
                        Icon(NavIcons.Send, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Send")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
