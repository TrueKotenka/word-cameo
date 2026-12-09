package study.subtitles

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.text.Normalizer
import java.util.UUID
import javax.json.Json
import javax.json.JsonString

internal data class DictionarySource(val id: String, val title: String, val revision: String? = null) {
    companion object {
        val BuiltIn = DictionarySource("jmdict", "JMdict")
    }
}

internal class DictionaryRepository(directory: Path) {
    private val root = directory.toAbsolutePath().normalize()
    private val database = root.resolve("dictionaries.sqlite")
    private val schema = lazy {
        Files.createDirectories(root)
        connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA journal_mode = WAL")
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS dictionary_source (
                        id TEXT PRIMARY KEY,
                        identity_key TEXT NOT NULL UNIQUE,
                        title TEXT NOT NULL,
                        revision TEXT
                    )
                    """.trimIndent(),
                )
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS dictionary_term (
                        id INTEGER PRIMARY KEY,
                        source_id TEXT NOT NULL REFERENCES dictionary_source(id) ON DELETE CASCADE,
                        headword TEXT NOT NULL,
                        reading TEXT NOT NULL,
                        spelling_key TEXT NOT NULL,
                        reading_key TEXT NOT NULL,
                        definitions TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                statement.executeUpdate(
                    "CREATE INDEX IF NOT EXISTS dictionary_spelling ON dictionary_term(source_id, spelling_key)",
                )
                statement.executeUpdate(
                    "CREATE INDEX IF NOT EXISTS dictionary_reading ON dictionary_term(source_id, reading_key)",
                )
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS dictionary_selection (
                        singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                        active_id TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    fun list(): List<DictionarySource> = withConnection { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT id, title, revision FROM dictionary_source ORDER BY title COLLATE NOCASE, id")
                .use { rows ->
                    buildList {
                        add(DictionarySource.BuiltIn)
                        while (rows.next()) add(rows.source())
                    }
                }
        }
    }

    fun activeId(): String = withConnection { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(
                """
                SELECT source.id FROM dictionary_selection selection
                JOIN dictionary_source source ON source.id = selection.active_id
                WHERE selection.singleton = 1
                """.trimIndent(),
            ).use { rows -> if (rows.next()) rows.getString("id") else DictionarySource.BuiltIn.id }
        }
    }

    fun select(id: String) = withConnection { connection -> connection.saveSelection(id) }

    fun importYomitan(path: Path, checkCancelled: () -> Unit = {}): DictionarySource = withConnection { connection ->
        checkCancelled()
        connection.autoCommit = false
        try {
            val source = YomitanArchive(path).use { archive ->
                val imported = connection.saveSource(archive.metadata)
                connection.prepareStatement("DELETE FROM dictionary_term WHERE source_id = ?").use {
                    it.setString(1, imported.id)
                    it.executeUpdate()
                }
                connection.importTerms(imported.id, archive, checkCancelled)
                imported
            }
            checkCancelled()
            connection.saveSelection(source.id)
            connection.commit()
            source
        } catch (failure: Exception) {
            runCatching { connection.rollback() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    fun lookup(source: DictionarySource, word: JapaneseDictionaryWord): List<DictionaryEntry> {
        if (source.id == DictionarySource.BuiltIn.id) return LocalJapaneseDictionary.lookup(word)

        val spellingKeys = listOf(word.lemma.dictionaryKey(), word.surface.dictionaryKey())
            .filter(String::isNotEmpty).distinct()
        val readingKey = word.reading.dictionaryKey()
        return withConnection { connection ->
            for (key in spellingKeys) {
                val entries = connection.find(source.id, LookupKey.Spelling, key, word, readingKey)
                if (entries.isNotEmpty()) return@withConnection entries
            }
            for (key in (listOf(readingKey) + spellingKeys).filter(String::isNotEmpty).distinct()) {
                val entries = connection.find(source.id, LookupKey.Reading, key, word, readingKey)
                if (entries.isNotEmpty()) return@withConnection entries
            }
            emptyList()
        }
    }

    private fun Connection.saveSource(metadata: YomitanMetadata): DictionarySource {
        val identity = metadata.indexUrl?.trim()?.takeIf(String::isNotEmpty)?.let { "url:$it" }
            ?: "title:${metadata.title}"
        return prepareStatement(
            """
            INSERT INTO dictionary_source (id, identity_key, title, revision) VALUES (?, ?, ?, ?)
            ON CONFLICT(identity_key) DO UPDATE SET title = excluded.title, revision = excluded.revision
            RETURNING id, title, revision
            """.trimIndent(),
        ).use {
            it.setString(1, UUID.randomUUID().toString())
            it.setString(2, identity)
            it.setString(3, metadata.title)
            it.setString(4, metadata.revision)
            it.executeQuery().use { rows ->
                if (!rows.next()) throw SQLException("Could not save dictionary metadata")
                rows.source()
            }
        }
    }

    private fun Connection.saveSelection(id: String) {
        val updated = prepareStatement(
            """
            INSERT INTO dictionary_selection (singleton, active_id)
            SELECT 1, ?
            WHERE ? = ? OR EXISTS (SELECT 1 FROM dictionary_source WHERE id = ?)
            ON CONFLICT(singleton) DO UPDATE SET active_id = excluded.active_id
            """.trimIndent(),
        ).use {
            it.setString(1, id)
            it.setString(2, id)
            it.setString(3, DictionarySource.BuiltIn.id)
            it.setString(4, id)
            it.executeUpdate()
        }
        if (updated == 0) throw IOException("Выбранный словарь больше недоступен.")
    }

    private fun Connection.importTerms(id: String, archive: YomitanArchive, checkCancelled: () -> Unit) {
        prepareStatement(
            """
            INSERT INTO dictionary_term (source_id, headword, reading, spelling_key, reading_key, definitions)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { statement ->
            val json = Json.createBuilderFactory(emptyMap<String, Any>())
            var imported = 0
            archive.readTerms { term ->
                checkCancelled()
                val reading = term.reading.ifBlank { term.headword }
                val definitions = json.createArrayBuilder()
                term.definitions.forEach { definitions.add(it) }
                statement.setString(1, id)
                statement.setString(2, term.headword)
                statement.setString(3, reading)
                statement.setString(4, term.headword.dictionaryKey())
                statement.setString(5, reading.dictionaryKey())
                statement.setString(6, definitions.build().toString())
                statement.addBatch()
                imported++
                if (imported % ImportBatchSize == 0) statement.executeBatch()
            }
            if (imported == 0) throw IOException("В архиве нет словарных статей с определениями.")
            if (imported % ImportBatchSize != 0) statement.executeBatch()
        }
    }

