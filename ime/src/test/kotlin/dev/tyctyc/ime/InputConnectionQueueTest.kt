package dev.tyctyc.ime

import android.text.InputType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class InputConnectionQueueTest {

    private class FakeInputConnectionPort(
        initialText: String = "",
    ) : InputConnectionPort {
        val log = mutableListOf<String>()
        val buffer = StringBuilder(initialText)
        var selectedText: String? = null
        var extractedReadCount = 0

        override fun beginBatchEdit(): Boolean {
            log += "beginBatchEdit"
            return true
        }

        override fun endBatchEdit(): Boolean {
            log += "endBatchEdit"
            return true
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            log += "commitText($text)"
            if (!selectedText.isNullOrEmpty()) {
                selectedText = null
            }
            buffer.append(text)
            return true
        }

        override fun finishComposingText(): Boolean {
            log += "finishComposingText"
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            log += "deleteSurroundingText($beforeLength,$afterLength)"
            val removeCount = beforeLength.coerceAtMost(buffer.length)
            buffer.delete(buffer.length - removeCount, buffer.length)
            return true
        }

        override fun getSelectedText(flags: Int): CharSequence? = selectedText

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
            val start = (buffer.length - n).coerceAtLeast(0)
            return buffer.substring(start)
        }

        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""

        override fun getExtractedTextText(): String {
            extractedReadCount += 1
            return buffer.toString()
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            log += "performEditorAction($editorAction)"
            return true
        }
    }

    @BeforeEach
    fun clearLogs() {
        KeyEventLogBuffer.clear()
    }

    @Test
    fun `serializes operations in FIFO order and deletes full UTF-16 surrogate pairs`() {
        val port = FakeInputConnectionPort()
        val queue = InputConnectionQueue(
            connectionProvider = { port },
            scheduler = QueueScheduler { it() },
        )

        // Supplementary code point U+1F680 (2 UTF-16 code units: high + low surrogate)
        val rocket = String(Character.toChars(0x1F680))
        queue.commitText("a")
        queue.commitText(rocket)
        queue.deleteBackward()

        assertEquals("a", port.buffer.toString())
        assertTrue(port.log.contains("deleteSurroundingText(2,0)"))
        assertTrue(port.log.contains("finishComposingText"))
    }

    @Test
    fun `safeTrimTail never leaves an orphaned low surrogate`() {
        val pair = String(Character.toChars(0x1F680)) // length 2 in UTF-16
        val text = "ab$pair" // length 4: 'a', 'b', high, low
        // Taking last 3 units starts at 'b' -> valid
        assertEquals("b$pair", Utf16TextUtils.safeTrimTail(text, 3))
        // Taking last 1 unit would hit low surrogate -> skipped -> empty string
        assertEquals("", Utf16TextUtils.safeTrimTail(text, 1))
    }

    @Test
    fun `readFieldPreviewBestEffort does not read InputConnection when sensitive`() {
        val port = FakeInputConnectionPort("super-secret-password")
        val queue = InputConnectionQueue(
            connectionProvider = { port },
            scheduler = QueueScheduler { it() },
        )

        var received: String? = "sentinel"
        queue.readFieldPreviewBestEffort(maxCodeUnits = 50, isSensitive = true) { received = it }

        assertNull(received)
        assertEquals(0, port.extractedReadCount)
    }

    @Test
    fun `KeyEventLogBuffer hard-drops events when sensitive is true`() {
        val entry = KeyEventLogEntry(
            timestampMs = 1L,
            source = "IME",
            action = "DOWN",
            keyName = "A",
            rawKeyCode = 29,
            modifiersSummary = "-",
            outcome = "Commit('a')",
        )
        KeyEventLogBuffer.record(entry, isSensitive = true)
        assertTrue(KeyEventLogBuffer.entries.value.isEmpty())

        KeyEventLogBuffer.record(entry, isSensitive = false)
        assertEquals(1, KeyEventLogBuffer.entries.value.size)
    }

    @Test
    fun `SecurityPolicy detects all Android password inputType variations`() {
        assertTrue(
            SecurityPolicy.isPasswordInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
        )
        assertTrue(
            SecurityPolicy.isPasswordInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            ),
        )
        assertTrue(
            SecurityPolicy.isPasswordInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            ),
        )
        assertTrue(
            SecurityPolicy.isPasswordInputType(
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            ),
        )
        assertFalse(
            SecurityPolicy.isPasswordInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL,
            ),
        )
    }
}
