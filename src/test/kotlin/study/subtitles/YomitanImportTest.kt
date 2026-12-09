package study.subtitles

import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class YomitanImportTest {
    @Test
    fun `reads plain and structured definitions without following links`() {
        val termBank = """
            [["食べる","たべる","","",0,["to eat",{"type":"structured-content","content":
                {"tag":"div","content":[{"tag":"ul","content":[
                    {"tag":"li","content":"to consume"},
                    {"tag":"li","content":"to have a meal"}]},
                    {"tag":"div","content":[{"tag":"ruby","content":["食",{"tag":"rt","content":"た"}]},"べる"]},
                    {"tag":"a","href":"https://example.com/source","content":"Source"}]}}],1,""],
             ["字","じ","","",0,[{"type":"image","path":"character.png"}],2,""]]
        """.trimIndent()
        withArchive(mapOf("term_bank_1.json" to termBank)) { archive ->
            assertEquals(YomitanMetadata("Test Dictionary", "r1", "https://example.com/index.json"), archive.metadata)
            val terms = buildList { archive.readTerms(::add) }
            assertEquals(
                listOf(YomitanTerm("食べる", "たべる", listOf("to eat", "to consume\nto have a meal\n食べる\nSource"))),
                terms,
            )
        }
    }

    @Test
    fun `reports the malformed row and rejects excessive nesting`() {
        val deep = "[".repeat(70) + "0" + "]".repeat(70)
        withArchive(mapOf("term_bank_1.json" to "[[0]]")) { archive ->
            val error = assertFailsWith<YomitanImportException> { archive.readTerms {} }
            assertContains(error.message.orEmpty(), "term_bank_1.json, статья 1")
        }
        withArchive(mapOf("term_bank_1.json" to deep)) { archive ->
            val error = assertFailsWith<YomitanImportException> { archive.readTerms {} }
            assertContains(error.message.orEmpty(), "вложенность JSON")
        }
    }

    @Test
    fun `passes cancellation through to the importer`() {
        val termBank = """[["パン","","","",0,["bread"],1,""]]"""
        withArchive(mapOf("term_bank_1.json" to termBank)) { archive ->
            val cancellation = CancellationException()
            assertSame(cancellation, assertFailsWith<CancellationException> { archive.readTerms { throw cancellation } })
        }
    }

    private fun withArchive(files: Map<String, String>, body: (YomitanArchive) -> Unit) {
        val path = Files.createTempFile("yomitan-", ".zip")
        try {
            val index = """{"title":"Test Dictionary","revision":"r1","version":3,"indexUrl":"https://example.com/index.json"}"""
            ZipOutputStream(Files.newOutputStream(path)).use { zip ->
                for ((name, content) in files + ("index.json" to index)) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            YomitanArchive(path).use(body)
        } finally {
            Files.deleteIfExists(path)
        }
    }
}
