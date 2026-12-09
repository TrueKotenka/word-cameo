package study.subtitles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Dialog
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.FilenameFilter
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import java.util.Locale

private val Accent = Color(0xFF126154)
internal val Muted = Color(0xFF52615E)
internal val Line = Color(0xFFDCE5E0)
private val Highlight = Color(0xFFF7E5A6)
private const val OffsetStepMs = 100L
private const val AppName = "WordCameo"

fun main() = application {
    val languagePreference = remember { UiLanguagePreference(defaultLibraryDirectory().resolve("ui-language")) }
    var interfaceLanguage by remember { mutableStateOf(languagePreference.load()) }
    var languageSaveFailed by remember { mutableStateOf(false) }
    Window(
        onCloseRequest = ::exitApplication,
        title = AppName,
        state = rememberWindowState(width = 1160.dp, height = 780.dp),
    ) {
        val owner = window
        LaunchedEffect(owner) { owner.minimumSize = Dimension(900, 620) }
        MaterialTheme(
            colors = lightColors(
                primary = Accent,
                secondary = Accent,
                background = Color(0xFFF4F7F5),
                surface = Color.White,
                onSurface = Color(0xFF1B2926),
            ),
        ) {
            CompositionLocalProvider(LocalUiLanguage provides interfaceLanguage) {
                SubtitleWindow(owner, languageSaveFailed) { selectedLanguage ->
                    interfaceLanguage = selectedLanguage
                    languageSaveFailed = try {
                        languagePreference.save(selectedLanguage)
                        false
                    } catch (_: IOException) {
                        true
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleWindow(
    owner: Frame,
    languageSaveFailed: Boolean,
    onInterfaceLanguageChange: (UiLanguage) -> Unit,
) {
    val interfaceLanguage = LocalUiLanguage.current
    val scope = rememberCoroutineScope()
    val player = remember { ClipPlayer() }
    val watchPlayer = remember { MpvSession() }
    val library = remember { LibraryRepository(defaultLibraryDirectory()) }
    val librarySearch = remember(library) { LibrarySearch(library) }
    val dictionaries = remember { DictionaryRepository(defaultLibraryDirectory()) }
    DisposableEffect(player, watchPlayer) {
        onDispose {
            player.close()
            watchPlayer.close()
        }
    }

    var subtitlesPath by remember { mutableStateOf<Path?>(null) }
    var videoPath by remember { mutableStateOf<Path?>(null) }
    var offsetInput by remember { mutableStateOf("0") }
    val offsetMs = remember(offsetInput) { parseSubtitleOffsetMs(offsetInput) }
    var activeLibraryEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var libraryEntries by remember { mutableStateOf<List<LibraryEntry>?>(null) }
    var libraryGroups by remember { mutableStateOf(emptyList<LibraryGroup>()) }
    var libraryQuery by remember { mutableStateOf(TextFieldValue()) }
    var libraryLanguage by remember { mutableStateOf(SearchLanguage.JAPANESE) }
    var librarySelectedWorks by remember { mutableStateOf(emptySet<String>()) }
    var librarySelectedGroups by remember { mutableStateOf(emptySet<Long>()) }
    var showLibrary by remember { mutableStateOf(false) }
    var showSaveLibrary by remember { mutableStateOf(false) }
    var showLibraryGroups by remember { mutableStateOf(false) }
    var editingLibraryEntry by remember { mutableStateOf<LibraryEntry?>(null) }
    var libraryOpening by remember { mutableStateOf(false) }
    var librarySaving by remember { mutableStateOf(false) }
    var libraryError by remember { mutableStateOf<LocalizedMessage?>(null) }
    var saveError by remember { mutableStateOf<LocalizedMessage?>(null) }
    var libraryManagementError by remember { mutableStateOf<LocalizedMessage?>(null) }
    var playerOptions by remember { mutableStateOf(emptyList<InstalledPlayer>()) }
    var selectedPlayer by remember { mutableStateOf<InstalledPlayer?>(null) }
    var selectedWatchExecutable by remember { mutableStateOf<Path?>(null) }
    var discoveringPlayers by remember { mutableStateOf(true) }
    var cues by remember { mutableStateOf(emptyList<Cue>()) }
    var language by remember { mutableStateOf(SearchLanguage.JAPANESE) }
    var query by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<LocalizedMessage?>(null) }
    var playbackError by remember { mutableStateOf<LocalizedMessage?>(null) }
    var playbackRequest by remember { mutableLongStateOf(0) }
    var playingCue by remember { mutableStateOf<Cue?>(null) }
    var videoWindowId by remember { mutableStateOf<Long?>(null) }
    var showPlaybackSettings by remember { mutableStateOf(false) }
    var showTranscript by remember { mutableStateOf(false) }
    var autoScrollTranscript by remember { mutableStateOf(false) }
    var transcriptJump by remember { mutableStateOf<Int?>(null) }
    var dictionarySelection by remember(cues, language) { mutableStateOf<DictionarySelection?>(null) }
    var japaneseIndex by remember(cues) { mutableStateOf<JapaneseCueIndex?>(null) }
    var japaneseIndexError by remember(cues) { mutableStateOf<LocalizedMessage?>(null) }
    val useJapaneseSearch = language == SearchLanguage.JAPANESE && query.isNotBlank()
    val activeIndex = if (useJapaneseSearch) japaneseIndex else null
    var hits by remember(cues, query, language, activeIndex) { mutableStateOf<List<SearchHit>?>(null) }

    val resultsState = rememberLazyListState()
    val transcriptState = rememberLazyListState()
    val transcriptScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) autoScrollTranscript = false
                return Offset.Zero
            }
        }
    }
    val onVideoWindowChanged: (Long?) -> Unit = remember(watchPlayer) {
        { id ->
            if (videoWindowId != null && videoWindowId != id) watchPlayer.stop()
            videoWindowId = id
        }
    }
    val watchState = watchPlayer.state.collectAsState()
    val watchActive by remember { derivedStateOf { watchState.value.active } }
    val watchError by remember { derivedStateOf { watchState.value.error } }
    val activeCueIndex by remember(cues, offsetMs) {
        derivedStateOf {
            val position = watchState.value.positionMs
            if (position == null || offsetMs == null) -1 else cueIndexAtPosition(cues, position, offsetMs)
        }
    }
    val activeCue = cues.getOrNull(activeCueIndex)
    val watchExecutable = selectedWatchExecutable ?: playerOptions.firstOrNull { it.kind == PlayerKind.MPV }?.executable
    val canWatch = watchExecutable != null && videoPath != null && subtitlesPath != null &&
        videoWindowId != null && offsetMs != null && !importing
    val canSavePair = videoPath != null && subtitlesPath != null && offsetMs != null && !importing
    val savedPair = activeLibraryEntry?.takeIf { it.videoPath == videoPath }
    LaunchedEffect(Unit) {
        val discovered = withContext(Dispatchers.IO) { discoverPlayers() }
        playerOptions = (discovered + playerOptions).distinct()
        if (selectedPlayer == null) selectedPlayer = playerOptions.firstOrNull()
        discoveringPlayers = false
    }
    LaunchedEffect(showLibrary, showSaveLibrary) {
        if (!showLibrary && !showSaveLibrary) return@LaunchedEffect
        try {
            libraryEntries = withContext(Dispatchers.IO) { library.list() }
            if (showLibrary) libraryGroups = withContext(Dispatchers.IO) { library.listGroups() }
        } catch (_: SQLException) {
            if (showLibrary) libraryError = LocalizedMessage("Could not open the library database.", "Не удалось открыть базу библиотеки.")
        } catch (_: IOException) {
            if (showLibrary) libraryError = LocalizedMessage("Could not read the library data.", "Не удалось прочитать данные библиотеки.")
        }
    }
    LaunchedEffect(showTranscript, autoScrollTranscript, activeCueIndex, transcriptJump) {
        if (!showTranscript) return@LaunchedEffect
        val index = transcriptJump ?: activeCueIndex.takeIf { autoScrollTranscript }
        if (index != null && index in cues.indices) {
            val isVisible = transcriptState.layoutInfo.visibleItemsInfo.any { it.index == index }
            if (transcriptJump != null || !isVisible) transcriptState.scrollToItem(index)
        }
        transcriptJump = null
    }
    LaunchedEffect(cues, useJapaneseSearch) {
        if (cues.isNotEmpty() && useJapaneseSearch && japaneseIndex == null) {
            val sourceCues = cues
            japaneseIndexError = null
            try {
                japaneseIndex = withContext(Dispatchers.Default) {
                    indexJapaneseCues(sourceCues) { ensureActive() }
                }
            } catch (error: SudachiUnavailableException) {
                japaneseIndexError = error.uiMessage
            }
        }
    }
    LaunchedEffect(cues, query, language, activeIndex) {
        if (cues.isNotEmpty() && query.isNotBlank() && (!useJapaneseSearch || activeIndex != null)) {
            val sourceCues = cues
            val term = query
            val searchLanguage = language
            hits = withContext(Dispatchers.Default) { searchCues(sourceCues, term, searchLanguage, activeIndex) }
        }
    }

    fun stopClip() {
        playbackRequest++
        playingCue = null
        playbackError = null
        player.stop()
    }

    fun stopPlayback() {
        stopClip()
        watchPlayer.stop()
    }

    fun importSubtitles() {
        val path = chooseFile(owner, interfaceLanguage.text("Open subtitles", "Открыть субтитры"), "srt") ?: return
        importing = true
        importError = null
        scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) { SrtParser.parse(path) }
                stopPlayback()
                if (subtitlesPath != null && subtitlesPath != path) {
                    videoPath = null
                }
                if (subtitlesPath != path) offsetInput = "0"
                activeLibraryEntry = null
                subtitlesPath = path
                cues = imported
                transcriptJump = null
            } catch (error: SrtParseException) {
                importError = error.uiMessage
            } catch (_: IOException) {
                importError = LocalizedMessage("Could not read “${path.fileName}”. Check that the file is accessible.", "Не удалось прочитать «${path.fileName}». Проверьте, что файл доступен.")
            } finally {
                importing = false
            }
        }
    }

    fun play(cue: Cue) {
        val clipPlayer = selectedPlayer ?: return
        val video = videoPath ?: return
        val subtitles = subtitlesPath ?: return
        val offset = parseSubtitleOffsetMs(offsetInput) ?: return
        val playbackCue = shiftCue(cue, offset) ?: return
        watchPlayer.stop()
        val request = ++playbackRequest
        playingCue = cue
        playbackError = null
        player.play(clipPlayer, video, playbackCue, SubtitleTrack(subtitles, offset)) { error ->
            scope.launch {
                if (playbackRequest == request) {
                    playingCue = null
                    playbackError = error
                }
            }
        }
    }

    fun startWatching(
        executable: Path,
        video: Path,
        track: SubtitleTrack,
        windowId: Long,
        startMs: Long,
        cueIndex: Int?,
    ) {
        stopClip()
        if (cueIndex != null) {
            showTranscript = true
            transcriptJump = cueIndex
        }
        watchPlayer.watch(executable, video, track, startMs, windowId = windowId)
    }

    fun watch(cue: Cue? = null, openTranscript: Boolean = true) {
        if (importing) return
        val executable = watchExecutable ?: return
        val video = videoPath ?: return
        val subtitles = subtitlesPath ?: return
        val offset = parseSubtitleOffsetMs(offsetInput) ?: return
        val windowId = videoWindowId ?: return
        val startMs = if (cue == null) 0L else shiftCue(cue, offset)?.startMs ?: return
        val cueIndex = if (openTranscript) cue?.let(cues::indexOf) ?: 0 else null
        startWatching(executable, video, SubtitleTrack(subtitles, offset), windowId, startMs, cueIndex)
    }

    fun savePair(workTitle: String, title: String) {
        val video = videoPath ?: return
        val subtitles = subtitlesPath ?: return
        val original = activeLibraryEntry?.subtitlePath ?: subtitles
        val offset = offsetMs ?: return
        val sourceLanguage = language
        if (librarySaving) return
        librarySaving = true
        saveError = null
        scope.launch {
            try {
                activeLibraryEntry = withContext(Dispatchers.IO) {
                    library.save(
                        workTitle, title, video, original, offset, sourceLanguage,
                        entryId = savedPair?.id, sourcePath = subtitles,
                    )
                }
                showSaveLibrary = false
            } catch (error: SrtParseException) {
                saveError = error.uiMessage
            } catch (_: SQLException) {
                saveError = LocalizedMessage("Could not save the video and subtitles to the library database.", "Не удалось сохранить пару в базе библиотеки.")
            } catch (_: IOException) {
                saveError = LocalizedMessage("Could not save the video and subtitles. Check that both files are accessible.", "Не удалось сохранить пару. Проверьте, что файлы доступны.")
            } finally {
                librarySaving = false
            }
        }
    }

    fun openLibraryEntry(entry: LibraryEntry, cue: Cue?, dialog: Dialog) {
        if (libraryOpening) return
        val executable = watchExecutable
        if (executable == null || videoWindowId == null) {
            libraryError = LocalizedMessage("Watching inside the app requires mpv. Check playback settings.", "Для просмотра в приложении нужен mpv. Проверьте настройки воспроизведения.")
            return
        }
        libraryOpening = true
        libraryError = null
        scope.launch {
            try {
                val item = withContext(Dispatchers.IO) { library.load(entry.id) }
                    ?: throw LibraryPlaybackException(LocalizedMessage("This library entry is no longer available.", "Запись библиотеки больше недоступна."))
                var source = item.entry
                val cueIndex = cue?.let(item.cues::indexOf) ?: 0
                if (cueIndex < 0) {
                    libraryEntries = withContext(Dispatchers.IO) { library.list() }
                    throw LibraryPlaybackException(LocalizedMessage("The subtitles changed. Choose a line from the refreshed results.", "Субтитры изменились. Выберите реплику в обновлённых результатах."))
                }
                val startMs = if (cue == null) 0L else {
                    shiftCue(cue, source.offsetMs)?.startMs
                        ?: throw LibraryPlaybackException(LocalizedMessage("This line is out of range after applying the subtitle offset.", "Эта реплика вне диапазона после сдвига субтитров."))
                }
                if (!withContext(Dispatchers.IO) { source.videoPath.isReadableVideo() }) {
                    val replacement = chooseFile(dialog, interfaceLanguage.text("Locate video “${source.title}”", "Найти видео «${source.title}»"))
                        ?: throw LibraryPlaybackException(LocalizedMessage("The video was moved or is unavailable. Choose the file to start watching.", "Видео перемещено или недоступно. Выберите файл, чтобы начать просмотр."))
                    source = withContext(Dispatchers.IO) {
                        if (!replacement.isReadableVideo()) throw IOException("Video unavailable")
                        library.relinkVideo(entry.id, replacement, source.revision)
                    } ?: throw LibraryPlaybackException(LocalizedMessage("This library entry is no longer available.", "Запись библиотеки больше недоступна."))
                }
                val subtitles = withContext(Dispatchers.IO) {
                    library.playbackSubtitles(source.id, source.revision)
                }
                val windowId = videoWindowId
                    ?: throw LibraryPlaybackException(LocalizedMessage("The embedded player window is unavailable.", "Окно встроенного плеера недоступно."))
                activeLibraryEntry = source
                videoPath = source.videoPath
                subtitlesPath = subtitles
                offsetInput = formatSubtitleOffsetMs(source.offsetMs)
                importError = null
                cues = item.cues
                language = source.language
                if (cue != null) query = libraryQuery.text
                startWatching(executable, source.videoPath, SubtitleTrack(subtitles, source.offsetMs), windowId, startMs, cueIndex)
                showLibrary = false
            } catch (error: LibraryPlaybackException) {
                libraryError = error.uiMessage
            } catch (_: SQLException) {
                libraryError = LocalizedMessage("Could not open this entry from the library database.", "Не удалось открыть запись из базы библиотеки.")
            } catch (_: IOException) {
                libraryError = LocalizedMessage("Could not open the video or the saved subtitles.", "Не удалось открыть видео или сохранённые субтитры.")
            } catch (error: SrtParseException) {
                libraryError = error.uiMessage
            } finally {
                libraryOpening = false
            }
        }
    }

    fun saveLibraryGroup(id: Long?, name: String, works: Set<String>) {
        if (librarySaving) return
        librarySaving = true
        libraryManagementError = null
        scope.launch {
            try {
                val group = withContext(Dispatchers.IO) { library.saveGroup(name, works, id) }
                libraryGroups = (libraryGroups.filterNot { it.id == group.id } + group).sortedBy { it.name }
                showLibraryGroups = false
            } catch (_: SQLException) {
                libraryManagementError = LocalizedMessage("Could not save the group to the library database.", "Не удалось сохранить группу в базе библиотеки.")
            } catch (error: IOException) {
                libraryManagementError = (error as? LibraryStorageException)?.uiMessage ?: LocalizedMessage("Could not save the group.", "Не удалось сохранить группу.")
            } finally {
                librarySaving = false
            }
        }
    }

    fun editLibraryTitles(workTitle: String, title: String) {
        val entry = editingLibraryEntry ?: return
        if (librarySaving) return
        librarySaving = true
        libraryManagementError = null
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    library.editTitles(entry.id, entry.revision, workTitle, title)
                }
                if (updated == null) {
                    libraryEntries = withContext(Dispatchers.IO) { library.list() }
                    editingLibraryEntry = null
                    libraryError = LocalizedMessage("This entry changed. Open it for editing again.", "Запись изменилась. Откройте её для редактирования снова.")
                    return@launch
                }
                val updatedEntries = libraryEntries.orEmpty().map { if (it.id == updated.id) updated else it }
                libraryEntries = updatedEntries.sortedWith(compareBy(LibraryEntry::workTitle, LibraryEntry::title))
                if (entry.workTitle in librarySelectedWorks && updatedEntries.none { it.workTitle == entry.workTitle }) {
                    librarySelectedWorks = librarySelectedWorks - entry.workTitle + updated.workTitle
                }
                if (activeLibraryEntry?.id == updated.id) activeLibraryEntry = updated
                editingLibraryEntry = null
            } catch (_: SQLException) {
                libraryManagementError = LocalizedMessage("Could not update this entry in the library database.", "Не удалось изменить запись в базе библиотеки.")
            } catch (_: IOException) {
                libraryManagementError = LocalizedMessage("Could not read the library data.", "Не удалось прочитать данные библиотеки.")
            } finally {
                librarySaving = false
            }
        }
    }

    fun togglePlayback() {
        val playback = watchPlayer.state.value
        if (playback.active) {
            if (playback.positionMs != null) watchPlayer.togglePause()
        } else if (canWatch) {
            watch()
        }
    }

    fun seekToCue(cue: Cue) {
        if (!canWatch) return
        val startMs = shiftCue(cue, offsetMs ?: return)?.startMs ?: return
        if (watchPlayer.state.value.active) {
            watchPlayer.seekTo(startMs)
        } else {
            watch(cue, openTranscript = false)
        }
    }

    fun lookUpWord(cue: Cue, character: Int) {
        dictionarySelection = DictionarySelection(cue.text, character)
    }

    fun selectPlayer(option: InstalledPlayer) {
        stopClip()
        if (option.kind == PlayerKind.MPV) {
            if (watchExecutable != option.executable) watchPlayer.stop()
            selectedWatchExecutable = option.executable
        }
        selectedPlayer = option
    }

    fun selectExecutable() {
        val path = chooseFile(owner, interfaceLanguage.text("Choose mpv.exe or vlc.exe", "Выбрать mpv.exe или vlc.exe"), "exe") ?: return
        val option = playerFromExecutable(path)
        if (option == null) {
            playbackError = LocalizedMessage("Choose an available mpv.exe or vlc.exe to play clips.", "Выберите доступный mpv.exe или vlc.exe для воспроизведения отрывков.")
            return
        }
        playerOptions = (playerOptions + option).distinct()
        selectPlayer(option)
    }

    fun openVideoInWindows() {
        val video = videoPath ?: chooseFile(owner, interfaceLanguage.text("Choose a video for the Windows player", "Выбрать видео для плеера Windows")) ?: return
        stopPlayback()
        if (videoPath != video) offsetInput = "0"
        videoPath = video
        val request = playbackRequest
        scope.launch {
            val error = withContext(Dispatchers.IO) { openWithWindows(video) }
            if (playbackRequest == request) playbackError = error
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(AppName, style = MaterialTheme.typography.h5, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            saveError = null
                            showSaveLibrary = true
                        },
                        enabled = canSavePair,
                    ) {
                        Text(if (savedPair == null) uiText("Save to library", "Сохранить в библиотеку") else uiText("Update entry", "Обновить запись"))
                    }
                    Button(onClick = {
                        libraryEntries = null
                        libraryError = null
                        showLibrary = true
                    }) {
                        Text(uiText("Library", "Библиотека"))
                    }
                    OutlinedButton(onClick = { showPlaybackSettings = !showPlaybackSettings }) {
                        Text(if (showPlaybackSettings) uiText("Hide settings", "Скрыть настройки") else uiText("Playback settings", "Настройки воспроизведения"))
                    }
                    InterfaceLanguagePicker(interfaceLanguage, onInterfaceLanguageChange)
                }
            }
            if (languageSaveFailed) {
                Text(
                    uiText("Couldn't save the interface language preference.", "Не удалось сохранить язык интерфейса."),
                    color = MaterialTheme.colors.error,
                    style = MaterialTheme.typography.caption,
                )
            }

            Card(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Line),
                elevation = 0.dp,
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilePickerRow(
                        label = uiText("Subtitles", "Субтитры"),
                        selection = (activeLibraryEntry?.subtitlePath ?: subtitlesPath)?.fileName?.toString() ?: uiText("SRT file", "Файл .srt"),
                        action = if (importing) uiText("Loading…", "Загрузка…") else uiText("Open SRT", "Открыть SRT"),
                        enabled = !importing,
                        onPick = ::importSubtitles,
                    )
                    Divider(color = Line)
                    FilePickerRow(
                        label = uiText("Video", "Видео"),
                        selection = videoPath?.fileName?.toString() ?: uiText("Local video file", "Локальный видеофайл"),
                        action = uiText("Choose video", "Выбрать видео"),
                        enabled = !importing,
                        onPick = {
                            chooseFile(owner, interfaceLanguage.text("Choose video", "Выбрать видео"))?.let { path ->
                                stopPlayback()
                                if (videoPath != path) offsetInput = "0"
                                videoPath = path
                            }
                        },
                    )
                    if (showPlaybackSettings) {
                        Divider(color = Line)
                        SubtitleOffsetRow(
                            input = offsetInput,
                            offsetMs = offsetMs,
                            enabled = subtitlesPath != null && videoPath != null && !importing,
                            onChange = { value ->
                                stopPlayback()
                                offsetInput = value
                            },
                        )
                        Divider(color = Line)
                        PlayerPickerRow(
                            options = playerOptions,
                            selected = selectedPlayer,
                            discovering = discoveringPlayers,
                            canOpenInWindows = !importing,
                            onSelect = ::selectPlayer,
                            onSelectExecutable = ::selectExecutable,
                            onOpenInWindows = ::openVideoInWindows,
                        )
                    }
                }
            }

            importError?.let { Text(it.text(interfaceLanguage), color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2) }

            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1.15f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MpvVideoSurface(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onHandleChanged = onVideoWindowChanged,
                        onVideoClick = ::togglePlayback,
                    )
                    PlaybackControls(
                        state = watchState,
                        canStart = canWatch,
                        onPlayPause = ::togglePlayback,
                        onSeek = watchPlayer::seekTo,
                        onVolumeChange = watchPlayer::setVolume,
                        onMute = watchPlayer::toggleMute,
                        onStop = watchPlayer::stop,
                    )

                    val error = playbackError ?: watchError
                    if (error != null) {
                        Text(error.text(interfaceLanguage), color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                    } else if (!watchActive) {
                        val hint = when {
                            subtitlesPath == null -> uiText("Open an SRT file and choose a local video.", "Откройте SRT и выберите локальное видео.")
                            videoPath == null -> uiText("Choose a local video.", "Выберите локальное видео.")
                            discoveringPlayers -> uiText("Looking for mpv…", "Поиск mpv…")
                            watchExecutable == null -> uiText("Select mpv in playback settings to watch in this window.", "Для просмотра в этом окне укажите mpv в настройках воспроизведения.")
                            videoWindowId == null -> uiText("The embedded player is unavailable.", "Встроенный проигрыватель недоступен.")
                            offsetMs == null -> uiText("Check the subtitle offset in playback settings.", "Проверьте сдвиг субтитров в настройках воспроизведения.")
                            else -> uiText("Start playback below the video or select a timestamp.", "Запустите видео кнопкой под кадром или выберите таймкод.")
                        }
                        Text(hint, color = Muted, style = MaterialTheme.typography.body2)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                showTranscript = false
                            },
                            modifier = Modifier.weight(1f),
                            label = { Text(uiText("Search", "Поиск")) },
                            placeholder = {
                                Text(
                                    when (language) {
                                        SearchLanguage.JAPANESE -> "食べる"
                                        SearchLanguage.ENGLISH -> "pan"
                                        SearchLanguage.OTHER -> uiText("Enter text", "Введите текст")
                                    },
                                )
                            },
                            singleLine = true,
                        )
                        LanguagePicker(language = language, onChange = { language = it })
                    }

                    val currentHits = hits
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showTranscript = false }) {
                            Text(
                                currentHits?.let { uiText("Matches (${it.size})", "Совпадения (${it.size})") } ?: uiText("Matches", "Совпадения"),
                                fontWeight = if (showTranscript) FontWeight.Normal else FontWeight.SemiBold,
                            )
                        }
                        TextButton(onClick = { showTranscript = true }) {
                            Text(uiText("Transcript", "Реплики"), fontWeight = if (showTranscript) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }

                    if (showTranscript && subtitlesPath != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val canAutoScroll = watchActive || canWatch
                            Row(
                                modifier = Modifier.toggleable(
                                    value = autoScrollTranscript,
                                    enabled = canAutoScroll,
                                    role = Role.Checkbox,
                                    onValueChange = { autoScrollTranscript = it },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Checkbox(
                                        checked = autoScrollTranscript,
                                        onCheckedChange = null,
                                        enabled = canAutoScroll,
                                    )
                                }
                                Text(uiText("Follow playback", "Автопрокрутка реплик"), style = MaterialTheme.typography.body2)
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { transcriptJump = activeCueIndex },
                                enabled = activeCueIndex >= 0,
                            ) {
                                Text(uiText("Jump to current line", "К текущей реплике"))
                            }
                        }
                    }

                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        val wordLookupEnabled = language == SearchLanguage.JAPANESE
                        when {
                            subtitlesPath == null -> EmptyResults(uiText("Open an SRT file to find lines.", "Откройте SRT, чтобы найти реплики."))
                            showTranscript -> {
                                LazyColumn(
                                    state = transcriptState,
                                    modifier = Modifier.fillMaxSize().padding(end = 12.dp).nestedScroll(transcriptScroll),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    itemsIndexed(cues, key = { index, _ -> index }) { index, cue ->
                                        val playbackCue = offsetMs?.let { shiftCue(cue, it) }
                                        CueRow(
                                            cue = cue,
                                            spans = emptyList(),
                                            playbackCue = playbackCue,
                                            invalidTimeRange = offsetMs != null && playbackCue == null,
                                            watching = index == activeCueIndex,
                                            onSeek = if (canWatch && playbackCue != null) {
                                                { seekToCue(cue) }
                                            } else null,
                                            onWordClick = if (wordLookupEnabled) {
                                                { character -> lookUpWord(cue, character) }
                                            } else null,
                                        )
                                    }
                                }
                                VerticalScrollbar(
                                    adapter = rememberScrollbarAdapter(transcriptState),
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                        .fillMaxHeight()
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                                autoScrollTranscript = false
                                            }
                                        },
                                )
                            }
                            query.isBlank() -> EmptyResults(uiText("Enter a word to search.", "Введите слово для поиска."))
                            useJapaneseSearch && japaneseIndexError != null -> EmptyResults(japaneseIndexError?.text(interfaceLanguage).orEmpty())
                            currentHits == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            currentHits.isEmpty() -> EmptyResults(uiText("No matches.", "Совпадений нет."))
                            else -> {
                                LaunchedEffect(currentHits) { resultsState.scrollToItem(0) }
                                LazyColumn(
                                    state = resultsState,
                                    modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(currentHits) { hit ->
                                        val playbackCue = offsetMs?.let { shiftCue(hit.cue, it) }
                                        val canPlay = selectedPlayer != null && videoPath != null &&
                                            !importing && playbackCue != null
                                        CueRow(
                                            cue = hit.cue,
                                            spans = hit.spans,
                                            playbackCue = playbackCue,
                                            invalidTimeRange = offsetMs != null && playbackCue == null,
                                            playing = playingCue == hit.cue,
                                            watching = activeCue == hit.cue,
                                            onPlay = { play(hit.cue) },
                                            canPlay = canPlay,
                                            onSeek = if (canWatch && playbackCue != null) {
                                                { seekToCue(hit.cue) }
                                            } else null,
                                            onWatch = { watch(hit.cue) },
                                            canWatch = canWatch && playbackCue != null,
                                            onWordClick = if (wordLookupEnabled) {
                                                { character -> lookUpWord(hit.cue, character) }
                                            } else null,
                                        )
                                    }
                                }
                                VerticalScrollbar(
                                    adapter = rememberScrollbarAdapter(resultsState),
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                )
                            }
                        }
                    }

                    DictionaryCard(
                        visible = language == SearchLanguage.JAPANESE && subtitlesPath != null,
                        selection = dictionarySelection,
                        repository = dictionaries,
                        chooseArchive = { chooseFile(owner, interfaceLanguage.text("Add a Yomitan ZIP dictionary", "Добавить словарь Yomitan ZIP"), "zip") },
                        onClear = { dictionarySelection = null },
                    )
                }
            }
        }
    }

    if (showSaveLibrary) {
        val videoTitle = videoPath?.fileName?.toString()?.substringBeforeLast('.').orEmpty()
        SaveLibraryDialog(
            initialWorkTitle = activeLibraryEntry?.workTitle ?: videoTitle,
            initialTitle = savedPair?.title ?: videoTitle,
            existingWorks = libraryEntries.orEmpty().map(LibraryEntry::workTitle).distinct(),
            busy = librarySaving,
            error = saveError?.text(interfaceLanguage),
            onDismiss = { showSaveLibrary = false },
            onSave = ::savePair,
        )
    }
    if (showLibrary) {
        val works = libraryEntries.orEmpty().map(LibraryEntry::workTitle).distinct().sorted()
        val editing = editingLibraryEntry
        when {
            showLibraryGroups -> LibraryGroupsDialog(
                groups = libraryGroups,
                works = works,
                busy = librarySaving,
                error = libraryManagementError?.text(interfaceLanguage),
                onDismiss = { showLibraryGroups = false },
                onSave = ::saveLibraryGroup,
            )
            editing != null -> EditLibraryEntryDialog(
                entry = editing,
                works = works,
                busy = librarySaving,
                error = libraryManagementError?.text(interfaceLanguage),
                onDismiss = { editingLibraryEntry = null },
                onSave = ::editLibraryTitles,
            )
            else -> LibraryDialog(
                entries = libraryEntries,
                error = libraryError?.text(interfaceLanguage),
                opening = libraryOpening,
                search = librarySearch,
                query = libraryQuery,
                onQueryChange = { libraryQuery = it },
                language = libraryLanguage,
                onLanguageChange = { libraryLanguage = it },
                selectedWorks = librarySelectedWorks,
                onWorksChange = { librarySelectedWorks = it },
                groups = libraryGroups,
                selectedGroups = librarySelectedGroups,
                onGroupsChange = { librarySelectedGroups = it },
                onManageGroups = {
                    libraryManagementError = null
                    showLibraryGroups = true
                },
                onEditEntry = {
                    libraryManagementError = null
                    editingLibraryEntry = it
                },
                onDismiss = { showLibrary = false },
                onWatch = ::openLibraryEntry,
            )
        }
    }
}

