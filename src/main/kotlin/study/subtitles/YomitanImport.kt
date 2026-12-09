package study.subtitles

import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.json.JsonArray
import javax.json.JsonException
import javax.json.JsonNumber
import javax.json.JsonObject
import javax.json.JsonString
import javax.json.JsonValue
import javax.json.spi.JsonProvider
import javax.json.stream.JsonParser
import javax.json.stream.JsonParser.Event.*

internal data class YomitanMetadata(val title: String, val revision: String?, val indexUrl: String? = null)

internal data class YomitanTerm(val headword: String, val reading: String, val definitions: List<String>)

internal class YomitanImportException(
    val english: String,
    val russian: String,
    cause: Throwable? = null,
) : IOException(russian, cause)

internal class YomitanArchive(path: Path) : Closeable {
    private val zip = openZip(path)
    private val termBanks: List<ZipEntry>
    val metadata: YomitanMetadata

    init {
        try {
            if (zip.size() > 64_000) invalid("The archive contains too many files.", "В архиве слишком много файлов.")
            val entries = zip.entries().asSequence().filterNot(ZipEntry::isDirectory)
            val dictionaryFiles = entries.filter { it.name == "index.json" || bankPattern.matches(it.name) }.toList()
            if (dictionaryFiles.distinctBy(ZipEntry::getName).size != dictionaryFiles.size) {
                invalid("The archive contains duplicate dictionary filenames.", "В архиве повторяются имена файлов словаря.")
            }
            val index = dictionaryFiles.firstOrNull { it.name == "index.json" }
                ?: invalid("The archive is missing index.json at its root.", "В корне архива отсутствует index.json.")
            termBanks = dictionaryFiles.filter { bankPattern.matches(it.name) }
                .sortedWith(compareBy<ZipEntry> { it.name.length }.thenBy { it.name })
            if (termBanks.isEmpty()) {
                invalid("The archive is missing term_bank_*.json files.", "В архиве отсутствуют файлы term_bank_*.json.")
            }
            if (termBanks.size > 1_024) {
                invalid("The archive contains too many term_bank_*.json files.", "В архиве слишком много файлов term_bank_*.json.")
            }
            checkEntrySize(index, 1L shl 20)
            termBanks.forEach { checkEntrySize(it, 32L shl 20) }
            if (termBanks.sumOf(ZipEntry::getSize) > (2L shl 30)) {
                invalid("The combined size of the dictionary entries is too large.", "Общий размер словарных статей слишком большой.")
            }
            metadata = readMetadata(index)
        } catch (error: Exception) {
            try {
                zip.close()
            } catch (closeError: IOException) {
                error.addSuppressed(closeError)
            }
            throw error
        }
    }

    fun readTerms(onTerm: (YomitanTerm) -> Unit) {
        var rowCount = 0
        var hasText = false
        for (entry in termBanks) {
            parser(entry).use { parser ->
                val bank = ArchiveLocation(entry.name)
                if (parser.nextOrEnd(bank) != START_ARRAY) {
                    bank.fail("Expected an array of entries.", "ожидается массив статей.")
                }
                var row = 0
                while (true) {
                    val event = parser.nextOrEnd(bank)
                    if (event == END_ARRAY) break
                    val location = ArchiveLocation(entry.name, ++row)
                    if (event != START_ARRAY) location.fail("Expected an array of entry fields.", "ожидается массив полей статьи.")
                    if (++rowCount > 2_000_000) invalid("The dictionary contains too many entries.", "В словаре слишком много статей.")
                    val values = parser.readValue(event, location) as JsonArray
                    val term = readTerm(values, location) ?: continue
                    onTerm(term)
                    hasText = true
                }
                parser.requireEnd(bank)
            }
        }
        if (!hasText) invalid("The archive contains no dictionary entries with text.", "В архиве нет словарных статей с текстом.")
    }

    override fun close() = zip.close()

