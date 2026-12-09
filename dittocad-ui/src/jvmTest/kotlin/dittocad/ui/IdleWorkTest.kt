package dittocad.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Report 549. While nothing changes, the interface does nothing: frame after frame with nothing touched, no state is
 * written and the handles are not found again, whatever is picked or open (counted, never timed).
 */
@OptIn(ExperimentalTestApi::class)
class IdleWorkTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val session = Session(Part().adding("block", block).first, "block")

    private fun ComposeUiTest.assertAtRest(what: String) {
        repeat(SETTLE) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        val written = mutableListOf<String>()
        val watching = Snapshot.registerApplyObserver { changed, _ -> changed.forEach { written += it.toString().take(WRITTEN) } }
        val found = session.handlesKept.workedOut
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        watching.dispose()
        assertEquals(emptyList(), written.distinct(), "$what: state written at rest")
        assertEquals(found, session.handlesKept.workedOut, "$what: handles found again at rest")
    }

    @Test
    fun aPickedFaceAtRestDoesNothing() = uiTest {
        session.view.select(session.scene.faces.first { it.face.name.value == "F1.top" })
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        assertAtRest("a face picked")
    }

    @Test
    fun aFeatureOpenInItsContextAtRestDoesNothing() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        Workspace(session).runKeys("Enter")
        assertAtRest("the extrusion open")
    }

    private companion object {
        const val SETTLE = 30
        const val FRAMES = 120
        const val WRITTEN = 120
    }
}