private class LibraryPlaybackException(val uiMessage: LocalizedMessage) : IOException(uiMessage.english)

private fun Path.isReadableVideo(): Boolean = Files.isRegularFile(this) && Files.isReadable(this)

@Composable
private fun FilePickerRow(
    label: String,
    selection: String,
    action: String,
    enabled: Boolean = true,
    onPick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(84.dp), style = MaterialTheme.typography.subtitle2)
        Text(
            selection,
            Modifier.weight(1f),
            color = Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        OutlinedButton(onClick = onPick, enabled = enabled, modifier = Modifier.width(154.dp)) {
            Text(action)
        }
    }
}

@Composable
private fun PlayerPickerRow(
    options: List<InstalledPlayer>,
    selected: InstalledPlayer?,
    discovering: Boolean,
    canOpenInWindows: Boolean,
    onSelect: (InstalledPlayer) -> Unit,
    onSelectExecutable: () -> Unit,
    onOpenInWindows: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(uiText("Player", "Плеер"), Modifier.width(84.dp), style = MaterialTheme.typography.subtitle2)
        Column(Modifier.weight(1f)) {
            when {
                selected != null -> {
                    Text(selected.kind.label, style = MaterialTheme.typography.subtitle2)
                    Text(
                        selected.executable.toString(),
                        color = Muted,
                        style = MaterialTheme.typography.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                discovering -> Text(uiText("Looking for mpv and VLC…", "Поиск mpv и VLC…"), color = Muted)
                else -> {
                    Text(uiText("mpv and VLC were not found", "mpv и VLC не найдены"), color = Muted)
                    Text(uiText("Windows can open the full video in your default player.", "Полное видео можно открыть через Windows."), color = Muted, style = MaterialTheme.typography.caption)
                }
            }
        }
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.width(154.dp)) {
                Text(uiText("Choose player ▾", "Выбрать плеер ▾"))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (option in options) {
                    DropdownMenuItem(onClick = {
                        expanded = false
                        onSelect(option)
                    }) {
                        Column(Modifier.width(300.dp)) {
                            Text(option.kind.label, fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal)
                            Text(
                                option.executable.toString(),
                                color = Muted,
                                style = MaterialTheme.typography.caption,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (options.isNotEmpty()) Divider()
                DropdownMenuItem(onClick = {
                    expanded = false
                    onSelectExecutable()
                }) {
                    Text(uiText("Locate mpv.exe or vlc.exe…", "Указать mpv.exe или vlc.exe…"))
                }
                DropdownMenuItem(
                    onClick = {
                        expanded = false
                        onOpenInWindows()
                    },
                    enabled = canOpenInWindows,
                ) {
                    Column {
                        Text(uiText("Open video in Windows", "Открыть видео в Windows"))
                        Text(uiText("Full video in the default player", "Плеер по умолчанию, видео целиком"), style = MaterialTheme.typography.caption)
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleOffsetRow(input: String, offsetMs: Long?, enabled: Boolean, onChange: (String) -> Unit) {
    val earlier = offsetMs?.takeIf { it >= Long.MIN_VALUE + OffsetStepMs }?.minus(OffsetStepMs)
    val later = offsetMs?.takeIf { it <= Long.MAX_VALUE - OffsetStepMs }?.plus(OffsetStepMs)

    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(uiText("Subtitle offset", "Сдвиг субтитров"), style = MaterialTheme.typography.subtitle2)
                Text(uiText("− earlier, + later", "− раньше, + позже"), color = Muted, style = MaterialTheme.typography.caption)
            }
            OutlinedTextField(
                value = input,
                onValueChange = onChange,
                modifier = Modifier.width(104.dp),
                label = { Text(uiText("Seconds", "Секунды")) },
                enabled = enabled,
                isError = enabled && offsetMs == null,
                singleLine = true,
            )
            OutlinedButton(
                onClick = { earlier?.let { onChange(formatSubtitleOffsetMs(it)) } },
                enabled = enabled && earlier != null,
            ) {
                Text(uiText("−0.1 s", "−0,1 с"))
            }
            OutlinedButton(
                onClick = { later?.let { onChange(formatSubtitleOffsetMs(it)) } },
                enabled = enabled && later != null,
            ) {
                Text(uiText("+0.1 s", "+0,1 с"))
            }
            OutlinedButton(onClick = { onChange("0") }, enabled = enabled && offsetMs != 0L) {
                Text(uiText("Reset", "Сбросить"))
            }
        }
        if (enabled && offsetMs == null) {
            Text(
                uiText("Enter an offset in seconds, such as −0.5 or +2.", "Введите сдвиг в секундах, например −0,5 или +2."),
                color = MaterialTheme.colors.error,
                style = MaterialTheme.typography.caption,
            )
        }
    }
}

@Composable
private fun InterfaceLanguagePicker(language: UiLanguage, onChange: (UiLanguage) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val label = uiText("Interface language", "Язык интерфейса")
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Text("${language.code.uppercase(Locale.ROOT)} ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (option in UiLanguage.entries) {
                DropdownMenuItem(onClick = {
                    expanded = false
                    onChange(option)
                }) {
                    Text(option.nativeName, fontWeight = if (option == language) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun LanguagePicker(language: SearchLanguage, onChange: (SearchLanguage) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(uiText("Text language", "Язык текста"), color = Muted, style = MaterialTheme.typography.caption)
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.width(156.dp)) {
                Text("${language.uiLabel()}  ▾")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (option in SearchLanguage.entries) {
                    DropdownMenuItem(onClick = {
                        onChange(option)
                        expanded = false
                    }) {
                        Text(option.uiLabel())
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyResults(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = Muted)
    }
}

@Composable
private fun CueRow(
    cue: Cue,
    spans: List<MatchSpan>,
    playbackCue: Cue?,
    invalidTimeRange: Boolean,
    watching: Boolean,
    onSeek: (() -> Unit)?,
    onWordClick: ((Int) -> Unit)?,
    playing: Boolean = false,
    canPlay: Boolean = false,
    onPlay: (() -> Unit)? = null,
    canWatch: Boolean = false,
    onWatch: (() -> Unit)? = null,
) {
    val text = remember(cue.text, spans) {
        buildAnnotatedString {
            append(cue.text)
            for (span in spans) {
                addStyle(SpanStyle(background = Highlight, fontWeight = FontWeight.Bold), span.start, span.endExclusive)
            }
        }
    }
    Card(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (playing || watching) Accent else Line),
        backgroundColor = if (watching) Color(0xFFE9F3EE) else MaterialTheme.colors.surface,
        elevation = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                val timestampTarget = if (onSeek != null) {
                    Modifier.clickable(role = Role.Button, onClick = onSeek)
                        .pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                }
                Column(
                    modifier = Modifier.width(94.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (invalidTimeRange) {
                        Text(uiText("Offset out of range", "Сдвиг вне диапазона"), fontSize = 12.sp, color = Muted)
                    } else {
                        val displayedCue = playbackCue ?: cue
                        Text(
                            timestamp(displayedCue.startMs),
                            modifier = Modifier.fillMaxWidth().then(timestampTarget),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (onSeek != null) Accent else MaterialTheme.colors.onSurface,
                        )
                        Text(timestamp(displayedCue.endMs), fontSize = 12.sp, color = Muted)
                        if (watching) Text(uiText("In player", "В плеере"), fontSize = 12.sp, color = Accent)
                    }
                }
                SelectableCueText(text, Modifier.weight(1f), onWordClick)
            }

            if (onPlay != null || onWatch != null) {
                Row(
                    modifier = Modifier.align(Alignment.End),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onPlay != null) {
                        Button(
                            onClick = onPlay,
                            enabled = canPlay,
                            elevation = ButtonDefaults.elevation(defaultElevation = 0.dp),
                        ) {
                            Text(if (playing) uiText("↻ Replay", "↻ Повторить") else uiText("▶ Listen", "▶ Слушать"))
                        }
                    }
                    if (onWatch != null) {
                        OutlinedButton(onClick = onWatch, enabled = canWatch) {
                            Text(uiText("Watch from here", "Смотреть отсюда"))
                        }
                    }
                }
            }
        }
    }
}

internal fun timestamp(milliseconds: Long): String = String.format(
    Locale.ROOT,
    "%02d:%02d:%02d.%03d",
    milliseconds / 3_600_000,
    milliseconds / 60_000 % 60,
    milliseconds / 1_000 % 60,
    milliseconds % 1_000,
)

private fun openWithWindows(video: Path): LocalizedMessage? {
    val unavailable = LocalizedMessage("The video file is unavailable. Choose it again.", "Видеофайл недоступен. Выберите его заново.")
    val unsupported = LocalizedMessage("Opening video in the Windows player is unavailable.", "Открытие видео в плеере Windows недоступно.")
    return try {
        if (!Files.isRegularFile(video) || !Files.isReadable(video)) return unavailable
        if (!Desktop.isDesktopSupported()) return unsupported
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(Desktop.Action.OPEN)) return unsupported
        desktop.open(video.toFile())
        null
    } catch (_: IllegalArgumentException) {
        unavailable
    } catch (_: IOException) {
        LocalizedMessage("Windows could not open the video. Check the default player for this format.", "Windows не удалось открыть видео. Проверьте плеер по умолчанию для этого формата.")
    } catch (_: SecurityException) {
        unsupported
    } catch (_: UnsupportedOperationException) {
        unsupported
    }
}

private fun chooseFile(owner: java.awt.Window, title: String, extension: String? = null): Path? {
    val dialog = when (owner) {
        is Frame -> FileDialog(owner, title, FileDialog.LOAD)
        is Dialog -> FileDialog(owner, title, FileDialog.LOAD)
        else -> error("File dialog requires a frame or dialog owner")
    }
    try {
        if (extension != null) {
            dialog.filenameFilter = FilenameFilter { _, name -> name.endsWith(".$extension", ignoreCase = true) }
            dialog.file = "*.$extension"
        }
        dialog.isVisible = true
        return dialog.files.firstOrNull()?.toPath()?.toAbsolutePath()?.normalize()
    } finally {
        dialog.dispose()
    }
}
