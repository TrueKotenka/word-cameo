package study.subtitles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.Dialog
import java.io.IOException
import java.sql.SQLException

@Composable
internal fun SaveLibraryDialog(
    initialWorkTitle: String,
    initialTitle: String,
    existingWorks: List<String>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    dialogTitle: String = uiText("Save to library", "Сохранить в библиотеку"),
) {
    var workTitle by remember { mutableStateOf(initialWorkTitle) }
    var title by remember { mutableStateOf(initialTitle) }
    var selectWork by remember { mutableStateOf(false) }

    DialogWindow(
        onCloseRequest = { if (!busy) onDismiss() },
        title = dialogTitle,
        state = rememberDialogState(position = WindowPosition(Alignment.Center), width = 520.dp, height = 300.dp),
        resizable = false,
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = workTitle,
                        onValueChange = { workTitle = it },
                        modifier = Modifier.weight(1f),
                        label = { Text(uiText("Work", "Произведение")) },
                        singleLine = true,
                        enabled = !busy,
                    )
                    if (existingWorks.isNotEmpty()) {
                        Box {
                            OutlinedButton(onClick = { selectWork = true }, enabled = !busy) {
                                Text(uiText("From library ▾", "Из библиотеки ▾"))
                            }
                            DropdownMenu(expanded = selectWork, onDismissRequest = { selectWork = false }) {
                                for (work in existingWorks) {
                                    DropdownMenuItem(onClick = {
                                        workTitle = work
                                        selectWork = false
                                    }) {
                                        Text(work, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(uiText("Movie or episode title", "Название фильма или серии")) },
                    singleLine = true,
                    enabled = !busy,
                )
                error?.let { LibraryError(it) }
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss, enabled = !busy) { Text(uiText("Cancel", "Отмена")) }
                    Button(
                        onClick = { onSave(workTitle.trim(), title.trim()) },
                        enabled = !busy && workTitle.isNotBlank() && title.isNotBlank(),
                    ) {
                        Text(if (busy) uiText("Saving…", "Сохранение…") else uiText("Save", "Сохранить"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryDialog(
    entries: List<LibraryEntry>?,
    error: String?,
    opening: Boolean,
    search: LibrarySearch,
    query: TextFieldValue,
    onQueryChange: (TextFieldValue) -> Unit,
    language: SearchLanguage,
    onLanguageChange: (SearchLanguage) -> Unit,
    selectedWorks: Set<String>,
    onWorksChange: (Set<String>) -> Unit,
    groups: List<LibraryGroup>,
    selectedGroups: Set<Long>,
    onGroupsChange: (Set<Long>) -> Unit,
    onManageGroups: () -> Unit,
    onEditEntry: (LibraryEntry) -> Unit,
    onDismiss: () -> Unit,
    onWatch: (LibraryEntry, Cue?, Dialog) -> Unit,
) {
    val works = remember(entries) { entries.orEmpty().map(LibraryEntry::workTitle).distinct().sorted() }
    val hasFilter = selectedWorks.isNotEmpty() || selectedGroups.isNotEmpty()
    val filteredEntries = remember(entries, selectedWorks, groups, selectedGroups) {
        val includedWorks = selectedWorks + groups.filter { it.id in selectedGroups }.flatMap { it.works }
        entries.orEmpty().filter { !hasFilter || it.workTitle in includedWorks }
    }
    val searchEntries = remember(filteredEntries, language) {
        filteredEntries.filter { language == SearchLanguage.OTHER || it.language == language }
    }
    val term = query.text.trim()
    var hits by remember(searchEntries, term, language) { mutableStateOf<List<LibrarySearchHit>?>(null) }
    var searchError by remember(searchEntries, term, language) { mutableStateOf<LibrarySearchError?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(search, searchEntries, term, language) {
        if (term.isEmpty() || searchEntries.isEmpty()) return@LaunchedEffect
        delay(150)
        try {
            hits = withContext(Dispatchers.IO) {
                search.search(searchEntries, term, language) { ensureActive() }
            }
        } catch (_: SQLException) {
            searchError = LibrarySearchError.DATABASE
        } catch (_: IOException) {
            searchError = LibrarySearchError.SUBTITLES
        } catch (_: SudachiUnavailableException) {
            searchError = LibrarySearchError.DICTIONARY
        }
    }
    LaunchedEffect(filteredEntries, term, language) {
        listState.scrollToItem(0)
    }

    DialogWindow(
        onCloseRequest = { if (!opening) onDismiss() },
        title = uiText("Library", "Библиотека"),
        state = rememberDialogState(position = WindowPosition(Alignment.Center), width = 866.dp, height = 582.dp),
    ) {
        val dialog = window
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.weight(1f),
                        label = { Text(uiText("Search subtitles", "Поиск по субтитрам")) },
                        singleLine = true,
                        enabled = !opening && entries?.isNotEmpty() == true,
                        textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                        colors = TextFieldDefaults.outlinedTextFieldColors(
                            textColor = MaterialTheme.colors.onSurface,
                            cursorColor = MaterialTheme.colors.primary,
                        ),
                    )
                    LanguagePicker(language, onChange = onLanguageChange)
                }
                error?.let { LibraryError(it) }
                val results = hits
                val message = when (searchError) {
                    LibrarySearchError.DATABASE -> uiText("Could not read the library.", "Не удалось прочитать библиотеку.")
                    LibrarySearchError.SUBTITLES -> uiText(
                        "Could not read the saved subtitles.",
                        "Не удалось прочитать сохранённые субтитры.",
                    )
                    LibrarySearchError.DICTIONARY -> uiText(
                        "Could not load the Sudachi dictionary. Check the app installation.",
                        "Не удалось загрузить словарь Sudachi. Проверьте сборку приложения.",
                    )
                    null -> null
                }
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    LibraryFilters(
                        works = works,
                        groups = groups,
                        selectedWorks = selectedWorks,
                        selectedGroups = selectedGroups,
                        enabled = !opening && entries != null,
                        onWorksChange = onWorksChange,
                        onGroupsChange = onGroupsChange,
                        onManageGroups = onManageGroups,
                    )
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (entries?.isNotEmpty() == true) {
                            val heading = if (term.isEmpty()) {
                                uiText("Videos (${filteredEntries.size})", "Видео (${filteredEntries.size})")
                            } else {
                                val count = results?.let { " (${it.size})" }.orEmpty()
                                uiText("“$term” · matches$count", "«$term» · совпадения$count")
                            }
                            Text(
                                heading,
                                style = MaterialTheme.typography.subtitle2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            when {
                                entries == null && error == null -> CircularProgressIndicator()
                                entries == null -> Unit
                                entries.isEmpty() -> Text(uiText(
                                    "Save a video with an SRT file to search the library.",
                                    "Сохраните пару видео и SRT, чтобы искать по библиотеке.",
                                ))
                                filteredEntries.isEmpty() -> Text(uiText(
                                    "No saved videos in the selected works or groups.",
                                    "В выбранных произведениях и группах нет сохранённых видео.",
                                ))
                                term.isNotEmpty() && searchEntries.isEmpty() -> Text(uiText(
                                    "The selected videos have no subtitles in this language.",
                                    "В выбранных материалах нет субтитров на этом языке.",
                                ))
                                message != null -> LibraryError(message)
                                term.isNotEmpty() && results == null -> CircularProgressIndicator()
                                term.isNotEmpty() && results?.isEmpty() == true -> Text(uiText("No matches.", "Совпадений нет."))
                                else -> {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize().padding(end = 14.dp),
                                        state = listState,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (term.isEmpty()) {
                                            items(filteredEntries, key = { it.id }) { entry ->
                                                LibraryResultRow(
                                                    entry,
                                                    enabled = !opening,
                                                    onWatch = { onWatch(entry, null, dialog) },
                                                    onEdit = { onEditEntry(entry) },
                                                )
                                            }
                                        } else {
                                            items(results.orEmpty(), key = { "${it.entry.id}/${it.cueIndex}" }) { hit ->
                                                LibraryResultRow(
                                                    entry = hit.entry,
                                                    cue = hit.cue,
                                                    spans = hit.spans,
                                                    enabled = !opening,
                                                    onWatch = { onWatch(hit.entry, hit.cue, dialog) },
                                                )
                                            }
                                        }
                                    }
                                    VerticalScrollbar(
                                        adapter = rememberScrollbarAdapter(listState),
                                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (opening) Text(uiText("Opening video…", "Открытие видео…"), style = MaterialTheme.typography.body2)
                    TextButton(onClick = onDismiss, enabled = !opening) { Text(uiText("Close", "Закрыть")) }
                }
            }
        }
    }
}

private enum class LibrarySearchError { DATABASE, SUBTITLES, DICTIONARY }

@Composable
private fun LibraryFilters(
    works: List<String>,
    groups: List<LibraryGroup>,
    selectedWorks: Set<String>,
    selectedGroups: Set<Long>,
    enabled: Boolean,
    onWorksChange: (Set<String>) -> Unit,
    onGroupsChange: (Set<Long>) -> Unit,
    onManageGroups: () -> Unit,
) {
    val state = rememberLazyListState()
    Surface(
        modifier = Modifier.width(244.dp).fillMaxHeight(),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colors.onSurface.copy(alpha = 0.14f)),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(uiText("Filters", "Фильтры"), Modifier.weight(1f), style = MaterialTheme.typography.subtitle2)
                TextButton(onClick = onManageGroups, enabled = enabled) { Text(uiText("Groups…", "Группы…")) }
            }
            LibraryFilterOption(
                label = uiText("All works", "Все произведения"),
                checked = selectedWorks.isEmpty() && selectedGroups.isEmpty(),
                enabled = enabled && works.isNotEmpty(),
                onToggle = {
                    onWorksChange(emptySet())
                    onGroupsChange(emptySet())
                },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                    state = state,
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    if (groups.isNotEmpty()) {
                        item {
                            Text(uiText("Groups", "Группы"), Modifier.padding(4.dp), style = MaterialTheme.typography.caption)
                        }
                        items(groups, key = { it.id }) { group ->
                            val checked = group.id in selectedGroups
                            LibraryFilterOption(group.name, checked, enabled) {
                                onGroupsChange(if (checked) selectedGroups - group.id else selectedGroups + group.id)
                            }
                        }
                    }
                    if (works.isNotEmpty()) {
                        item {
                            Text(uiText("Works", "Произведения"), Modifier.padding(4.dp), style = MaterialTheme.typography.caption)
                        }
                        items(works, key = { it }) { work ->
                            val checked = work in selectedWorks
                            LibraryFilterOption(work, checked, enabled) {
                                onWorksChange(if (checked) selectedWorks - work else selectedWorks + work)
                            }
                        }
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(state),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun LibraryFilterOption(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.padding(start = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LibraryResultRow(
    entry: LibraryEntry,
    enabled: Boolean,
    onWatch: () -> Unit,
    cue: Cue? = null,
    spans: List<MatchSpan> = emptyList(),
    onEdit: (() -> Unit)? = null,
) {
    val heading = if (entry.workTitle == entry.title) entry.title else "${entry.workTitle} · ${entry.title}"
    val playbackCue = cue?.let { shiftCue(it, entry.offsetMs) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colors.onSurface.copy(alpha = 0.14f)),
        elevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(heading, style = MaterialTheme.typography.subtitle2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (cue == null) {
                    val offset = if (entry.offsetMs == 0L) "" else {
                        val seconds = formatSubtitleOffsetMs(entry.offsetMs)
                        uiText(" · Offset ${seconds.replace(',', '.')} s", " · Сдвиг $seconds с")
                    }
                    Text(entry.language.uiLabel() + offset, style = MaterialTheme.typography.caption)
                } else {
                    val time = playbackCue?.let { timestamp(it.startMs) }
                        ?: uiText("Timestamp outside the video", "Таймкод вне видео")
                    Text(time, color = MaterialTheme.colors.primary, style = MaterialTheme.typography.caption)
                    val excerpt = remember(cue.text, spans) {
                        buildAnnotatedString {
                            append(cue.text)
                            for (span in spans) {
                                addStyle(
                                    SpanStyle(background = Color(0xFFF7E5A6), fontWeight = FontWeight.Bold),
                                    span.start,
                                    span.endExclusive,
                                )
                            }
                        }
                    }
                    SelectableCueText(excerpt)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onEdit != null) {
                    TextButton(onClick = onEdit, enabled = enabled) { Text(uiText("Edit", "Изменить")) }
                }
                OutlinedButton(onClick = onWatch, enabled = enabled && (cue == null || playbackCue != null)) {
                    Text(if (cue == null) uiText("Watch", "Смотреть") else uiText("Watch from here", "Смотреть отсюда"))
                }
            }
        }
    }
}

@Composable
private fun LibraryError(message: String) {
    Text(message, color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
}
