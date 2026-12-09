package study.subtitles

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong
import javax.json.JsonArrayBuilder
import javax.json.JsonNumber
import javax.json.JsonObject
import javax.json.JsonValue

internal data class MpvSessionState(
    val active: Boolean = false,
    val positionMs: Long? = null,
    val error: LocalizedMessage? = null,
    val paused: Boolean = false,
    val durationMs: Long? = null,
    val volume: Double? = null,
    val muted: Boolean? = null,
    val atEnd: Boolean = false,
)

internal class MpvSession(private val outputOptions: List<String> = emptyList()) : AutoCloseable {
    private data class Source(val executable: Path, val video: Path, val subtitles: SubtitleTrack, val windowId: Long?)
    private data class Seek(val positionMs: Long, val resume: Boolean)

    private class Viewing(val source: Source, var requestedSeek: Seek) {
        val loaded = CompletableFuture<Unit>()
        var requestVersion = 0L
        var appliedVersion = -1L
        var process: Process? = null
        var connection: MpvConnection? = null

        fun release() {
            process?.takeIf(Process::isAlive)?.destroyForcibly()
            connection?.close()
            loaded.completeExceptionally(IOException("mpv session closed"))
        }
    }

    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "mpv-viewing").apply { isDaemon = true }
    }
    private val mutableState = MutableStateFlow(MpvSessionState())
    val state: StateFlow<MpvSessionState> = mutableState.asStateFlow()
    private var current: Viewing? = null

    fun watch(executable: Path, video: Path, subtitles: SubtitleTrack, startMs: Long, windowId: Long? = null) {
        val source = Source(
            executable.toAbsolutePath().normalize(),
            video.toAbsolutePath().normalize(),
            subtitles.copy(path = subtitles.path.toAbsolutePath().normalize()),
            windowId,
        )
        val target = Seek(startMs.coerceAtLeast(0L), resume = true)
        val previous = synchronized(lock) {
            if (worker.isShutdown) return
            val viewing = current
            if (viewing?.source == source) {
                queueSeek(viewing, target)
                return
            }

            val next = Viewing(source, target)
            current = next
            mutableState.value = MpvSessionState(active = true, paused = true)
            worker.execute { runOperation(next) { start(next) } }
            viewing
        }
        previous?.release()
    }

    fun seekTo(positionMs: Long) = withViewing { viewing ->
        queueSeek(viewing, Seek(positionMs.coerceAtLeast(0L), resume = false))
    }

    fun togglePause() = withViewing { viewing ->
        if (mutableState.value.atEnd && viewing.appliedVersion == viewing.requestVersion) {
            queueSeek(viewing, Seek(0L, resume = true))
        } else {
            queueCommand(viewing, "cycle") { add("pause") }
        }
    }

    fun toggleMute() = withViewing { viewing -> queueCommand(viewing, "cycle") { add("mute") } }

    fun setVolume(volume: Double) {
        if (!volume.isFinite()) return
        withViewing { viewing ->
            queueCommand(viewing, "set_property") {
                add("volume")
                add(volume.coerceIn(0.0, 100.0))
            }
        }
    }

    fun stop() {
        val previous = synchronized(lock) {
            val viewing = current
            current = null
            mutableState.value = MpvSessionState()
            viewing
        }
        previous?.release()
    }

    override fun close() {
        synchronized(lock) { worker.shutdown() }
        stop()
    }

    private fun start(viewing: Viewing) {
        if (!isCurrent(viewing)) return
        val source = viewing.source
        if (!Files.isRegularFile(source.executable)) {
            finish(viewing, LocalizedMessage("mpv is unavailable. Choose a player again.", "mpv недоступен. Выберите плеер заново."))
            return
        }
        if (!Files.isRegularFile(source.video) || !Files.isReadable(source.video)) {
            finish(viewing, LocalizedMessage("The video file is unavailable. Choose it again.", "Видеофайл недоступен. Выберите его заново."))
            return
        }
        if (!Files.isRegularFile(source.subtitles.path) || !Files.isReadable(source.subtitles.path)) {
            finish(viewing, LocalizedMessage(
                "The subtitle file is unavailable. Reopen the SRT file.",
                "Файл субтитров недоступен. Откройте SRT заново.",
            ))
            return
        }

        val pipe = mpvPipePath(UUID.randomUUID().toString())
        val process = ProcessBuilder(mpvViewingCommand(source.executable, pipe, outputOptions, source.windowId))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        synchronized(lock) {
            if (current !== viewing) {
                process.destroyForcibly()
                return
            }
            viewing.process = process
        }
        process.onExit().thenAccept { exited ->
            val error = exited.exitValue().takeIf { it != 0 }?.let {
                LocalizedMessage("mpv exited with an error (code $it).", "mpv завершился с ошибкой (код $it).")
            }
            finish(viewing, error)
        }

        val channel = connectMpvPipe(pipe) { process.isAlive && isCurrent(viewing) }
        val connection = MpvConnection(
            channel,
            onEvent = { event -> acceptEvent(viewing, event) },
            onReadFailure = {
                // A normal window close can disconnect the pipe just before mpv exits.
                if (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                    finish(viewing, LocalizedMessage(
                        "The connection to mpv was interrupted. Reopen the video.",
                        "Связь с mpv прервалась. Откройте видео заново.",
                    ))
                }
            },
        )
        synchronized(lock) {
            if (current !== viewing) {
                connection.close()
                return
            }
            viewing.connection = connection
        }

        listOf("time-pos", "pause", "duration", "volume", "mute", "eof-reached").forEachIndexed { index, property ->
            connection.request("observe_property") {
                add(index + 1)
                add(property)
            }
        }
        connection.request("loadfile") { add(source.video.toString()); add("replace") }
        viewing.loaded.get(8, TimeUnit.SECONDS)
        connection.request("sub-add") { add(source.subtitles.path.toString()); add("select") }
        connection.request("set_property") { add("sub-delay"); add(source.subtitles.offsetMs / 1000.0) }
        seek(viewing)
    }

    private inline fun withViewing(action: (Viewing) -> Unit) {
        synchronized(lock) {
            if (worker.isShutdown) return
            val viewing = current ?: return
            action(viewing)
        }
    }

    private fun queueCommand(viewing: Viewing, command: String, arguments: JsonArrayBuilder.() -> Unit) {
        worker.execute {
            runOperation(viewing) {
                val connection = synchronized(lock) { viewing.connection.takeIf { current === viewing } }
                connection?.request(command, arguments)
            }
        }
    }

    private fun queueSeek(viewing: Viewing, target: Seek) {
        viewing.requestedSeek = target
        val version = ++viewing.requestVersion
        worker.execute { runOperation(viewing) { seek(viewing, version) } }
    }

    private fun seek(viewing: Viewing, version: Long? = null) {
        val (connection, target, targetVersion) = synchronized(lock) {
            val latest = viewing.requestVersion
            if (current !== viewing || (version != null && latest != version) || viewing.appliedVersion == latest) return
            val target = viewing.requestedSeek
            Triple(viewing.connection ?: return, target.copy(resume = target.resume || viewing.appliedVersion < 0), latest)
        }
        connection.request("seek") { add(target.positionMs / 1000.0); add("absolute+exact") }
        synchronized(lock) {
            if (current !== viewing || viewing.requestVersion != targetVersion) return
            viewing.appliedVersion = targetVersion
            mutableState.value = mutableState.value.copy(positionMs = target.positionMs, atEnd = false)
        }
        if (target.resume) connection.request("set_property") { add("pause"); add(false) }
    }

    private fun acceptEvent(viewing: Viewing, event: JsonObject) {
        when (event.getString("event", "")) {
            "file-loaded" -> viewing.loaded.complete(Unit)
            "end-file" -> if (event.getString("reason", "") == "error") {
                finish(viewing, LocalizedMessage(
                    "mpv could not open the video. Check the file and try again.",
                    "mpv не смог открыть видео. Проверьте файл и повторите попытку.",
                ))
            }
            "property-change" -> {
                synchronized(lock) {
                    if (current !== viewing) return
                    mutableState.value = mutableState.value.withMpvProperty(
                        event,
                        acceptPosition = viewing.appliedVersion == viewing.requestVersion,
                    )
                }
            }
        }
    }

    private inline fun runOperation(viewing: Viewing, operation: () -> Unit) {
        try {
            operation()
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            finish(viewing, LocalizedMessage(
                "Could not control mpv. Check the video and try again.",
                "Не удалось управлять mpv. Проверьте видео и попробуйте снова.",
            ))
        }
    }

    private fun isCurrent(viewing: Viewing): Boolean = synchronized(lock) { current === viewing }

    private fun finish(viewing: Viewing, error: LocalizedMessage?) {
        synchronized(lock) {
            if (current !== viewing) return
            current = null
            mutableState.value = MpvSessionState(error = error)
        }
        viewing.release()
    }
}

