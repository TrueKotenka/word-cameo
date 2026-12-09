package study.subtitles

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.AsynchronousFileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.json.Json
import javax.json.JsonArrayBuilder
import javax.json.JsonObject

internal class MpvConnection(
    private val pipe: AsynchronousFileChannel,
    private val onEvent: (JsonObject) -> Unit,
    private val onReadFailure: () -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val nextId = AtomicLong()
    private val responses = ConcurrentHashMap<Long, CompletableFuture<JsonObject>>()

    init {
        Thread.ofVirtual().name("mpv-ipc-reader").start(::readMessages)
    }

    fun request(command: String, arguments: JsonArrayBuilder.() -> Unit = {}): JsonObject {
        if (closed.get()) throw IOException("mpv IPC is closed")
        val id = nextId.incrementAndGet()
        val payload = Json.createObjectBuilder()
            .add("request_id", id)
            .add("command", Json.createArrayBuilder().add(command).apply(arguments))
            .build()
        val reply = CompletableFuture<JsonObject>()
        responses[id] = reply
        return try {
            val line = ByteBuffer.wrap("$payload\n".toByteArray(Charsets.UTF_8))
            while (line.hasRemaining()) pipe.write(line, 0).get(4, TimeUnit.SECONDS)
            val response = reply.get(4, TimeUnit.SECONDS)
            val result = response.getString("error", "unknown")
            if (result != "success") throw IOException("mpv command $command: $result")
            response
        } finally {
            responses.remove(id)
        }
    }

    override fun close() {
        closePipe()
    }

    private fun readMessages() {
        try {
            PipeInputStream(pipe).bufferedReader(Charsets.UTF_8).forEachLine { line ->
                if (line.isNotBlank()) {
                    val message = Json.createReader(line.reader()).use { it.readObject() }
                    val id = message.getJsonNumber("request_id")?.longValue()
                    if (id == null) onEvent(message) else responses[id]?.complete(message)
                }
            }
        } catch (_: Exception) {
            // EOF and Windows broken-pipe errors both end this connection.
        } finally {
            if (closePipe()) onReadFailure()
        }
    }

    private fun closePipe(): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        responses.values.forEach { it.completeExceptionally(IOException("mpv IPC is closed")) }
        runCatching { pipe.close() }
        return true
    }
}

private class PipeInputStream(private val pipe: AsynchronousFileChannel) : InputStream() {
    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xff
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        return pipe.read(ByteBuffer.wrap(bytes, offset, length), 0).get()
    }
}

internal fun connectMpvPipe(path: String, isRunning: () -> Boolean): AsynchronousFileChannel {
    val pipe = Path.of(path)
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (isRunning() && System.nanoTime() < deadline) {
        try {
            // OPEN_EXISTING, with overlapped I/O for independent reads and writes on the same pipe.
            return AsynchronousFileChannel.open(pipe, StandardOpenOption.READ, StandardOpenOption.WRITE)
        } catch (_: IOException) {
            Thread.sleep(40)
        }
    }
    throw IOException("mpv IPC named pipe is unavailable")
}
