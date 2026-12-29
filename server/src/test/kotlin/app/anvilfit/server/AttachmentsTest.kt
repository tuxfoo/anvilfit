// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.media.*
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class AttachmentsTest {
    private val id = UUID.randomUUID()
    private fun check(ext: String, data: ByteArray, type: String) {
        val file = Attachments.validate(id, "../dir\\a\u202E\r\nb.$ext", data)
        assertEquals("ab.$ext", file.name)
        assertEquals(type, file.type)
        assertEquals(data.size, file.size)
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "x.$ext", "<html><script>alert(1)</script>".toByteArray()) }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "x.$ext", "MZ\u0000binary".toByteArray()) }
    }

    @Test fun limits() {
        Attachments.checkLength(null, 1)
        Attachments.checkLength("1048576", 1)
        for (size in listOf("1048577", Long.MAX_VALUE.toString(), "9".repeat(30))) {
            assertFailsWith<FileTooLarge> { Attachments.checkLength(size, 1) }
        }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "empty.txt", byteArrayOf()) }
        assertEquals(1048576, Attachments.read(ByteArray(1048576).inputStream(), 1).size)
    }

    @Test fun safeNamesAndText() {
        val text = "plan".toByteArray()
        val name = "../folder\\. .. \"a\r\nb\u202E\u2028\u2066.TXT"
        assertEquals("ab.txt", Attachments.validate(id, name, text).name)
        val long = "a".repeat(139)
        assertEquals("$long.txt", Attachments.validate(id, long + "🙂".repeat(500) + ".txt", text).name)
    }

    @Test fun textAllowsComparisonsAndCodeSamples() {
        check("txt", "Keep HR<z during warmup. Use <b> for emphasis.".toByteArray(), "text/plain")
        check("txt", "Weekly plan:\nconst days = 7\nfunction weekly() { console.log(days) }".toByteArray(), "text/plain")
        check("csv", "actual,target,below\r\n5,8,=A2<B2\r\n".toByteArray(), "text/csv")
        check("csv", "snippet,days\nconst days = 7,7".toByteArray(), "text/csv")
    }

    @Test fun textRejectsLeadingMarkupDocuments() {
        for (ext in listOf("txt", "csv")) {
            for (document in listOf("\uFEFF \r\n<HTML>", "  <!doctype html><html>", "<svg/>")) {
                assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.$ext", document.toByteArray()) }
            }
        }
    }

    @Test fun signatures() {
        check("txt", "ātāhua".toByteArray(), "text/plain")
        check("csv", "a,b".toByteArray(), "text/csv")
        for (target in listOf("xref\n0 1\n0000000000 65535 f ", "1 0 obj\n<</Type /XRef>>\nendobj")) {
            check("pdf", "%PDF-1.7\n$target\nstartxref\n9\n%%EOF".toByteArray(), "application/pdf")
        }
        for (body in listOf("notes", "xref\nstartxref\n9999999999", "notes\nstartxref\n9")) {
            assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.pdf", "%PDF-1.7\n$body\n%%EOF".toByteArray()) }
        }
        check("mp3", "ID3\u0004".toByteArray() + ByteArray(6), "audio/mpeg")
        check("mp3", byteArrayOf(-1, -5, -112) + ByteArray(8), "audio/mpeg")
        check("aac", byteArrayOf(-1, -15, 80) + ByteArray(4), "audio/aac")
        for (ext in listOf("m4a", "mp4")) check(ext, byteArrayOf(0, 0, 0, 16) + "ftypisom0000".toByteArray(),
            if (ext == "m4a") "audio/mp4" else "video/mp4")
        for (ext in listOf("ogg", "opus", "webm")) {
            val video = ext == "webm"
            val fixture = if (video) "tone.webm" else "tone.ogg"
            check(ext, javaClass.getResourceAsStream("/voice/$fixture")!!.readBytes(), if (video) "video/webm" else "audio/ogg")
        }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.pdf", "%PDF-1.7\n<html><script>alert(1)</script>%%EOF".toByteArray()) }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.webm", byteArrayOf(26, 69, -33, -93) + "webm".toByteArray()) }
        for (bad in listOf(byteArrayOf(-1), byteArrayOf(0))) {
            assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.txt", bad) }
        }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.exe", "text".toByteArray()) }
        assertFailsWith<FileTooLarge> { Attachments.read(ByteArray(1048577).inputStream(), 1) }
    }

    private fun zip(vararg entries: Pair<String, String>) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { z ->
            for ((name, text) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun expansionIncludesManifest() {
        val data = ByteArrayOutputStream()
        ZipOutputStream(data).use { zip ->
            zip.putNextEntry(ZipEntry("mimetype"))
            zip.write("application/vnd.oasis.opendocument.text".toByteArray())
            zip.putNextEntry(ZipEntry("content.xml"))
            val block = ByteArray(65536)
            repeat(2048) { zip.write(block) }
        }
        assertFailsWith<UnsupportedFile> { Attachments.validate(id, "plan.odt", data.toByteArray()) }
    }

    @Test fun documents() {
        for ((ext, kind) in mapOf("odt" to "text", "ods" to "spreadsheet", "odp" to "presentation")) {
            val type = "application/vnd.oasis.opendocument.$kind"
            check(ext, zip("mimetype" to type, "content.xml" to "<doc/>"), type)
            assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.$ext", zip("mimetype" to "wrong", "content.xml" to "")) }
        }
        for ((ext, kind, part) in listOf(Triple("docx", "wordprocessingml.document", "word/document.xml"),
            Triple("xlsx", "spreadsheetml.sheet", "xl/workbook.xml"), Triple("pptx", "presentationml.presentation", "ppt/presentation.xml"))) {
            val type = "application/vnd.openxmlformats-officedocument.$kind"
            val xml = """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/$part" ContentType="$type.main+xml"/></Types>"""
            check(ext, zip("[Content_Types].xml" to xml, part to "<doc/>"), type)
            assertFailsWith<UnsupportedFile> { Attachments.validate(id, "a.$ext", zip("[Content_Types].xml" to xml, "other" to "")) }
        }
    }
}
