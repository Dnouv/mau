package dev.mau.assistant.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The assistant's user-chosen display name (default "Mau"). Snapshot state, so the UI updates as soon as it's renamed. */
object Brand {
    var name: String by mutableStateOf("Mau")
}
