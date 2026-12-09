package study.subtitles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.BorderLayout
import java.awt.Canvas
import java.awt.EventQueue
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JPanel

@Composable
internal fun MpvVideoSurface(
    modifier: Modifier,
    onHandleChanged: (Long?) -> Unit,
    onVideoClick: () -> Unit,
) {
    val currentHandleCallback = rememberUpdatedState(onHandleChanged)
    val currentClickCallback = rememberUpdatedState(onVideoClick)
    SwingPanel(
        modifier = modifier,
        background = Color.Black,
        factory = {
            JPanel(BorderLayout()).apply {
                background = java.awt.Color.BLACK
                add(
                    MpvVideoCanvas(
                        onHandleChanged = { currentHandleCallback.value(it) },
                        onVideoClick = { currentClickCallback.value() },
                    ),
                    BorderLayout.CENTER,
                )
            }
        }
    )
}

private class MpvVideoCanvas(
    private val onHandleChanged: (Long?) -> Unit,
    onVideoClick: () -> Unit,
) : Canvas() {
    private var peerGeneration = 0
    private var published = false

    init {
        background = java.awt.Color.BLACK
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) onVideoClick()
            }
        })
    }

    override fun addNotify() {
        super.addNotify()
        val generation = ++peerGeneration
        EventQueue.invokeLater {
            if (generation == peerGeneration && isDisplayable) {
                // mpv expects a Win32 HWND as an unsigned 32-bit value.
                val handle = Pointer.nativeValue(Native.getComponentPointer(this)) and 0xffff_ffffL
                if (handle != 0L) {
                    published = true
                    onHandleChanged(handle)
                }
            }
        }
    }

    override fun removeNotify() {
        peerGeneration++
        super.removeNotify()
        if (published) {
            published = false
            EventQueue.invokeLater { onHandleChanged(null) }
        }
    }
}
