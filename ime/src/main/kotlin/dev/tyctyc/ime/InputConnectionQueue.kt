package dev.tyctyc.ime

import android.os.Handler
import android.os.Looper
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/**
 * Minimal testable port over Android [InputConnection].
 */
interface InputConnectionPort {
    fun beginBatchEdit(): Boolean
    fun endBatchEdit(): Boolean
    fun commitText(text: CharSequence, newCursorPosition: Int): Boolean
    fun finishComposingText(): Boolean
    fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean
    fun getSelectedText(flags: Int): CharSequence?
    fun getTextBeforeCursor(n: Int, flags: Int): CharSequence?
    fun getTextAfterCursor(n: Int, flags: Int): CharSequence?
    fun getExtractedTextText(): String?
    fun performEditorAction(editorAction: Int): Boolean
}

class AndroidInputConnectionPort(
    private val ic: InputConnection,
) : InputConnectionPort {
    override fun beginBatchEdit(): Boolean = ic.beginBatchEdit()
    override fun endBatchEdit(): Boolean = ic.endBatchEdit()
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean =
        ic.commitText(text, newCursorPosition)

    override fun finishComposingText(): Boolean = ic.finishComposingText()
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        ic.deleteSurroundingText(beforeLength, afterLength)

    override fun getSelectedText(flags: Int): CharSequence? = ic.getSelectedText(flags)
    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = ic.getTextBeforeCursor(n, flags)
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = ic.getTextAfterCursor(n, flags)
    override fun getExtractedTextText(): String? {
        val req = ExtractedTextRequest().apply {
            hintMaxChars = 256
            hintMaxLines = 3
        }
        return ic.getExtractedText(req, 0)?.text?.toString()
    }

    override fun performEditorAction(editorAction: Int): Boolean = ic.performEditorAction(editorAction)
}

fun interface QueueScheduler {
    fun post(block: () -> Unit)
}

class MainThreadQueueScheduler : QueueScheduler {
    private val handler = Handler(Looper.getMainLooper())
    override fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post(block)
        }
    }
}

/**
 * Serializes all [InputConnection] operations in strict FIFO order with composing awareness
 * and UTF-16 surrogate-safe deletion.
 *
 * ANTI-REGRESSION (AGENTS.md):
 * Do NOT modify this class as a side-effect when editing keyboard layouts, key labels, or themes.
 */
class InputConnectionQueue(
    private val connectionProvider: () -> InputConnectionPort?,
    private val scheduler: QueueScheduler = MainThreadQueueScheduler(),
) {
    private val pending = ArrayDeque<() -> Unit>()
    private var draining = false

    fun enqueue(operation: (InputConnectionPort) -> Unit) {
        scheduler.post {
            pending.addLast {
                val ic = connectionProvider() ?: return@addLast
                try {
                    operation(ic)
                } catch (_: Throwable) {
                    // Best-effort resilience against dead/detached target InputConnection.
                }
            }
            drain()
        }
    }

    fun clearPending() {
        scheduler.post {
            pending.clear()
        }
    }

    fun commitText(text: String) {
        if (text.isEmpty()) return
        enqueue { ic ->
            ic.beginBatchEdit()
            try {
                // Finish any stale composing span left by another IME or host editor
                // before inserting plain MVP-0 text (no dictionary/autocorrect).
                ic.finishComposingText()
                ic.commitText(text, 1)
            } finally {
                ic.endBatchEdit()
            }
        }
    }

    fun deleteBackward() {
        enqueue { ic ->
            ic.beginBatchEdit()
            try {
                val selected = ic.getSelectedText(0)
                if (!selected.isNullOrEmpty()) {
                    ic.finishComposingText()
                    ic.commitText("", 1)
                } else {
                    // Finish composing first so UTF-16 delete operates on committed characters cleanly.
                    ic.finishComposingText()
                    val before = ic.getTextBeforeCursor(2, 0)
                    val codeUnits = Utf16TextUtils.backwardDeleteCodeUnits(before)
                    ic.deleteSurroundingText(codeUnits, 0)
                }
            } finally {
                ic.endBatchEdit()
            }
        }
    }

    fun finishComposing() {
        enqueue { ic ->
            ic.finishComposingText()
        }
    }

    fun performEnter(editorInfo: EditorInfo?) {
        enqueue { ic ->
            ic.beginBatchEdit()
            try {
                ic.finishComposingText()
                val imeOptions = editorInfo?.imeOptions ?: 0
                val actionId = imeOptions and EditorInfo.IME_MASK_ACTION
                val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
                val isMultiline = ((editorInfo?.inputType ?: 0) and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

                val shouldPerformAction = !noEnterAction && !isMultiline && actionId in setOf(
                    EditorInfo.IME_ACTION_GO,
                    EditorInfo.IME_ACTION_SEARCH,
                    EditorInfo.IME_ACTION_SEND,
                    EditorInfo.IME_ACTION_NEXT,
                    EditorInfo.IME_ACTION_DONE,
                )

                if (shouldPerformAction) {
                    if (!ic.performEditorAction(actionId)) {
                        ic.commitText("\n", 1)
                    }
                } else {
                    ic.commitText("\n", 1)
                }
            } finally {
                ic.endBatchEdit()
            }
        }
    }

    /**
     * Best-effort field preview sync for the landscape duplicate bar.
     * Hard rule: if [isSensitive] is true, NEVER reads the InputConnection and returns null.
     */
    fun readFieldPreviewBestEffort(
        maxCodeUnits: Int = 120,
        isSensitive: Boolean,
        onResult: (String?) -> Unit,
    ) {
        if (isSensitive) {
            scheduler.post { onResult(null) }
            return
        }
        enqueue { ic ->
            val preview = try {
                val extracted = ic.getExtractedTextText()
                if (extracted != null) {
                    Utf16TextUtils.safeTrimTail(extracted, maxCodeUnits)
                } else {
                    val before = ic.getTextBeforeCursor(maxCodeUnits, 0)?.toString().orEmpty()
                    val after = ic.getTextAfterCursor(maxCodeUnits / 4, 0)?.toString().orEmpty()
                    Utf16TextUtils.safeTrimTail(before + after, maxCodeUnits)
                }
            } catch (_: Throwable) {
                null
            }
            onResult(preview)
        }
    }

    private fun drain() {
        if (draining) return
        draining = true
        try {
            while (pending.isNotEmpty()) {
                val task = pending.removeFirst()
                task()
            }
        } finally {
            draining = false
        }
    }
}
