package study.subtitles

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.util.HexFormat
import java.util.Locale

internal data class LibraryEntry(
    val id: Long,
    val workTitle: String,
    val title: String,
    val videoPath: Path,
    val subtitlePath: Path,
    val offsetMs: Long,
    val language: SearchLanguage,
    val revision: Long = 0L,
)

internal data class LibraryItem(val entry: LibraryEntry, val cues: List<Cue>)

internal data class LibraryGroup(val id: Long, val name: String, val works: Set<String>)

internal class LibraryStorageException(val uiMessage: LocalizedMessage) : IOException(uiMessage.russian)

internal fun defaultLibraryDirectory(): Path {
    val localAppData = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
    return if (localAppData != null) {
        Path.of(localAppData, "SubtitleStudy")
    } else {
        Path.of(System.getProperty("user.home"), ".subtitle-study")
    }
}

internal class LibraryRepository(directory: Path) {
    private val root = directory.toAbsolutePath().normalize()
    private val database = root.resolve("library.sqlite")
    private val schema = lazy {
        Files.createDirectories(root)
        connect().use { connection ->
            connection.createStatement().use {
                it.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS library_entry (
                        id INTEGER PRIMARY KEY,
                        work_title TEXT NOT NULL,
                        title TEXT NOT NULL,
                        video_path TEXT NOT NULL,
                        subtitle_path TEXT NOT NULL,
                        offset_ms INTEGER NOT NULL,
                        language TEXT NOT NULL,
                        revision INTEGER NOT NULL DEFAULT 0,
                        srt TEXT NOT NULL,
                        UNIQUE(video_path, subtitle_path)
                    )
                    """.trimIndent(),
                )
                it.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS library_group (
                        id INTEGER PRIMARY KEY,
                        name TEXT NOT NULL,
                        name_key TEXT NOT NULL UNIQUE
                    )
                    """.trimIndent(),
                )
                it.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS library_group_work (
                        group_id INTEGER NOT NULL REFERENCES library_group(id) ON DELETE CASCADE,
                        work_title TEXT NOT NULL,
                        PRIMARY KEY(group_id, work_title)
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    fun list(): List<LibraryEntry> = withConnection { connection ->
        connection.createStatement().use {
            it.executeQuery(
                "SELECT $entryColumns FROM library_entry ORDER BY work_title COLLATE NOCASE, title COLLATE NOCASE, id",
            ).use { rows ->
                buildList { while (rows.next()) add(rows.entry()) }
            }
        }
    }

    fun listGroups(): List<LibraryGroup> = withConnection { connection ->
        val sql = """
            SELECT g.id, g.name, membership.work_title
            FROM library_group g
            LEFT JOIN library_group_work membership ON membership.group_id = g.id
            ORDER BY g.name COLLATE NOCASE, g.id, membership.work_title COLLATE NOCASE
        """.trimIndent()
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                val names = linkedMapOf<Long, String>()
                val memberships = mutableMapOf<Long, MutableSet<String>>()
                while (rows.next()) {
                    val id = rows.getLong("id")
                    names[id] = rows.getString("name")
                    rows.getString("work_title")?.let { memberships.getOrPut(id) { linkedSetOf() }.add(it) }
                }
                names.map { (id, name) -> LibraryGroup(id, name, memberships[id].orEmpty().toSet()) }
            }
        }
    }

    fun saveGroup(name: String, works: Set<String>, id: Long? = null): LibraryGroup = withConnection { connection ->
        val groupName = name.trim()
        require(groupName.isNotEmpty())
        val membership = works.map(String::trim).filter(String::isNotEmpty).toSet()
        connection.autoCommit = false
        try {
            val groupId = connection.writeGroupName(groupName, id)
            connection.prepareStatement("DELETE FROM library_group_work WHERE group_id = ?").use {
                it.setLong(1, groupId)
                it.executeUpdate()
            }
            connection.prepareStatement("INSERT INTO library_group_work (group_id, work_title) VALUES (?, ?)").use {
                it.setLong(1, groupId)
                for (work in membership) {
                    it.setString(2, work)
                    it.addBatch()
                }
                if (membership.isNotEmpty()) it.executeBatch()
            }
            connection.commit()
            LibraryGroup(groupId, groupName, membership)
        } catch (failure: Exception) {
            runCatching { connection.rollback() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    fun save(
        workTitle: String,
        title: String,
        videoPath: Path,
        subtitlePath: Path,
        offsetMs: Long,
        language: SearchLanguage,
        entryId: Long? = null,
        sourcePath: Path = subtitlePath,
    ): LibraryEntry = withConnection { connection ->
        require(workTitle.isNotBlank() && title.isNotBlank())
        val video = videoPath.toAbsolutePath().normalize()
        val subtitles = subtitlePath.toAbsolutePath().normalize()
        val saved = entryId?.let { connection.readTrack(it) ?: unavailableEntry() }
        val source = if (saved != null && saved.entry.subtitlePath == subtitles) {
            saved.source
        } else {
            SrtParser.readSource(sourcePath).also { SrtParser.parse(it, subtitles.fileName.toString()) }
        }

        val sql = if (entryId == null) {
            """
            INSERT INTO library_entry (work_title, title, video_path, subtitle_path, offset_ms, language, srt)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(video_path, subtitle_path) DO UPDATE SET
                work_title = excluded.work_title, title = excluded.title, offset_ms = excluded.offset_ms,
                language = excluded.language, srt = excluded.srt, revision = library_entry.revision + 1
            RETURNING $entryColumns
            """.trimIndent()
        } else {
            """
            UPDATE library_entry SET work_title = ?, title = ?, video_path = ?, subtitle_path = ?,
                offset_ms = ?, language = ?, srt = ?, revision = revision + 1
            WHERE id = ?
            RETURNING $entryColumns
            """.trimIndent()
        }
        connection.prepareStatement(sql).use { statement ->
            statement.setString(1, workTitle.trim())
            statement.setString(2, title.trim())
            statement.setString(3, video.toString())
            statement.setString(4, subtitles.toString())
            statement.setLong(5, offsetMs)
            statement.setString(6, language.name)
            statement.setString(7, source)
            if (entryId != null) statement.setLong(8, entryId)
            statement.executeQuery().use { rows -> if (rows.next()) rows.entry() else unavailableEntry() }
        }
    }

    fun load(entryId: Long): LibraryItem? {
        val saved = withConnection { it.readTrack(entryId) } ?: return null
        return LibraryItem(saved.entry, SrtParser.parse(saved.source, saved.entry.subtitlePath.fileName.toString()))
    }

    fun playbackSubtitles(entryId: Long, revision: Long? = null): Path {
        val saved = withConnection { it.readTrack(entryId) } ?: unavailableEntry()
        if (revision != null && revision != saved.entry.revision) {
            throw IOException("Запись библиотеки изменилась. Откройте её ещё раз.")
        }
        val bytes = saved.source.toByteArray(Charsets.UTF_8)
        val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val directory = Files.createDirectories(root.resolve("subtitles"))
        val target = directory.resolve("$entryId-$digest.srt")
        if (Files.isRegularFile(target)) return target

        val temporary = Files.createTempFile(directory, "srt-", ".tmp")
        try {
            Files.write(temporary, bytes)
            try {
                Files.move(temporary, target, ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target)
            }
        } catch (error: FileAlreadyExistsException) {
            // Another launch may have materialized the same snapshot since the existence check.
            if (!Files.isRegularFile(target)) throw error
        } finally {
            Files.deleteIfExists(temporary)
        }
        return target
    }

    fun relinkVideo(
        entryId: Long,
        videoPath: Path,
        revision: Long? = null,
    ): LibraryEntry? = withConnection { connection ->
        val revisionCheck = if (revision == null) "" else " AND revision = ?"
        connection.prepareStatement(
            "UPDATE library_entry SET video_path = ?, revision = revision + 1 WHERE id = ?$revisionCheck RETURNING $entryColumns",
        ).use { statement ->
            statement.setString(1, videoPath.toAbsolutePath().normalize().toString())
            statement.setLong(2, entryId)
            if (revision != null) statement.setLong(3, revision)
            statement.executeQuery().use { rows -> if (rows.next()) rows.entry() else null }
        }
    }

    fun editTitles(entryId: Long, revision: Long, workTitle: String, title: String): LibraryEntry? =
        withConnection { connection ->
            require(workTitle.isNotBlank() && title.isNotBlank())
            connection.prepareStatement(
                """
                UPDATE library_entry SET work_title = ?, title = ?, revision = revision + 1
                WHERE id = ? AND revision = ?
                RETURNING $entryColumns
                """.trimIndent(),
            ).use {
                it.setString(1, workTitle.trim())
                it.setString(2, title.trim())
                it.setLong(3, entryId)
                it.setLong(4, revision)
                it.executeQuery().use { rows -> if (rows.next()) rows.entry() else null }
            }
        }

    private fun Connection.writeGroupName(name: String, id: Long?): Long {
        val sql = if (id == null) {
            "INSERT INTO library_group (name, name_key) VALUES (?, ?) ON CONFLICT(name_key) DO NOTHING RETURNING id"
        } else {
            "UPDATE OR IGNORE library_group SET name = ?, name_key = ? WHERE id = ? RETURNING id"
        }
        return prepareStatement(sql).use {
            it.setString(1, name)
            it.setString(2, name.lowercase(Locale.ROOT))
            if (id != null) it.setLong(3, id)
            it.executeQuery().use { rows ->
                if (rows.next()) rows.getLong("id")
                else throw LibraryStorageException(
                    LocalizedMessage(
                        "Couldn't save the group. Check whether the name is already in use.",
                        "Группу сохранить не удалось. Проверьте, свободно ли это название.",
                    ),
                )
            }
        }
    }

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

    private fun Connection.readTrack(entryId: Long): SavedTrack? = prepareStatement(
        "SELECT $entryColumns, srt FROM library_entry WHERE id = ?",
    ).use { statement ->
        statement.setLong(1, entryId)
        statement.executeQuery().use { rows ->
            if (rows.next()) SavedTrack(rows.entry(), rows.getString("srt")) else null
        }
    }

    private data class SavedTrack(val entry: LibraryEntry, val source: String)

    private fun ResultSet.entry() = LibraryEntry(
        id = getLong("id"),
        workTitle = getString("work_title"),
        title = getString("title"),
        videoPath = Path.of(getString("video_path")),
        subtitlePath = Path.of(getString("subtitle_path")),
        offsetMs = getLong("offset_ms"),
        language = SearchLanguage.valueOf(getString("language")),
        revision = getLong("revision"),
    )

    private fun unavailableEntry(): Nothing = throw IOException("Запись библиотеки недоступна.")

    private companion object {
        const val entryColumns = "id, work_title, title, video_path, subtitle_path, offset_ms, language, revision"
    }
}
