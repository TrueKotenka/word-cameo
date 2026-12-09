import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.GZIPInputStream

plugins {
    kotlin("jvm") version "2.2.0"
    kotlin("plugin.compose") version "2.2.0"
    id("org.jetbrains.compose") version "1.7.0"
}

kotlin {
    jvmToolchain(21)
}

val sudachiDictionary by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation("com.worksap.nlp:sudachi:0.7.5")
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("org.glassfish:javax.json:1.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
    testImplementation(kotlin("test-junit"))
    // Releases starting at v202610 use a newer binary format than Sudachi 0.7.5 supports.
    add(sudachiDictionary.name, "com.worksap.nlp:sudachi-dictionary:20260428:core@zip")
}

val dictionaryArchive = sudachiDictionary.elements.map { it.single().asFile }
val unpackSudachiDictionary by tasks.registering(Sync::class) {
    val expectedSha256 = "40c8ffc095283f07aa06cae922e7b8147bf2919ec8830567b0b3f7a7efa3239f"
    inputs.file(dictionaryArchive)
    inputs.property("archiveSha256", expectedSha256)

    from(dictionaryArchive.map { zipTree(it) }) {
        include("**/system.dic", "**/system_core.dic", "**/LEGAL", "**/LICENSE-2.0.txt")
        eachFile {
            val resourceName = if (name == "system_core.dic") "system.dic" else name
            relativePath = RelativePath(true, resourceName)
        }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/sudachi"))

    doFirst {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(dictionaryArchive.get().inputStream().buffered(), digest).use {
            it.transferTo(OutputStream.nullOutputStream())
        }
        check(HexFormat.of().formatHex(digest.digest()) == expectedSha256) {
            "Sudachi dictionary archive checksum mismatch"
        }
    }
    doLast {
        check(destinationDir.resolve("system.dic").isFile) { "System dictionary is missing from the Sudachi archive" }
    }
}

val localJmdict = layout.projectDirectory.file("src/main/resources/jmdict/JMdict.gz")
val englishJmdict = layout.projectDirectory.file(".gradle/jmdict/JMdict_e.gz")
val jmdictUrl = "https://www.edrdg.org/pub/Nihongo/JMdict_e.gz"
val buildOffline = gradle.startParameter.isOffline
val downloadJmdict by tasks.registering {
    group = "build setup"
    description = "Downloads the Japanese/English JMdict from EDRDG."
    inputs.property("sourceUrl", jmdictUrl)
    outputs.file(englishJmdict)

    doLast {
        val target = englishJmdict.asFile.toPath()
        val manualSetup = "Download $jmdictUrl and save it as src/main/resources/jmdict/JMdict.gz."
        if (buildOffline) {
            if (Files.isRegularFile(target)) return@doLast
            throw GradleException("JMdict is missing from the cache. Build online or add the archive manually. $manualSetup")
        }

        Files.createDirectories(target.parent)
        val temporary = Files.createTempFile(target.parent, "jmdict-", ".gz.tmp")
        try {
            val connection = URI.create(jmdictUrl).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            try {
                val status = connection.responseCode
                if (status != HttpURLConnection.HTTP_OK) throw IOException("HTTP $status")
                connection.inputStream.use { source ->
                    Files.newOutputStream(temporary).use { destination -> source.copyTo(destination) }
                }
            } finally {
                connection.disconnect()
            }

            GZIPInputStream(Files.newInputStream(temporary).buffered()).use { source ->
                if (source.transferTo(OutputStream.nullOutputStream()) == 0L) throw IOException("Empty gzip archive")
            }
            try {
                Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, REPLACE_EXISTING)
            }
        } catch (error: IOException) {
            throw GradleException("Could not prepare the JMdict dictionary. $manualSetup", error)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

tasks.processResources {
    from(unpackSudachiDictionary) {
        into("sudachi")
    }
    if (!localJmdict.asFile.isFile) {
        from(downloadJmdict) {
            into("jmdict")
            rename("JMdict_e\\.gz", "JMdict.gz")
        }
    }
}

compose.desktop {
    application {
        mainClass = "study.subtitles.MainKt"
        nativeDistributions {
            modules("java.sql")
            val localResources = project.layout.projectDirectory.dir("local-resources")
            if (localResources.asFile.isDirectory) {
                appResourcesRootDir.set(localResources)
            }
        }
    }
}