internal fun mpvPipePath(name: String): String = "\\\\.\\pipe\\subtitle-study-$name"

internal fun mpvViewingCommand(
    executable: Path,
    pipe: String,
    outputOptions: List<String> = emptyList(),
    windowId: Long? = null,
): List<String> =
    listOf(
        executable.toString(),
        "--no-config",
        "--idle=yes",
        "--keep-open=yes",
        "--pause=yes",
        "--no-terminal",
        "--sub-auto=no",
        "--input-ipc-server=$pipe",
    ) + listOfNotNull(windowId?.let { "--wid=$it" }) + outputOptions

internal fun MpvSessionState.withMpvProperty(event: JsonObject, acceptPosition: Boolean): MpvSessionState {
    val value = event["data"]
    return when (event.getString("name", "")) {
        "time-pos" -> {
            val position = if (acceptPosition) value.mpvTimeMs() else null
            position?.let { copy(positionMs = it) } ?: this
        }
        "pause" -> value.mpvBoolean()?.let { copy(paused = it) } ?: this
        "duration" -> copy(durationMs = value.mpvTimeMs())
        "volume" -> copy(volume = value.mpvNumber())
        "mute" -> copy(muted = value.mpvBoolean())
        "eof-reached" -> copy(atEnd = value.mpvBoolean() == true)
        else -> this
    }
}

private fun JsonValue?.mpvNumber(): Double? =
    (this as? JsonNumber)?.doubleValue()?.takeIf { it.isFinite() && it >= 0.0 }

private fun JsonValue?.mpvTimeMs(): Long? = mpvNumber()?.let { (it * 1000).roundToLong() }

private fun JsonValue?.mpvBoolean(): Boolean? = when (this) {
    JsonValue.TRUE -> true
    JsonValue.FALSE -> false
    else -> null
}
