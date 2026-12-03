package dev.mau.assistant.ui.screens

import dev.mau.assistant.core.Brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.mau.assistant.MauApp
import dev.mau.assistant.ui.components.EmptyState
import dev.mau.assistant.ui.components.MauIcons
import dev.mau.assistant.ui.components.ago

@Composable
fun MemoryScreen() {
    val ctx = LocalContext.current
    val db = MauApp.get(ctx).db
    var tick by remember { mutableIntStateOf(0) }
    val all = remember(tick) { db.memories() }
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    val shown = remember(all, query) { if (query.isBlank()) all else all.filter { it.text.contains(query.trim(), ignoreCase = true) } }

    fun add() {
        if (draft.isBlank()) return
        db.addMemory(draft.trim(), source = "user"); draft = ""; tick++
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text(
                "What ${Brand.name} knows about you. Memories live only on this phone and are never uploaded. ${Brand.name} adds facts you tell it; you can add or delete anything.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    draft, { draft = it }, Modifier.weight(1f),
                    placeholder = { Text("Add a memory, e.g. My usual coffee is an oat flat white") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    maxLines = 3,
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { add() }, enabled = draft.isNotBlank()) {
                    Icon(Icons.Filled.Add, null); Text("Add")
                }
            }
        }
        if (all.isNotEmpty()) item {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(),
                placeholder = { Text("Search memories") }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
            )
        }
        if (all.isEmpty()) item {
            EmptyState(MauIcons.Bulb, "No memories yet", "Tell ${Brand.name} things like \"remember my home address\", or add one above. They stay on this phone.")
        } else if (shown.isEmpty()) item {
            Text("No memories match \"$query\".", Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(shown, key = { it.id }) { m ->
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.text, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Added by ${if (m.source == "user") "you" else "Mau"} · ${ago(m.created)}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { db.deleteMemory(m.id); tick++ }) {
                        Icon(Icons.Filled.Delete, "Delete memory", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
