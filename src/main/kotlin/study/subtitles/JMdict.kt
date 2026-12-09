package study.subtitles

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants.END_ELEMENT
import javax.xml.stream.XMLStreamConstants.START_ELEMENT
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

internal data class DictionaryEntry(val headword: String, val reading: String, val meanings: List<DictionaryMeaning>)

internal data class DictionaryMeaning(val language: String, val glosses: List<String>)

internal class DictionaryUnavailableException(cause: Exception? = null) :
    IllegalStateException("Не удалось загрузить локальный словарь JMdict.", cause) {
    val uiMessage = LocalizedMessage(
        "Could not load the local JMdict dictionary.",
        "Не удалось загрузить локальный словарь JMdict.",
    )
}

internal object LocalJapaneseDictionary {
    private val dictionary by lazy {
        val resource = javaClass.getResourceAsStream("/jmdict/JMdict.gz") ?: throw DictionaryUnavailableException()
        try {
            resource.use { GZIPInputStream(it).use(JMdict::read) }
        } catch (error: IOException) {
            throw DictionaryUnavailableException(error)
        } catch (error: XMLStreamException) {
            throw DictionaryUnavailableException(error)
        }
    }

    fun lookup(word: JapaneseDictionaryWord): List<DictionaryEntry> = dictionary.lookup(word)
}

internal class JMdict private constructor(
    private val offsetsByForm: Map<String, IntArray>,
    private val encodedEntries: ByteArray,
) {
    fun lookup(word: JapaneseDictionaryWord): List<DictionaryEntry> {
        val preferredReading = word.reading.asHiragana()
        val forms = listOf(word.lemma, word.surface, word.reading).map(String::asHiragana).distinct()
        for (form in forms) {
            val entries = offsetsByForm[form]?.asIterable()?.mapNotNull { offset ->
                val lexeme = DataInputStream(ByteArrayInputStream(encodedEntries, offset, encodedEntries.size - offset))
                    .readLexeme()
                lexeme.lookup(form, preferredReading)
            }.orEmpty()
            if (entries.isNotEmpty()) {
                return entries.sortedBy { it.reading.asHiragana() != preferredReading }
            }
        }
        return emptyList()
    }

    companion object {
        fun read(input: InputStream): JMdict {
            val factory = XMLInputFactory.newFactory().apply {
                setProperty(XMLInputFactory.SUPPORT_DTD, false)
                setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
                setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false)
                setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            }
            val index = mutableMapOf<String, IntArray>()
            // Keep the definitions packed. Only the selected entry needs decoding after the initial load.
            val encoded = ByteArrayOutputStream()
            val writer = DataOutputStream(encoded)
            val reader = factory.createXMLStreamReader(input)
            try {
                while (reader.hasNext()) {
                    if (reader.next() != START_ELEMENT || reader.localName != "entry") continue
                    val lexeme = reader.readLexeme()
                    if (lexeme.readings.isEmpty() || lexeme.senses.isEmpty()) continue

                    val offset = encoded.size()
                    writer.writeLexeme(lexeme)
                    val forms = (lexeme.spellings + lexeme.readings.map(Reading::text))
                        .map(String::asHiragana).toSet()
                    for (form in forms) {
                        index[form] = index[form]?.plus(offset) ?: intArrayOf(offset)
                    }
                }
            } finally {
                reader.close()
            }
            if (index.isEmpty()) throw XMLStreamException("JMdict contains no readable entries")
            return JMdict(index, encoded.toByteArray())
        }
    }
}

private data class Reading(val text: String, val kanaOnly: Boolean, val allowedSpellings: List<String>) {
    fun allows(spelling: String): Boolean = !kanaOnly && allowedSpellings.allows(spelling)
}

private data class Sense(
    val allowedSpellings: List<String>,
    val allowedReadings: List<String>,
    val meanings: List<DictionaryMeaning>,
) {
    fun appliesTo(spelling: String?, reading: String): Boolean =
        allowedSpellings.allows(spelling) && allowedReadings.allows(reading)
}

private data class Lexeme(val spellings: List<String>, val readings: List<Reading>, val senses: List<Sense>) {
    fun lookup(form: String, preferredReading: String): DictionaryEntry? {
        val queriedSpelling = spellings.firstOrNull { it.asHiragana() == form }
        val candidates = readings.filter { reading ->
            if (queriedSpelling != null) reading.allows(queriedSpelling) else reading.text.asHiragana() == form
        }
        for (reading in candidates.sortedBy { it.text.asHiragana() != preferredReading }) {
            val spelling = queriedSpelling ?: spellings.firstOrNull { candidate ->
                reading.allows(candidate) && senses.any { it.appliesTo(candidate, reading.text) }
            }
            val meanings = senses.filter { it.appliesTo(spelling, reading.text) }.flatMap(Sense::meanings)
            if (meanings.isNotEmpty()) return DictionaryEntry(spelling ?: reading.text, reading.text, meanings)
        }
        return null
    }
}