    private fun readMetadata(entry: ZipEntry): YomitanMetadata = parser(entry).use { parser ->
        val label = ArchiveLocation(entry.name)
        val value = parser.readValue(parser.nextOrEnd(label), label) as? JsonObject
            ?: label.fail("Expected an object with dictionary metadata.", "ожидается объект с данными словаря.")
        parser.requireEnd(label)
        val version = (value["format"] ?: value["version"]) as? JsonNumber
        if (version?.bigDecimalValue()?.compareTo(3.toBigDecimal()) != 0) {
            invalid("The archive must use Yomitan dictionary format 3.", "Поддерживаются архивы словарей Yomitan формата 3.")
        }
        val title = value.string("title")?.trim()?.takeIf(String::isNotEmpty)
            ?: label.fail("The dictionary is missing a title.", "в словаре отсутствует название.")
        fun optionalString(key: String): String? {
            val field = value[key] ?: return null
            val text = (field as? JsonString)?.string
                ?: label.fail("Expected text in the $key field.", "поле $key должно содержать текст.")
            return text.trim().takeIf(String::isNotEmpty)
        }
        YomitanMetadata(title, optionalString("revision"), optionalString("indexUrl"))
    }

    private fun parser(entry: ZipEntry): JsonParser {
        val stream = SizedEntryStream(zip.getInputStream(entry), entry.size, entry.name)
        return try {
            jsonProvider.createParser(InputStreamReader(stream, UTF_8.newDecoder()))
        } catch (error: JsonException) {
            stream.close()
            ArchiveLocation(entry.name).fail("Could not open the JSON file.", "не удалось открыть JSON.", error)
        }
    }

    private fun checkEntrySize(entry: ZipEntry, limit: Long) {
        if (entry.size !in 1..limit) {
            ArchiveLocation(entry.name).fail("Invalid dictionary file size.", "недопустимый размер файла словаря.")
        }
    }

    private companion object {
        val bankPattern = Regex("term_bank_[1-9][0-9]*\\.json")

        fun openZip(path: Path): ZipFile = try {
            if (Files.size(path) > (1L shl 30)) invalid("The ZIP archive exceeds 1 GiB.", "Размер ZIP-архива превышает 1 ГиБ.")
            ZipFile(path.toFile(), UTF_8)
        } catch (error: IOException) {
            if (error is YomitanImportException) throw error
            invalid("Could not open the dictionary ZIP archive.", "Не удалось открыть ZIP-архив словаря.", error)
        }
    }
}

private fun readTerm(row: JsonArray, location: ArchiveLocation): YomitanTerm? {
    if (row.size != 8 || row[0] !is JsonString || row[1] !is JsonString ||
        (row[2] !is JsonString && row[2] != JsonValue.NULL) || row[3] !is JsonString ||
        row[4] !is JsonNumber || row[5] !is JsonArray ||
        (row[6] as? JsonNumber)?.isIntegral != true || row[7] !is JsonString
    ) {
        location.fail("The entry fields do not match Yomitan format 3.", "поля статьи не соответствуют формату Yomitan 3.")
    }
    val headword = row.getString(0).trim().takeIf(String::isNotEmpty)
        ?: location.fail("The entry is missing a headword.", "отсутствует заголовок статьи.")
    val reading = row.getString(1).trim()
    val definitions = row.getJsonArray(5).mapNotNull { definition ->
        val rendered = when (definition) {
            is JsonString -> definition.string
            is JsonObject -> when (definition.string("type")) {
                "text" -> definition.string("text")
                    ?: location.fail("The definition is missing its text.", "отсутствует текст определения.")
                "structured-content" -> buildString {
                    val content = definition["content"]
                        ?: location.fail("The definition is missing its content.", "отсутствует содержимое определения.")
                    appendStructured(content, location)
                }
                "image" -> ""
                else -> location.fail("Unrecognized definition type.", "неизвестный тип определения.")
            }
            // A deinflection record redirects to another term and has no definition of its own.
            is JsonArray -> ""
            else -> location.fail("Unrecognized definition format.", "неизвестный формат определения.")
        }
        rendered.lineSequence().map(String::trim).filter(String::isNotEmpty).joinToString("\n")
            .takeIf(String::isNotEmpty)
    }
    return definitions.takeIf(List<String>::isNotEmpty)?.let { YomitanTerm(headword, reading, it) }
}

