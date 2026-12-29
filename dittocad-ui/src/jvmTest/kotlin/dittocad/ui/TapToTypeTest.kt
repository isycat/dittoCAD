package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression case 629, a radius that could not be typed: a round face of
 * a solid read from a file, which no number sizes: a tap on its handle, or a click on its radius, opens the radius to
 * type, and the radius typed moves the face to it; a flat face's tap opens the distance it stands from where the file
 * put it, which moves the post's own top.
 */
@OptIn(ExperimentalTestApi::class)
class TapToTypeTest {
    private val session = Session(
        StepDocuments.read(
            StepExport.write("post", listOf(StepSolid("post", Solids.cylinder(RADIUS, HIGH, "post").orThrow())), "2026-11-18T00:00:00"),
            "post.step",
        ).document,
        "post",
    )

    private fun side() = session.scene.faces.single { it.face.surface is Cylinder }

    private fun top() = session.scene.faces.filter { it.face.surface is Plane }.maxBy { face ->
        face.face.edges.first().startVertex.position.z
    }

    private fun radius() = (side().face.surface as Cylinder).radius

    private fun height() = session.scene.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } }

    private fun ComposeUiTest.tapHandle(name: String = HandleName.FACE_MOVE) {
        onNodeWithTag("$DRAG_HANDLE:$name").performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.type(value: String) {
        val field = hasTestTag("$NUMBER_FIELD:${session.drivenShown()}") and hasAnyAncestor(hasTestTag(SIZE_EDITOR))
        typedIn(field).performTextReplacement(value)
        typedIn(field).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    private fun Session.drivenShown() = if (view.selection ==
        Selection.Faces(listOf(side()))
    ) {
        SizeField.RADIUS.label
    } else {
        HandleName.DISTANCE
    }

    @Test
    fun aTapOnARoundFacesHandleOpensItsRadiusToType() = uiTest {
        session.view.select(Selection.Faces(listOf(side())))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        tapHandle()
        type("45")
        assertEquals(45.0, radius(), 1e-6, "the face moved out to the radius typed")
        onNodeWithTag("$DRIVEN_SIZE:$FACE_RADIUS").performClick()
        waitForIdle()
        type("42")
        assertEquals(42.0, radius(), 1e-6, "moved once, its radius is typed again where it is drawn")
    }

    @Test
    fun aClickOnARoundFacesRadiusOpensItToType() = uiTest {
        session.view.select(Selection.Faces(listOf(side())))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:${HandleName.FACE_MOVE}").performClick()
        waitForIdle()
        type("30")
        assertEquals(30.0, radius(), 1e-6, "the face moved in to the radius typed")
    }

    @Test
    fun aTapOnAFlatFacesHandleOpensTheDistanceToMoveIt() = uiTest {
        session.view.select(Selection.Faces(listOf(top())))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        tapHandle(HandleName.DISTANCE)
        type("5")
        assertEquals(HIGH + 5.0, height(), 1e-6, "the top moved out by the distance typed")
        assertEquals(1, session.part.features.size, "the post's own top moved, nothing added (report 470)")
    }

    private companion object {
        const val RADIUS = 40.0
        const val HIGH = 20.0
    }
}
