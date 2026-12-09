package study.subtitles

import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path

data class Cue(val number: Int, val startMs: Long, val endMs: Long, val text: String)

class SrtParseException internal constructor(
    internal val uiMessage: LocalizedMessage,
    cause: Throwable? = null,
) : IllegalArgumentException(uiMessage.russian, cause) {
    constructor(message: String, cause: Throwable? = null) : this(LocalizedMessage(message, message), cause)
}

object SrtParser {
    private const val timestamp = "([0-9]{2,}):([0-5][0-9]):([0-5][0-9]),([0-9]{3})"
    private val timingLine = Regex("$timestamp\\s*-->\\s*$timestamp(?:\\s+.*)?")

    fun parse(path: Path): List<Cue> = parse(readSource(path), path.fileName.toString())

    internal fun readSource(path: Path): String = try {
        Files.readString(path, Charsets.UTF_8)
    } catch (error: CharacterCodingException) {
        throw SrtParseException(
            LocalizedMessage(
                "Save “${path.fileName}” with UTF-8 encoding and import it again.",
                "Сохраните файл «${path.fileName}» в кодировке UTF-8 и повторите импорт.",
            ),
            error,
        )
    }

    internal fun parse(source: String, fileName: String): List<Cue> {
        val cues = mutableListOf<Cue>()
        val lines = mutableListOf<String>()
        for (line in source.removePrefix("\uFEFF").lineSequence()) {
            if (line.isNotBlank()) {
                lines += line
            } else if (lines.isNotEmpty()) {
                cues += parseBlock(lines, cues.size + 1)
                lines.clear()
            }
        }
        if (lines.isNotEmpty()) cues += parseBlock(lines, cues.size + 1)
        if (cues.isEmpty()) {
            throw SrtParseException(LocalizedMessage(
                "The file “$fileName” contains no SRT cues.",
                "В файле «$fileName» нет реплик SRT.",
            ))
        }
        return cues.sortedBy(Cue::startMs)
    }

    private fun parseBlock(lines: List<String>, block: Int): Cue {
        val number = lines.first().trim().toIntOrNull()?.takeIf { it > 0 }
            ?: invalidBlock(
                block,
                "Enter a positive cue number on the first line.",
                "Укажите положительный номер реплики в первой строке.",
            )
        val times = timingLine.matchEntire(lines.getOrNull(1)?.trim().orEmpty())
            ?: invalidBlock(
                block,
                "Expected timestamps in the form 00:01:12,350 --> 00:01:14,810.",
                "Ожидаются таймкоды вида 00:01:12,350 --> 00:01:14,810.",
            )

        val startMs = toMillis(times, 1, block)
        val endMs = toMillis(times, 5, block)
        if (startMs >= endMs) {
            invalidBlock(block, "The cue must end after it starts.", "Конец реплики должен быть позже начала.")
        }
        if (lines.size < 3) {
            invalidBlock(block, "Add the cue text after the timestamps.", "Добавьте текст реплики после таймкодов.")
        }

        return Cue(number, startMs, endMs, lines.drop(2).joinToString("\n"))
    }

    private fun toMillis(times: MatchResult, offset: Int, block: Int): Long {
        val hours = times.groupValues[offset].toLongOrNull()
            ?: invalidBlock(block, "The timestamp is too large.", "Таймкод слишком большой.")
        val minutes = times.groupValues[offset + 1].toLong()
        val seconds = times.groupValues[offset + 2].toLong()
        val milliseconds = times.groupValues[offset + 3].toLong()
        return try {
            Math.addExact(Math.multiplyExact(hours, 3_600_000), minutes * 60_000 + seconds * 1_000 + milliseconds)
        } catch (_: ArithmeticException) {
            invalidBlock(block, "The timestamp is too large.", "Таймкод слишком большой.")
        }
    }

    private fun invalidBlock(block: Int, english: String, russian: String): Nothing {
        throw SrtParseException(LocalizedMessage("Error in block $block. $english", "Ошибка в блоке $block. $russian"))
    }
}
