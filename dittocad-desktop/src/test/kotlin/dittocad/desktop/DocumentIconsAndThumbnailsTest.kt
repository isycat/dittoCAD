package dittocad.desktop

import dittocad.art.DocumentIconArt
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DocumentIconsAndThumbnailsTest {
    private fun sampleMark(): BufferedImage = BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        g.color = Color(0xA8, 0x78, 0xFF)
        g.fillOval(16, 16, 96, 96)
        g.dispose()
    }

    @Test
    fun documentIconArtWritesLightFoldedPageInAllFormats() {
        val dir = Files.createTempDirectory("dittocad-doc-icons").toFile()
        try {
            DocumentIconArt.writeAll(sampleMark(), dir, "dittoCAD")
            val ico = dir.resolve("dittoCAD-doc.ico")
            val icns = dir.resolve("dittoCAD-doc.icns")
            val png = dir.resolve("dittoCAD-doc.png")
            assertTrue(ico.isFile && ico.length() > 1000)
            assertTrue(icns.isFile && icns.readBytes().take(4).map { it.toInt().toChar() }.joinToString("") == "icns")
            assertTrue(png.isFile && png.length() > 1000)

            val rendered = DocumentIconArt.render(sampleMark(), 256)
            val corner = rendered.getRGB(2, 2) ushr 24
            assertEquals(0, corner, "canvas outside page stays transparent")
            val sheetRgb = rendered.getRGB(50, 40)
            val r = (sheetRgb ushr 16) and 0xFF
            val g = (sheetRgb ushr 8) and 0xFF
            val b = sheetRgb and 0xFF
            assertTrue(r > 235 && g > 235 && b > 240, "sheet uses light paper tone: rgb=($r,$g,$b)")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun launchParsesThumbnailArguments() {
        val launch = Launch.of(arrayOf("--thumbnail", "part.dittocad", "out.png", "384"))
        assertEquals(Launch.Thumbnail("part.dittocad", "out.png", 384), launch.thumbnail)
        assertTrue(launch.files.isEmpty())

        val defaultSize = Launch.of(arrayOf("--thumbnail", "part.step", "out.png"))
        assertEquals(Launch.Thumbnail("part.step", "out.png", Launch.DEFAULT_THUMBNAIL_SIZE), defaultSize.thumbnail)
    }

    @Test
    fun windowsEntriesPointToDocumentIconAndThumbnailProvider() {
        val exe = File("C:\\ditto\\dittoCAD.exe")
        val docIcon = File("C:\\ditto\\dittoCAD-doc.ico")
        val dll = File("C:\\ditto\\toolkit-thumbnailer.dll")
        val entries = WindowsFileOpeners.desiredEntries(exe, docIcon, dll)
        val map = entries.associate { (k, n, v) -> (k to n) to v }

        assertEquals("\"${docIcon.absolutePath}\",0", map["Software\\Classes\\Isycat.dittoCAD.Document\\DefaultIcon" to ""])
        assertEquals(
            "\"${exe.absolutePath}\" --thumbnail \"%1\" \"%2\" %3",
            map["Software\\Classes\\Isycat.dittoCAD.Document\\ThumbnailCommand" to ""],
        )
        assertEquals(
            WindowsFileOpeners.THUMBNAIL_CLSID,
            map["Software\\Classes\\.dittocad\\ShellEx\\${WindowsFileOpeners.THUMBNAIL_SHELLEX}" to ""],
        )
        assertEquals(
            WindowsFileOpeners.THUMBNAIL_CLSID,
            map["Software\\Classes\\.step\\ShellEx\\${WindowsFileOpeners.THUMBNAIL_SHELLEX}" to ""],
        )
        assertEquals(
            dll.absolutePath,
            map["Software\\Classes\\CLSID\\${WindowsFileOpeners.THUMBNAIL_CLSID}\\InprocServer32" to ""],
        )
    }

    @Test
    fun linuxMimeAndThumbnailerEntriesCoverAllCadTypes() {
        val launcher = Path.of("/opt/dittoCAD/bin/dittoCAD")
        val helper = Path.of("/home/u/.local/share/ditto/toolkit-thumbnailer")
        val mime = LinuxFileOpeners.mimeXml()
        assertTrue("<icon name=\"dittocad-document\"/>" in mime)
        assertTrue("<glob pattern=\"*.dittocad\"/>" in mime)
        assertTrue("<glob pattern=\"*.step\"/>" in mime)
        assertTrue("<glob pattern=\"*.stepx\"/>" in mime)

        val thumb = LinuxFileOpeners.thumbnailerEntry(launcher, helper)
        assertTrue("MimeType=application/x-dittocad;model/step;application/x-dittocad-stepx;" in thumb)
        assertTrue("%i %o %s" in thumb)
    }

    @Test
    fun thumbnailCacheWritesDeterministicEntry() {
        val dir = Files.createTempDirectory("dittocad-thumb-cache")
        try {
            val sample = dir.resolve("bracket.dittocad").also { Files.writeString(it, "version: 1\n") }
            val cache = dir.resolve("cache")
            val written = CadThumbnailCache.put(sample, byteArrayOf(1, 2, 3, 4), cacheDir = cache)
            assertNotNull(written)
            assertEquals(CadThumbnailCache.entryFor(sample, cacheDir = cache), written)
            assertTrue(Files.isRegularFile(written))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
