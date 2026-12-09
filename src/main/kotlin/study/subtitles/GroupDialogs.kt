package study.subtitles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState

private data class LibraryGroupDraft(
    val id: Long?,
    val name: TextFieldValue,
    val works: Set<String>,
)

@Composable
internal fun LibraryGroupsDialog(
    groups: List<LibraryGroup>,
    works: List<String>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (Long?, String, Set<String>) -> Unit,
) {
    var draft by remember { mutableStateOf<LibraryGroupDraft?>(null) }
    val availableWorks = remember(works) { works.toSet() }
    val editing = draft

    DialogWindow(
        onCloseRequest = { if (!busy) onDismiss() },
        title = uiText("Library groups", "Группы произведений"),
        state = rememberDialogState(position = WindowPosition(Alignment.Center), width = 560.dp, height = 500.dp),
        resizable = false,
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.surface) {
            Column(Modifier.padding(20.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (editing == null) {
                    GroupList(
                        groups = groups,
                        availableWorks = availableWorks,
                        modifier = Modifier.weight(1f),
                        onEdit = { group ->
                            draft = LibraryGroupDraft(
                                group.id,
                                TextFieldValue(group.name, selection = TextRange(group.name.length)),
                                group.works.intersect(availableWorks),
                            )
                        },
                    )
                    GroupDialogActions {
                        TextButton(onClick = onDismiss) { Text(uiText("Close", "Закрыть")) }
                        Button(
                            onClick = { draft = LibraryGroupDraft(null, TextFieldValue(), emptySet()) },
                            enabled = works.isNotEmpty(),
                        ) {
                            Text(uiText("Create group", "Создать группу"))
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = editing.name,
                        onValueChange = { name -> draft = draft?.copy(name = name) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(uiText("Group name", "Название группы")) },
                        textStyle = MaterialTheme.typography.body1.copy(color = MaterialTheme.colors.onSurface),
                        colors = TextFieldDefaults.outlinedTextFieldColors(textColor = MaterialTheme.colors.onSurface),
                        singleLine = true,
                        enabled = !busy,
                    )
                    Text(uiText("Works in this group", "Произведения в группе"), style = MaterialTheme.typography.subtitle2)
                    GroupWorkList(
                        works = works,
                        selectedWorks = editing.works,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onToggle = { work, selected ->
                            draft = draft?.let {
                                it.copy(works = if (selected) it.works + work else it.works - work)
                            }
                        },
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                    }
                    GroupDialogActions {
                        TextButton(onClick = { draft = null }, enabled = !busy) { Text(uiText("Back", "Назад")) }
                        Button(
                            onClick = { onSave(editing.id, editing.name.text.trim(), editing.works) },
                            enabled = !busy && editing.name.text.isNotBlank() && editing.works.isNotEmpty(),
                        ) {
                            Text(if (busy) uiText("Saving…", "Сохранение…") else uiText("Save", "Сохранить"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupList(
    groups: List<LibraryGroup>,
    availableWorks: Set<String>,
    modifier: Modifier = Modifier,
    onEdit: (LibraryGroup) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier.fillMaxWidth()) {
        if (groups.isEmpty()) {
            Text(
                if (availableWorks.isEmpty()) {
                    uiText("Save some works to the library first.", "Сначала сохраните произведения в библиотеку.")
                } else {
                    uiText("Create a group from saved works.", "Создайте группу из сохранённых произведений.")
                },
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(groups, key = LibraryGroup::id) { group ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colors.onSurface.copy(alpha = 0.14f)),
                        elevation = 0.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(group.name, style = MaterialTheme.typography.subtitle2)
                                Text(
                                    group.works.filter(availableWorks::contains).sorted().joinToString(", ")
                                        .ifBlank { uiText("No works available", "Нет доступных произведений") },
                                    style = MaterialTheme.typography.body2,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = { onEdit(group) }) { Text(uiText("Edit", "Изменить")) }
                        }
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

@Composable
private fun GroupWorkList(
    works: List<String>,
    selectedWorks: Set<String>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onToggle: (String, Boolean) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(end = 12.dp),
        ) {
            items(works, key = { it }) { work ->
                val selected = work in selectedWorks
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(
                        value = selected,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onValueChange = { onToggle(work, it) },
                    ).padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
                    Text(work, style = MaterialTheme.typography.body2)
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

@Composable
private fun GroupDialogActions(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
internal fun EditLibraryEntryDialog(
    entry: LibraryEntry,
    works: List<String>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    SaveLibraryDialog(
        initialWorkTitle = entry.workTitle,
        initialTitle = entry.title,
        existingWorks = works,
        busy = busy,
        error = error,
        onDismiss = onDismiss,
        onSave = onSave,
        dialogTitle = uiText("Edit library entry", "Изменить запись"),
    )
}
