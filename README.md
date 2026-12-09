# WordCameo

WordCameo is a local desktop app for finding words in context. Import subtitles from a video you know, look up a word, and jump straight to the lines where it appears.

## What you can do

- Search an SRT file or a library of saved videos and subtitles. Filter across selected works or groups.
- Find Japanese inflections such as `食べた` and `食べない` by searching for `食べる`. English search matches whole words. The **Other** mode searches literal text.
- Play a single line or start watching from a match. The embedded mpv player keeps the transcript beside the video and lets you jump to any line by its timestamp.
- Adjust the subtitle offset in either direction and test the result immediately.
- Select and copy text from the transcript or search results. Click a Japanese word to look it up in JMdict or an imported Yomitan ZIP v3 dictionary.
- Change the interface between **English** and **Русский** from the **EN / RU** menu. WordCameo remembers the choice, and the text language used for search has its own selector.

The current version works with SRT subtitles. Support for standalone texts such as books and articles is planned.

## Get started

Use Windows and JDK 21. Install [mpv](https://mpv.io/installation/) for embedded playback. [VLC](https://www.videolan.org/vlc/) is also supported for playing individual clips.

From the repository directory, start WordCameo with the Gradle wrapper.

```powershell
.\gradlew.bat run
```

The first build requires internet access to resolve Gradle dependencies, download SudachiDict Core, and cache the Japanese–English edition of JMdict. Search, local playback, and installed dictionaries work offline after setup.

1. Select **Open SRT** and choose a UTF-8 subtitle file. To try the app without your own files, use [Japanese sample subtitles](samples/japanese.srt) or [English sample subtitles](samples/english.srt).
2. Select **Choose video** to associate a local video with the subtitles. Use **Playback settings** to select a player or adjust the offset if the dialogue starts too early or too late.
3. Enter a word and choose **Listen** or **Watch from here** on a result.
4. Select **Save to library** to keep the pair and its offset. Open **Library** to search multiple works or create a group.

For an additional dictionary, download [Jitendex for Yomitan](https://jitendex.org/pages/downloads.html), choose **Add dictionary…** in the word card, and select the ZIP file. The source menu switches the selected word between JMdict and installed dictionaries.

## Build and test

```powershell
.\gradlew.bat test
.\gradlew.bat createDistributable
```

The Windows distribution is written to `build/compose/binaries/main/app/word-cameo/`. A local development copy of mpv can be placed in `local-resources/common/players/mpv/` for optional inclusion in a local build. For a source-only build, install or select your own player.

Run `.\gradlew.bat downloadJmdict --rerun-tasks` to refresh the cached Japanese–English data. For a local multilingual build, place the [original multilingual JMdict archive](https://www.edrdg.org/pub/Nihongo/JMdict.gz) at `src/main/resources/jmdict/JMdict.gz` before building. This override stays local to your checkout.

## How it works

WordCameo is built with Kotlin/JVM and Compose Desktop. Sudachi indexes Japanese subtitle text by dictionary form. SQLite stores the library, imported dictionaries, and the selected dictionary. mpv communicates with the app over a Windows named pipe using JSON IPC.

Library and dictionary data live in `%LOCALAPPDATA%\SubtitleStudy`. The library stores subtitle text and paths to local videos. The player opens those videos directly from disk.

## Data sources

WordCameo uses [SudachiDict Core](https://github.com/WorksApplications/SudachiDict) for Japanese analysis and [JMdict](https://www.edrdg.org/wiki/index.php/JMdict-EDICT_Dictionary_Project) for dictionary definitions. See the [JMdict notice and license links](src/main/resources/jmdict/NOTICE.md). Optional dictionaries such as Jitendex come with their [own attribution and license terms](https://jitendex.org/pages/legal.html).
