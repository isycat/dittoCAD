package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 653, as the exe check `move-element-with-rotated-face` does it: a box's top rotated by its ring inside an
 * element, then the element moved by its arrow: the top keeps its tilt and moves as far as the element.
 */
@OptIn(ExperimentalTestApi::class)
class ElementCarriesRotationTest {
    private val session = Part().addingElement("element 1").let { (start, element) ->
        Session(
            Document.of(
                start.adding("Box", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm"), element = element).first,
            ),
            "box",
        )
    }
    private val workspace = Workspace(session)

    private fun top() = session.scene.faces.first { it.face.name.value.endsWith(".top") }

    private fun tilt(): Pair<Vec3, Vec3> {
        val face = top().face
        val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
        return (face.surface as Plane).frame.z.normalized() to
            corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size)
    }

    @Test
    fun anElementMovedCarriesItsFacesRotation() = runComposeUiTest {
        setContent { App(workspace) }
        waitForIdle()
        runOnIdle { session.view.select(Selection.Faces(listOf(top()))) }
        runOnIdle { assertTrue(workspace.runKeys("R")) }
        waitForIdle()
        runOnIdle { assertTrue(session.turnPickedFace(0, 8.0)) }
        waitForIdle()
        val (normal, middle) = tilt()
        assertTrue(kotlin.math.abs(normal.z) < 1 - 1e-9, "tilted: $normal")
        runOnIdle { session.view.select(Selection.Element(session.part.elements.single().id)) }
        runOnIdle { assertTrue(workspace.runKeys("M")) }
        waitForIdle()
        runOnIdle { assertTrue(session.dragMoveArrow(Vec3.X, 30.0), "an arrow along X") }
        runOnIdle { session.applyMove() }
        waitForIdle()
        val (after, at) = tilt()
        assertEquals(0.0, (after - normal).length, 1e-6, "the tilt kept")
        assertEquals(0.0, (at - middle - Vec3(30.0, 0.0, 0.0)).length, 1e-6, "moved with the element")
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