private fun List<String>.allows(value: String?): Boolean = isEmpty() || (value != null && value in this)

private fun String.asHiragana(): String {
    if (none { it in '\u30A1'..'\u30F6' }) return this
    return buildString(length) {
        for (character in this@asHiragana) {
            append(if (character in '\u30A1'..'\u30F6') character - 0x60 else character)
        }
    }
}

private fun XMLStreamReader.readLexeme(): Lexeme {
    val spellings = mutableListOf<String>()
    val readings = mutableListOf<Reading>()
    val senses = mutableListOf<Sense>()
    readChildren { element ->
        when (element) {
            "k_ele" -> readChildren { if (it == "keb") spellings.add(elementText) else skipElement() }
            "r_ele" -> readReading()?.let(readings::add)
            "sense" -> readSense()?.let(senses::add)
            else -> skipElement()
        }
    }
    return Lexeme(spellings, readings, senses)
}

private fun XMLStreamReader.readReading(): Reading? {
    var text: String? = null
    var kanaOnly = false
    val spellings = mutableListOf<String>()
    readChildren { element ->
        when (element) {
            "reb" -> text = elementText
            "re_nokanji" -> {
                kanaOnly = true
                skipElement()
            }
            "re_restr" -> spellings.add(elementText)
            else -> skipElement()
        }
    }
    return text?.let { Reading(it, kanaOnly, spellings) }
}

private fun XMLStreamReader.readSense(): Sense? {
    val spellings = mutableListOf<String>()
    val readings = mutableListOf<String>()
    val russian = mutableListOf<String>()
    val english = mutableListOf<String>()
    readChildren { element ->
        when (element) {
            "stagk" -> spellings.add(elementText)
            "stagr" -> readings.add(elementText)
            "gloss" -> when (getAttributeValue(XMLConstants.XML_NS_URI, "lang")) {
                "rus", "ru" -> russian.add(elementText)
                null, "eng", "en" -> english.add(elementText)
                else -> skipElement()
            }
            else -> skipElement()
        }
    }
    val meanings = buildList {
        if (russian.isNotEmpty()) add(DictionaryMeaning("ru", russian))
        if (english.isNotEmpty()) add(DictionaryMeaning("en", english))
    }
    return if (meanings.isEmpty()) null else Sense(spellings, readings, meanings)
}

private inline fun XMLStreamReader.readChildren(onChild: (String) -> Unit) {
    while (hasNext()) {
        when (next()) {
            START_ELEMENT -> onChild(localName)
            END_ELEMENT -> return
        }
    }
}

private fun XMLStreamReader.skipElement() {
    var depth = 1
    while (depth > 0 && hasNext()) {
        when (next()) {
            START_ELEMENT -> depth++
            END_ELEMENT -> depth--
        }
    }
}

private fun DataOutputStream.writeLexeme(lexeme: Lexeme) {
    writeStrings(lexeme.spellings)
    writeInt(lexeme.readings.size)
    for (reading in lexeme.readings) {
        writeUTF(reading.text)
        writeBoolean(reading.kanaOnly)
        writeStrings(reading.allowedSpellings)
    }
    writeInt(lexeme.senses.size)
    for (sense in lexeme.senses) {
        writeStrings(sense.allowedSpellings)
        writeStrings(sense.allowedReadings)
        writeInt(sense.meanings.size)
        for (meaning in sense.meanings) {
            writeUTF(meaning.language)
            writeStrings(meaning.glosses)
        }
    }
}

private fun DataInputStream.readLexeme(): Lexeme {
    val spellings = readStrings()
    val readings = List(readInt()) { Reading(readUTF(), readBoolean(), readStrings()) }
    val senses = List(readInt()) {
        val allowedSpellings = readStrings()
        val allowedReadings = readStrings()
        val meanings = List(readInt()) { DictionaryMeaning(readUTF(), readStrings()) }
        Sense(allowedSpellings, allowedReadings, meanings)
    }
    return Lexeme(spellings, readings, senses)
}

private fun DataOutputStream.writeStrings(strings: List<String>) {
    writeInt(strings.size)
    strings.forEach(::writeUTF)
}

private fun DataInputStream.readStrings(): List<String> = List(readInt()) { readUTF() }
