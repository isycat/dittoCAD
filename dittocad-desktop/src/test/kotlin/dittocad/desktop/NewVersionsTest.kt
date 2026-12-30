package dittocad.desktop

import com.isycat.editormodule.host.SessionHome
import dittocad.ui.DITTOCAD_UPDATES
import toolkit.files.Preferences
import toolkit.updates.UpdaterConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Only a release, run from its one file, is updated (tools/deploy/update-check.py updates one). */
class NewVersionsTest {
    private val home = SessionHome(Preferences(Files.createTempDirectory("versions")), null, null)

    @Test
    fun aBuildThatIsNoReleaseHasNoVersionAndIsNeverUpdated() {
        assertEquals("", DITTOCAD_UPDATES.version)
        assertNull(NewVersions.OWN.asked(home) {})
    }

    @Test
    fun aReleaseRunFromNoSingleFileIsNotUpdated() {
        val said = ArrayList<String>()
        assertNull(NewVersions(UpdaterConfig("isycat/dittoCAD", version = "1.0.0"), "1.0.0").asked(home) { said += it })
        assertEquals(listOf("no updates: dittoCAD runs from no single file, or is no release"), said)
    }
}
