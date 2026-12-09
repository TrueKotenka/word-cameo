package study.subtitles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Card
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import java.sql.SQLException

internal data class DictionarySelection(val text: String, val character: Int)

private data class DictionaryResult(val word: JapaneseDictionaryWord?, val entries: List<DictionaryEntry>)

private object DictionaryMessages {
    val OpenStorage = LocalizedMessage(
        "Could not open the dictionary storage.",
        "Не удалось открыть хранилище словарей.",
    )
    val SaveSelection = LocalizedMessage(
        "Could not save the selected dictionary.",
        "Не удалось сохранить выбор словаря.",
    )
    val ReadArchive = LocalizedMessage(
        "Could not read the ZIP file or write the dictionary.",
        "Не удалось прочитать ZIP-файл или записать словарь.",
    )
    val SaveDictionary = LocalizedMessage(
        "Could not save the dictionary. Check the available disk space.",
        "Не удалось сохранить словарь. Проверьте свободное место на диске.",
    )
    val ReadDictionary = LocalizedMessage(
        "Could not read the dictionary.",
        "Не удалось прочитать словарь.",
    )
}

@Composable
internal fun DictionaryCard(
    visible: Boolean,
    selection: DictionarySelection?,
    repository: DictionaryRepository,
    chooseArchive: () -> Path?,
    onClear: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sources by remember(repository) { mutableStateOf(listOf(DictionarySource.BuiltIn)) }
    var activeSource by remember(repository) { mutableStateOf(DictionarySource.BuiltIn) }
    var importVersion by remember(repository) { mutableIntStateOf(0) }
    var busy by remember(repository) { mutableStateOf(true) }
    var importing by remember(repository) { mutableStateOf(false) }
    var operationError by remember(repository) { mutableStateOf<LocalizedMessage?>(null) }

    LaunchedEffect(repository) {
        try {
            val (installed, activeId) = withContext(Dispatchers.IO) { repository.list() to repository.activeId() }
            sources = installed
            activeSource = installed.firstOrNull { it.id == activeId } ?: DictionarySource.BuiltIn
        } catch (_: IOException) {
            operationError = DictionaryMessages.OpenStorage
        } catch (_: SQLException) {
            operationError = DictionaryMessages.OpenStorage
        } finally {
            busy = false
        }
    }

    if (!visible) return

    fun select(source: DictionarySource) {
        if (source == activeSource || busy) return
        busy = true
        operationError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repository.select(source.id) }
                activeSource = source
            } catch (_: IOException) {
                operationError = DictionaryMessages.SaveSelection
            } catch (_: SQLException) {
                operationError = DictionaryMessages.SaveSelection
            } finally {
                busy = false
            }
        }
    }

    fun importArchive() {
        if (busy) return
        val path = chooseArchive() ?: return
        busy = true
        importing = true
        operationError = null
        scope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    val jobContext = coroutineContext
                    repository.importYomitan(path) { jobContext.ensureActive() }
                }
                sources = sources.filterNot { it.id == source.id } + source
                activeSource = source
                importVersion++
            } catch (failure: YomitanImportException) {
                operationError = LocalizedMessage(failure.english, failure.russian)
            } catch (_: IOException) {
                operationError = DictionaryMessages.ReadArchive
            } catch (_: SQLException) {
                operationError = DictionaryMessages.SaveDictionary
            } finally {
                importing = false
                busy = false
            }
        }
    }

    val source = activeSource
    var result by remember(selection, source, importVersion) { mutableStateOf<DictionaryResult?>(null) }
    var lookupError by remember(selection, source, importVersion) { mutableStateOf<LocalizedMessage?>(null) }
    LaunchedEffect(selection, source, importVersion) {
        selection ?: return@LaunchedEffect
        try {
            result = withContext(Dispatchers.IO) {
                val word = japaneseDictionaryWords(selection.text).firstOrNull {
                    selection.character >= it.span.start && selection.character < it.span.endExclusive
                }
                DictionaryResult(word, word?.let { repository.lookup(source, it) }.orEmpty())
            }
        } catch (failure: DictionaryUnavailableException) {
            lookupError = failure.uiMessage
        } catch (failure: SudachiUnavailableException) {
            lookupError = failure.uiMessage
        } catch (_: IOException) {
            lookupError = DictionaryMessages.ReadDictionary
        } catch (_: SQLException) {
            lookupError = DictionaryMessages.ReadDictionary
        }
    }

    val lookup = result
    val word = lookup?.word
    val message = lookupError
    val language = LocalUiLanguage.current
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Line),
        elevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { menuOpen = true }, enabled = !busy) {
                        Text(source.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("  ▾")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        for (item in sources) {
                            DropdownMenuItem(onClick = {
                                menuOpen = false
                                select(item)
                            }) {
                                Text(
                                    item.title,
                                    fontWeight = if (item == source) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = ::importArchive, enabled = !busy) {
                    Text(uiText("Add dictionary…", "Добавить словарь…"))
                }
            }
            if (importing) {
                Text(uiText("Importing dictionary…", "Импорт словаря…"), style = MaterialTheme.typography.body2)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            operationError?.let {
                Text(it.text(language), color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
            }
            if (selection != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            word == null -> uiText("Japanese dictionary", "Японский словарь")
                            word.surface != word.lemma -> "${word.surface} → ${word.lemma}"
                            else -> word.lemma
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.subtitle2,
                    )
                    TextButton(onClick = onClear) { Text(uiText("Clear", "Очистить")) }
                }
            }
            when {
                message != null -> Text(
                    message.text(language),
                    color = MaterialTheme.colors.error,
                    style = MaterialTheme.typography.body2,
                )
                selection == null -> Text(
                    uiText("Click a Japanese word in the subtitles.", "Нажмите на японское слово в реплике."),
                    color = Muted,
                    style = MaterialTheme.typography.body2,
                )
                lookup == null -> Text(
                    uiText("Looking up word…", "Поиск в словаре…"),
                    color = Muted,
                    style = MaterialTheme.typography.body2,
                )
                word == null -> Text(
                    uiText("There is no Japanese word at this position.", "В этой позиции нет японского слова."),
                )
                lookup.entries.isEmpty() -> Text(
                    uiText("No dictionary entry for “${word.lemma}”.", "Для «${word.lemma}» нет словарной статьи."),
                )
                else -> DictionaryEntries(lookup.entries)
            }
        }
    }
}

@Composable
private fun DictionaryEntries(entries: List<DictionaryEntry>) {
    BoxWithConstraints {
        // Leave room for a cue above the card even when the main window is short.
        val articleHeight = (maxHeight - 88.dp).coerceIn(48.dp, 160.dp)
        Column(
            Modifier.heightIn(max = articleHeight).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (entry in entries) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val headword = if (entry.reading.isEmpty() || entry.reading == entry.headword) {
                        entry.headword
                    } else {
                        "${entry.headword} · ${entry.reading}"
                    }
                    Text(headword, fontWeight = FontWeight.SemiBold)
                    for (meaning in entry.meanings) {
                        val language = when (meaning.language) {
                            "ru" -> uiText("Russian", "Русский")
                            "en" -> uiText("English", "Английский")
                            else -> meaning.language
                        }
                        if (language.isNotBlank()) {
                            Text(language, color = Muted, style = MaterialTheme.typography.caption)
                        }
                        val separator = if (language.isBlank()) "\n\n" else ", "
                        Text(meaning.glosses.joinToString(separator), style = MaterialTheme.typography.body2)
                    }
                }
            }
        }
    }
}
