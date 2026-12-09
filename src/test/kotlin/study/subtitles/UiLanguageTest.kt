package study.subtitles

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class UiLanguageTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun defaultsToEnglishAndPersistsChanges() {
        val file = temporary.root.toPath().resolve("settings").resolve("ui-language")
        val preference = UiLanguagePreference(file)

        assertEquals(UiLanguage.ENGLISH, preference.load())
        preference.save(UiLanguage.RUSSIAN)
        assertEquals(UiLanguage.RUSSIAN, UiLanguagePreference(file).load())
        preference.save(UiLanguage.ENGLISH)
        assertEquals(UiLanguage.ENGLISH, UiLanguagePreference(file).load())

        Files.writeString(file, "unknown")
        assertEquals(UiLanguage.ENGLISH, preference.load())
    }
}
