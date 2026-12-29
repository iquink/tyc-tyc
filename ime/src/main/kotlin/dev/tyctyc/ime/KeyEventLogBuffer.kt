package dev.tyctyc.ime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class KeyEventLogEntry(
    val timestampMs: Long,
    val source: String,
    val action: String,
    val keyName: String,
    val rawKeyCode: Int,
    val modifiersSummary: String,
    val outcome: String,
)

/**
 * In-memory ring buffer of recent KeyEvents for the `:app` sandbox UI (reduces need for adb logcat).
 *
 * Hard security rule (AGENTS.md):
 * Whenever [isSensitive] is true (password field or FLAG_SECURE), logging is strictly skipped.
 */
object KeyEventLogBuffer {

    private const val MAX_ENTRIES = 60
    private val lock = Any()
    private val ring = ArrayDeque<KeyEventLogEntry>(MAX_ENTRIES)

    private val _entries = MutableStateFlow<List<KeyEventLogEntry>>(emptyList())
    val entries: StateFlow<List<KeyEventLogEntry>> = _entries.asStateFlow()

    fun record(entry: KeyEventLogEntry, isSensitive: Boolean) {
        if (isSensitive) return
        synchronized(lock) {
            if (ring.size >= MAX_ENTRIES) {
                ring.removeLast()
            }
            ring.addFirst(entry)
            _entries.value = ring.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
            _entries.value = emptyList()
        }
    }
}
