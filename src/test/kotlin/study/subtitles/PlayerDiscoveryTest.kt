package study.subtitles

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class PlayerDiscoveryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `bundled mpv takes precedence and VLC is found in Program Files`() {
        val root = temporaryFolder.root.toPath()
        val bundledMpv = createFile(root.resolve("resources/players/mpv/mpv.exe"))
        createFile(root.resolve("tools/mpv.exe"))
        val installedVlc = createFile(root.resolve("Program Files/VideoLAN/VLC/vlc.exe"))
        val environment = mapOf(
            "Path" to "\"${root.resolve("tools")}\";${root.resolve("tools")}",
            "ProgramW6432" to root.resolve("Program Files").toString(),
            "ProgramFiles" to root.resolve("Program Files").toString(),
        )

        assertEquals(
            listOf(InstalledPlayer(PlayerKind.MPV, bundledMpv), InstalledPlayer(PlayerKind.VLC, installedVlc)),
            discoverPlayers(environment, root.resolve("resources")),
        )
    }

    @Test
    fun `looks beside a packaged class when Compose resources are missing or unexpanded`() {
        val root = temporaryFolder.root.toPath()
        val jar = createFile(root.resolve("subtitle-study/app/subtitle-study.jar"))
        val bundledMpv = createFile(jar.parent.resolve("resources/players/mpv/mpv.exe"))
        val fallback = createFile(root.resolve("tools/mpv.exe"))
        val environment = mapOf("PATH" to fallback.parent.toString())

        for (configured in listOf("\$APPDIR\\resources", root.resolve("wrong").toString())) {
            val roots = packagedPlayerResourceRoots(configured, jar, launcher = null)
            assertEquals(listOf(InstalledPlayer(PlayerKind.MPV, bundledMpv)), discoverPlayers(environment, roots))
        }
    }

    @Test
    fun `looks in the Windows app image when only the native launcher is available`() {
        val root = temporaryFolder.root.toPath()
        val launcher = createFile(root.resolve("subtitle-study/subtitle-study.exe"))
        val bundledMpv = createFile(launcher.parent.resolve("app/resources/players/mpv/mpv.exe"))
        val classes = Files.createDirectories(root.resolve("dev/classes"))

        val roots = packagedPlayerResourceRoots(configured = null, codeSource = classes, launcher = launcher.toString())
        assertEquals(listOf(InstalledPlayer(PlayerKind.MPV, bundledMpv)), discoverPlayers(emptyMap(), roots))
    }

    @Test
    fun `finds PATH and per-user WinGet players while skipping missing and relative entries`() {
        val root = temporaryFolder.root.toPath()
        val vlc = createFile(root.resolve("player tools/vlc.exe"))
        val mpv = createFile(root.resolve("local appdata/Microsoft/WinGet/Links/mpv.exe"))
        val environment = mapOf(
            "PATH" to ";relative directory;\"${vlc.parent}\";${vlc.parent}",
            "LOCALAPPDATA" to root.resolve("local appdata").toString(),
            "ProgramFiles" to root.resolve("missing").toString(),
        )

        assertEquals(
            listOf(InstalledPlayer(PlayerKind.MPV, mpv), InstalledPlayer(PlayerKind.VLC, vlc)),
            discoverPlayers(environment, null),
        )
    }

    @Test
    fun `manual selection accepts supported filenames case insensitively and requires a file`() {
        val root = temporaryFolder.root.toPath()
        val vlc = createFile(root.resolve("VLC.EXE"))

        assertEquals(InstalledPlayer(PlayerKind.VLC, vlc), playerFromExecutable(vlc))
        assertNull(playerFromExecutable(createFile(root.resolve("wmplayer.exe"))))
        assertNull(playerFromExecutable(Files.createDirectories(root.resolve("mpv.exe"))))
        assertNull(playerFromExecutable(root.resolve("missing").resolve("mpv.exe")))
    }

    private fun createFile(path: Path): Path {
        Files.createDirectories(path.parent)
        return Files.createFile(path)
    }
}
