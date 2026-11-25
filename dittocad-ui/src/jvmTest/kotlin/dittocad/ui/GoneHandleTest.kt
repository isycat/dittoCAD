package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A press where a handle stood, the handle no longer shown (nothing picked any more), is the model's, whether or not a
 * frame has been drawn since: the handles drawn last are only what the next frame replaces. Support Wabeco,
 * 2026-11-25: the window check picked a face, picked nothing and dragged where the face's handle had stood, and the
 * view did not turn while the window's frames came late.
 */
@OptIn(ExperimentalTestApi::class)
class GoneHandleTest {
    private val cylinder = Solids.cylinder(10.0, 40.0, "cylinder", Frame.WORLD).orThrow()
    private val session = Session(
        StepDocuments.read(StepExport.write("cylinder", listOf(StepSolid("cylinder", cylinder)), "2026-11-25T00:00:00"), "cylinder.step")
            .document,
        "cylinder",
    )

    @Test
    fun aPressWhereAHandleNoLongerShownStoodIsTheModels() = uiTest {
        val top = session.scene.faces.first { face ->
            face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
        }
        session.view.select(top)
        val handles = assertNotNull(handlesShown(session)).second
        val seen = Seen(session.view.camera, SIZE, SIZE)
        val drawn = with(density) { drawnHandles(handles, seen) }
        val grip = drawn.single().grip
        // The handles as the last frame composed them, with the face picked.
        val grips = HandleGrips().apply { now = Grips({ drawn }, HandleActions(set = {}, pick = {})) { seen } }
        var under: PointerStep? = null
        setContent {
            Box(Modifier.size(with(density) { SIZE.toDp() }).testTag("view").handleGrips(session, grips)) {
                Box(Modifier.size(with(density) { SIZE.toDp() }).pointerPresses(Unit) { if (it.kind == StepKind.PRESS) under = it })
            }
        }
        waitForIdle()
        // Nothing picked now, no frame drawn since: the handle is gone, though the grips still hold it.
        session.view.select(Selection.Empty)
        onNodeWithTag("view").performMouseInput {
            moveTo(grip)
            press()
            release()
        }
        assertEquals(false, assertNotNull(under, "the press reached the model").consumed, "no handle took it")
        assertNull(session.view.dragging, "no handle held")
    }

    private companion object {
        const val SIZE = 400
    }
}
