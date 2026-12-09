package study.subtitles

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal enum class PlayerKind(val label: String, val executableName: String) {
    MPV("mpv", "mpv.exe"),
    VLC("VLC", "vlc.exe"),
}

internal data class InstalledPlayer(val kind: PlayerKind, val executable: Path)

internal fun discoverPlayers(): List<InstalledPlayer> = discoverPlayers(
    environment = System.getenv(),
    resourceRoots = packagedPlayerResourceRoots(
        configured = System.getProperty("compose.application.resources.dir"),
        codeSource = runtimeCodeSource(),
        launcher = System.getProperty("jpackage.app-path"),
    ),
)

internal fun discoverPlayers(environment: Map<String, String>, resourceRoot: Path?): List<InstalledPlayer> =
    discoverPlayers(environment, listOfNotNull(resourceRoot))

internal fun discoverPlayers(environment: Map<String, String>, resourceRoots: List<Path>): List<InstalledPlayer> {
    fun environmentValue(name: String): String? =
        environment.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    val programRoots = listOf("ProgramW6432", "ProgramFiles", "ProgramFiles(x86)")
        .mapNotNull { absolutePath(environmentValue(it)) }
        .distinct()
    val localAppData = absolutePath(environmentValue("LOCALAPPDATA"))
    val installRoots = programRoots + listOfNotNull(localAppData?.resolve("Programs"))
    val pathDirectories = environmentValue("PATH").orEmpty().split(';').mapNotNull(::absolutePath)
    val wingetLinks = (programRoots + listOfNotNull(localAppData?.resolve("Microsoft")))
        .map { it.resolve("WinGet").resolve("Links") }

    return PlayerKind.entries.mapNotNull { kind ->
        val relativeInstallDirectories = when (kind) {
            PlayerKind.MPV -> listOf(Path.of("mpv"))
            PlayerKind.VLC -> listOf(Path.of("VideoLAN", "VLC"), Path.of("VLC"))
        }
        val installedDirectories = installRoots.flatMap { root -> relativeInstallDirectories.map(root::resolve) }
        val bundledDirectories = resourceRoots.map { it.resolve("players").resolve(kind.name.lowercase()) }
        val candidates = bundledDirectories + pathDirectories + wingetLinks + installedDirectories
        candidates.asSequence()
            .map { it.resolve(kind.executableName) }
            .mapNotNull(::playerFromExecutable)
            .firstOrNull()
    }
}

internal fun playerFromExecutable(path: Path): InstalledPlayer? {
    val name = path.fileName?.toString() ?: return null
    val kind = PlayerKind.entries.firstOrNull { it.executableName.equals(name, ignoreCase = true) } ?: return null
    return try {
        val executable = path.toAbsolutePath().normalize()
        if (Files.isRegularFile(executable)) InstalledPlayer(kind, executable) else null
    } catch (_: SecurityException) {
        null
    }
}

internal fun packagedPlayerResourceRoots(configured: String?, codeSource: Path?, launcher: String?): List<Path> =
    listOfNotNull(
        absolutePath(configured),
        codeSource?.takeIf { it.isAbsolute && it.fileName?.toString()?.endsWith(".jar", ignoreCase = true) == true }
            ?.normalize()?.parent?.resolve("resources"),
        absolutePath(launcher)?.takeIf { it.fileName?.toString()?.endsWith(".exe", ignoreCase = true) == true }
            ?.parent?.resolve("app/resources"),
    ).distinct()

private fun runtimeCodeSource(): Path? = runCatching {
    val location = PlayerKind::class.java.protectionDomain.codeSource?.location
    location?.takeIf { it.protocol == "file" }?.let { Path.of(it.toURI()) }
}.getOrNull()

private fun absolutePath(value: String?): Path? {
    val path = value?.trim()?.removeSurrounding("\"")?.takeIf(String::isNotEmpty) ?: return null
    return try {
        Path.of(path).takeIf(Path::isAbsolute)?.normalize()
    } catch (_: InvalidPathException) {
        null
    }
}