    private fun Connection.find(
        id: String,
        lookup: LookupKey,
        key: String,
        word: JapaneseDictionaryWord,
        preferredReading: String,
    ): List<DictionaryEntry> = prepareStatement(
        """
        SELECT headword, reading, definitions FROM dictionary_term
        WHERE source_id = ? AND ${lookup.column} = ?
        ORDER BY CASE headword WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                 CASE WHEN reading_key = ? THEN 0 ELSE 1 END, id
        LIMIT $LookupLimit
        """.trimIndent(),
    ).use { statement ->
        statement.setString(1, id)
        statement.setString(2, key)
        statement.setString(3, word.lemma)
        statement.setString(4, word.surface)
        statement.setString(5, preferredReading)
        statement.executeQuery().use { rows ->
            val json = Json.createReaderFactory(emptyMap<String, Any>())
            buildList {
                while (rows.next()) {
                    val definitions = json.createReader(rows.getString("definitions").reader()).use { reader ->
                        reader.readArray().map { (it as JsonString).string }
                    }
                    val meanings = listOf(DictionaryMeaning("", definitions))
                    add(DictionaryEntry(rows.getString("headword"), rows.getString("reading"), meanings))
                }
            }
        }
    }

    private enum class LookupKey(val column: String) {
        Spelling("spelling_key"), Reading("reading_key"),
    }

    private fun ResultSet.source() = DictionarySource(getString("id"), getString("title"), getString("revision"))

    private fun <T> withConnection(action: (Connection) -> T): T {
        schema.value
        return connect().use(action)
    }

    private fun connect(): Connection {
        val connection = DriverManager.getConnection("jdbc:sqlite:$database")
        try {
            connection.createStatement().use {
                it.execute("PRAGMA busy_timeout = 5000")
                it.execute("PRAGMA foreign_keys = ON")
            }
            return connection
        } catch (error: SQLException) {
            connection.close()
            throw error
        }
    }

    private companion object {
        const val ImportBatchSize = 500
        const val LookupLimit = 80
    }
}

private fun String.dictionaryKey(): String = buildString {
    for (character in Normalizer.normalize(this@dictionaryKey.trim(), Normalizer.Form.NFKC)) {
        append(when (character) {
            in '\u30A1'..'\u30F6', '\u30FD', '\u30FE' -> character - 0x60
            else -> character
        })
    }
}
