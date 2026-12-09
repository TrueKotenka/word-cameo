package study.subtitles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun PlaybackControls(
    state: State<MpvSessionState>,
    canStart: Boolean,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Double) -> Unit,
    onMute: () -> Unit,
    onStop: () -> Unit,
) {
    val playback = state.value
    val active = playback.active
    val durationMs = playback.durationMs?.takeIf { it > 0 }
    val ready = active && playback.positionMs != null
    val positionMs = durationMs.takeIf { playback.atEnd }
        ?: playback.positionMs?.coerceIn(0L, durationMs ?: Long.MAX_VALUE)
    val volume = playback.volume?.takeIf(Double::isFinite)?.coerceIn(0.0, 100.0)

    var pendingSeek by remember(active) { mutableStateOf<Float?>(null) }
    var pendingVolume by remember(active) { mutableStateOf<Float?>(null) }
    val positionFraction = if (durationMs != null && positionMs != null) {
        (positionMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val seekPreview = pendingSeek
    val shownPositionMs = if (durationMs != null && seekPreview != null) {
        (durationMs.toDouble() * seekPreview).roundToLong()
    } else {
        positionMs
    }
    val shownVolume = pendingVolume ?: volume?.toFloat()
    val positionSeconds = (shownPositionMs ?: 0L) / 1000
    val durationSeconds = durationMs?.div(1000)
    val timeLabel = remember(positionSeconds, durationSeconds) {
        "${playbackTime(positionSeconds)} / ${playbackTime(durationSeconds)}"
    }
    val positionDescription = uiText("Playback position", "Позиция воспроизведения")
    val volumeDescription = uiText("Volume", "Громкость")

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Slider(
                modifier = Modifier.weight(1f).semantics { contentDescription = positionDescription },
                value = pendingSeek ?: positionFraction,
                onValueChange = { pendingSeek = it },
                onValueChangeFinished = {
                    val fraction = pendingSeek
                    pendingSeek = null
                    if (ready && durationMs != null && fraction != null) {
                        onSeek((durationMs.toDouble() * fraction).roundToLong())
                    }
                },
                enabled = ready && durationMs != null,
            )
            Text(
                timeLabel,
                style = MaterialTheme.typography.caption,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onPlayPause, enabled = if (active) ready else canStart) {
                Text(
                    when {
                        !active -> uiText("Play", "Смотреть")
                        !ready -> uiText("Loading…", "Загрузка…")
                        playback.atEnd -> uiText("Replay", "Повторить")
                        playback.paused -> uiText("Resume", "Продолжить")
                        else -> uiText("Pause", "Пауза")
                    },
                    maxLines = 1,
                )
            }
            TextButton(onClick = onStop, enabled = active) { Text(uiText("Stop", "Стоп"), maxLines = 1) }
            val muted = playback.muted == true
            val muteDescription = if (muted) {
                uiText("Unmute sound", "Включить звук")
            } else {
                uiText("Mute sound", "Выключить звук")
            }
            OutlinedButton(
                onClick = onMute,
                enabled = active && playback.muted != null,
                modifier = Modifier.semantics {
                    contentDescription = muteDescription
                },
            ) {
                Text(
                    if (muted) uiText("Unmute", "Вкл. звук") else uiText("Mute", "Выкл. звук"),
                    modifier = Modifier.clearAndSetSemantics {},
                    maxLines = 1,
                )
            }
            Slider(
                modifier = Modifier.weight(1f).semantics { contentDescription = volumeDescription },
                value = shownVolume ?: 0f,
                onValueChange = { pendingVolume = it },
                onValueChangeFinished = {
                    val target = pendingVolume
                    pendingVolume = null
                    if (active && volume != null && target != null) onVolumeChange(target.toDouble())
                },
                valueRange = 0f..100f,
                enabled = active && volume != null,
            )
            Text(
                shownVolume?.let { "${it.roundToInt()}%" } ?: "—",
                modifier = Modifier.width(32.dp),
                style = MaterialTheme.typography.caption,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.End,
                maxLines = 1,
            )
        }
    }
}

private fun playbackTime(totalSeconds: Long?): String {
    if (totalSeconds == null) return "—:—"
    val hours = totalSeconds / 3600
    val minutes = totalSeconds / 60 % 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}
