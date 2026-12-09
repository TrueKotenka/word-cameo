package study.subtitles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal enum class UiLanguage(val code: String, val nativeName: String) {
    ENGLISH("en", "English"),
    RUSSIAN("ru", "Русский");

    fun text(english: String, russian: String): String = when (this) {
        ENGLISH -> english
        RUSSIAN -> russian
    }
}

internal val LocalUiLanguage = staticCompositionLocalOf { UiLanguage.ENGLISH }

internal data class LocalizedMessage(val english: String, val russian: String) {
    fun text(language: UiLanguage): String = language.text(english, russian)
}

@Composable
internal fun uiText(english: String, russian: String): String = LocalUiLanguage.current.text(english, russian)

@Composable
internal fun SearchLanguage.uiLabel(): String = uiLabel(LocalUiLanguage.current)

internal fun SearchLanguage.uiLabel(language: UiLanguage): String = when (this) {
    SearchLanguage.JAPANESE -> language.text("Japanese", "Японский")
    SearchLanguage.ENGLISH -> language.text("English", "Английский")
    SearchLanguage.OTHER -> language.text("Other", "Другой")
}

internal class UiLanguagePreference(private val file: Path) {
    fun load(): UiLanguage {
        val code = try {
            Files.readString(file).trim()
        } catch (_: IOException) {
            return UiLanguage.ENGLISH
        }
        return UiLanguage.entries.firstOrNull { it.code == code } ?: UiLanguage.ENGLISH
    }

    fun save(language: UiLanguage) {
        Files.createDirectories(file.parent)
        val temporary = Files.createTempFile(file.parent, "ui-language-", ".tmp")
        try {
            Files.writeString(temporary, language.code)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
