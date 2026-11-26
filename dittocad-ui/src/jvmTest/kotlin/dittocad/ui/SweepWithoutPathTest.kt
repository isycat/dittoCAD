package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * BR-11 (app report 89): a sweep started from a face, waiting for the edges or curves it runs along, whose wait ends with
 * none picked is not left behind, failing for want of a path: it is taken back as if never made, by Escape, by a click
 * on nothing, or by the tool cancelled. One with its path picked stays.
 */
class SweepWithoutPathTest {
    private val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
    private val session = checkNotNull(workspace.front)
    private val before = session.part

    private fun startSweep() {
        val top = session.scene.faces.filter { makerOf(it.face.name).value == "F1" && it.face.surface is Plane }
            .maxBy { face -> face.face.edges.maxOf { it.startVertex.position.z } }
        session.sweepFrom(top, emptyList())
        assertNotNull(session.view.pickingCurves, "waiting for its path")
        assertTrue(session.part.features.any { it.definition is SweepFeature }, "made, waiting")
    }

    private fun assertTakenBack(how: String) {
        assertEquals(null, session.view.pickingCurves, "$how: no longer waiting")
        assertEquals(before, session.part, "$how: no sweep left without a path")
        assertTrue(session.evaluation.problems.isEmpty(), "$how: nothing failing: ${session.evaluation.problems}")
    }

    @Test
    fun escapeTakesBackASweepWithNoPath() {
        startSweep()
        assertTrue(workspace.runCommand(Commands.BACK), "Escape")
        assertTakenBack("Escape")
    }

    @Test
    fun cancellingTheToolTakesBackASweepWithNoPath() {
        startSweep()
        session.cancelTool()
        assertTakenBack("cancelled")
    }

    @Test
    fun leavingTheToolTakesBackASweepWithNoPath() {
        startSweep()
        session.leaveTool()
        assertTakenBack("left")
    }
}
