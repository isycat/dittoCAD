package dittocad.desktop

import dittocad.ui.SampleModel
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.selectHoleWall
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** The window's content drawn off-screen, as the snapshot task draws it. */
class SnapshotTest {
    @Test
    fun theWindowContentRendersOffScreen() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        selectHoleWall(sample)
        val file = File(System.getProperty("java.io.tmpdir"), "dittocad-snapshot-test.png")
        writeSnapshot(workspace, file, width = 1200, height = 760)
        assertTrue(file.length() > 10_000, "the snapshot is ${file.length()} bytes")
        file.delete()
    }
}
