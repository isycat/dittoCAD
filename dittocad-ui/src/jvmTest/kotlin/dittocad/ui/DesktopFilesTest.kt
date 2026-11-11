package dittocad.ui

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Parts' files on the desktop, written and read where they were saved, without a dialog. */
class DesktopFilesTest {
    @Test
    fun aPartIsWrittenWholeWhereItWasSavedAndReadBackByItsPlace() = runBlocking {
        val folder = Files.createTempDirectory("dittocad-files")
        try {
            val files = DesktopFiles { null }
            val place = folder.resolve("bracket.$PART_EXTENSION").toString()
            val saved = checkNotNull(files.write("{ }\n".encodeToByteArray(), "ignored", place))
            assertEquals("bracket", saved.name)
            assertEquals(place, saved.place)
            val read = files.read(place)
            assertEquals("{ }\n", read.text)
            assertEquals("bracket", read.name)
            assertEquals(listOf("bracket.$PART_EXTENSION"), folder.toFile().list()?.toList(), "nothing is left beside it")
            val gone = folder.resolve("gone.$PART_EXTENSION").toString()
            assertEquals("$gone is not there any more", assertFailsWith<FileFailure> { files.read(gone) }.message)
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
