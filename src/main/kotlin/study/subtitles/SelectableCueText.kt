package study.subtitles

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import java.awt.Toolkit
import javax.swing.Timer

@Composable
internal fun SelectableCueText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    onWordClick: ((Int) -> Unit)? = null,
) {
    val systemClipboard = LocalClipboardManager.current
    val clipboard = remember(systemClipboard) {
        object : ClipboardManager by systemClipboard {
            override fun setText(annotatedString: AnnotatedString) {
                CueClipboard.copy(systemClipboard, annotatedString)
            }
        }
    }
    val lookup by rememberUpdatedState(onWordClick)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val lookupModifier = if (onWordClick != null) {
        Modifier.pointerInput(text) {
            awaitEachGesture {
                // SelectionContainer handles the gesture and clipboard. Observe a plain click alongside it.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed ||
                    currentEvent.keyboardModifiers.isShiftPressed
                ) return@awaitEachGesture

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.position != down.position || event.buttons.isSecondaryPressed ||
                        event.buttons.isTertiaryPressed
                    ) break
                    if (change.changedToUpIgnoreConsumed()) {
                        layout?.characterAt(change.position)?.let { lookup?.invoke(it) }
                        break
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(modifier) {
        CompositionLocalProvider(LocalClipboardManager provides clipboard) {
            SelectionContainer(Modifier.fillMaxWidth()) {
                Text(
                    text = text,
                    modifier = lookupModifier,
                    style = MaterialTheme.typography.body1,
                    onTextLayout = { layout = it },
                )
            }
        }
    }
}

private object CueClipboard {
    private const val RetryDelayMs = 40
    private const val MaxRetries = 10
    private var pendingCopy: Timer? = null

    fun copy(clipboard: ClipboardManager, text: AnnotatedString) {
        pendingCopy?.stop()
        pendingCopy = null
        if (tryCopy(clipboard, text)) return

        // Windows can temporarily lock the clipboard while another process uses it.
        var retriesLeft = MaxRetries
        pendingCopy = Timer(RetryDelayMs) { event ->
            val copied = tryCopy(clipboard, text)
            retriesLeft--
            if (copied || retriesLeft == 0) {
                (event.source as Timer).stop()
                pendingCopy = null
                if (!copied) Toolkit.getDefaultToolkit().beep()
            }
        }.also { it.start() }
    }

    private fun tryCopy(clipboard: ClipboardManager, text: AnnotatedString): Boolean = try {
        clipboard.setText(text)
        true
    } catch (_: IllegalStateException) {
        false
    }
}

private fun TextLayoutResult.characterAt(position: Offset): Int? {
    if (position.y < 0f || position.y >= size.height) return null
    val line = getLineForVerticalPosition(position.y)
    if (position.x < getLineLeft(line) || position.x >= getLineRight(line)) return null
    val first = getLineStart(line)
    val end = getLineEnd(line, visibleEnd = true)
    if (end <= first) return null

    val offset = getOffsetForPosition(position).coerceIn(first, end - 1)
    // The hit test gives a caret offset, which can point after the glyph under the cursor.
    val previous = offset - 1
    return if (previous >= first && getBoundingBox(previous).contains(position)) previous else offset
}