private fun StringBuilder.appendStructured(value: JsonValue, location: ArchiveLocation) {
    when (value) {
        is JsonString -> append(value.string)
        is JsonArray -> value.forEach { appendStructured(it, location) }
        is JsonObject -> {
            val tag = value.string("tag")
                ?: location.fail("The definition content is missing a tag.", "в содержимом определения отсутствует тег.")
            if (tag in omittedTags) return
            val block = tag in blockTags
            val data = value["data"] as? JsonObject
            val inlineLabel = data?.string("class") == "tag" || data?.string("content") == "reference-label"
            if (block) ensureNewline()
            if (inlineLabel && isNotEmpty() && !last().isWhitespace()) append(' ')
            value["content"]?.let { appendStructured(it, location) }
            if (inlineLabel || tag == "td" || tag == "th") append(' ')
            if (block) ensureNewline()
        }
        else -> location.fail("Invalid definition content.", "недопустимое содержимое определения.")
    }
}

private fun StringBuilder.ensureNewline() {
    if (isNotEmpty() && last() != '\n') append('\n')
}

private val omittedTags = setOf("img", "rt", "rp")
private val blockTags = setOf("div", "p", "br", "ol", "ul", "li", "details", "summary", "table", "tr", "thead", "tbody")
private val jsonProvider by lazy(JsonProvider::provider)

private fun JsonObject.string(key: String): String? = (get(key) as? JsonString)?.string

// Read one dictionary entry at a time and cap nesting before building any JSON subtree.
private fun JsonParser.readValue(event: JsonParser.Event, location: ArchiveLocation, depth: Int = 0): JsonValue {
    if (depth > 64) location.fail("The JSON nesting is too deep.", "слишком глубокая вложенность JSON.")
    return try {
        when (event) {
            START_ARRAY -> {
                val array = jsonProvider.createArrayBuilder()
                while (true) {
                    val next = nextOrEnd(location)
                    if (next == END_ARRAY) break
                    array.add(readValue(next, location, depth + 1))
                }
                array.build()
            }
            START_OBJECT -> {
                val obj = jsonProvider.createObjectBuilder()
                while (true) {
                    val next = nextOrEnd(location)
                    if (next == END_OBJECT) break
                    if (next != KEY_NAME) location.fail("Expected a JSON field name.", "ожидается имя поля JSON.")
                    val name = string
                    obj.add(name, readValue(nextOrEnd(location), location, depth + 1))
                }
                obj.build()
            }
            VALUE_STRING -> jsonProvider.createValue(string)
            VALUE_NUMBER -> jsonProvider.createValue(bigDecimal)
            VALUE_TRUE -> JsonValue.TRUE
            VALUE_FALSE -> JsonValue.FALSE
            VALUE_NULL -> JsonValue.NULL
            else -> location.fail("Invalid JSON value.", "недопустимое значение JSON.")
        }
    } catch (error: JsonException) {
        location.fail("Malformed JSON.", "повреждённый JSON.", error)
    }
}

private fun JsonParser.nextOrEnd(location: ArchiveLocation): JsonParser.Event = try {
    if (!hasNext()) location.fail("The JSON ended unexpectedly.", "JSON неожиданно завершился.")
    next()
} catch (error: JsonException) {
    location.fail("Malformed JSON.", "повреждённый JSON.", error)
}

private fun JsonParser.requireEnd(location: ArchiveLocation) {
    try {
        if (hasNext()) location.fail("Unexpected data after the JSON.", "лишние данные после JSON.")
    } catch (error: JsonException) {
        location.fail("Malformed JSON.", "повреждённый JSON.", error)
    }
}

private fun invalid(english: String, russian: String, cause: Throwable? = null): Nothing =
    throw YomitanImportException(english, russian, cause)

private class ArchiveLocation(private val name: String, private val row: Int? = null) {
    fun fail(english: String, russian: String, cause: Throwable? = null): Nothing {
        val englishLocation = if (row == null) name else "$name, entry $row"
        val russianLocation = if (row == null) name else "$name, статья $row"
        invalid("$englishLocation: $english", "$russianLocation: $russian", cause)
    }
}

private class SizedEntryStream(input: InputStream, size: Long, private val name: String) : FilterInputStream(input) {
    private var remaining = size

    override fun read(): Int = super.read().also { checkSize(if (it < 0) it else 1) }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
        super.read(bytes, offset, length).also(::checkSize)

    private fun checkSize(count: Int) {
        if (count >= 0) remaining -= count
        if (remaining < 0 || (count < 0 && remaining != 0L)) {
            ArchiveLocation(name).fail(
                "The uncompressed size does not match the size recorded in the archive.",
                "размер распакованных данных не совпадает с размером в архиве.",
            )
        }
    }
}
