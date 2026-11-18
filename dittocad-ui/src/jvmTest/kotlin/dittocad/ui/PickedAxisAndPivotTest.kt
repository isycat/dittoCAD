package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * A rotation is about an axis picked: a face's rings rotate it about an edge clicked, kept as that edge, and the move
 * tool rotates about a pivot picked, a point, which sets where what moves stands, its location and rotation.
 */
class PickedAxisAndPivotTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = BodyId("F1")

    private fun drag(handle: Handle, degrees: Double) {
        sample.beginGesture()
        sample.dragTo(null, checkNotNull(handle.drag(degrees)))
        sample.endGesture()
    }

    @Test
    fun aFaceRotatedAboutAnEdgeClickedKeepsThatEdgeAsItsAxis() {
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.top" }
        sample.view.select(Selection.Faces(listOf(top)))
        assertEquals(true, workspace.runKeys("R"))
        val edge = Pickables(sample.view.shown).edges.map { it.key }
            .first { it.body == "F1" && top.face.name in it.faces && it.edge.curve is dittocad.kernel.geometry.Line }
        assertEquals(true, sample.turnsAboutClicked(Pick.OnEdge(edge)), "the edge clicked is the axis")
        val ring = sample.faceRingsOf(sample.scene.faces.first { it.face.name == top.face.name }).single()
        drag(ring, 10.0)
        val rotation = sample.part.feature(FeatureId("F1")).faceRotations.single()
        assertIs<RotationAxis.Edge>(rotation.about, "about the edge, which it follows")
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    /** The face's rings drawn about the edge picked, frame after frame, as the window draws them. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun theRingAboutAnEdgePickedIsDrawn() = runComposeUiTest {
        setContent { App(workspace) }
        waitForIdle()
        val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.top" }
        runOnIdle { sample.view.select(Selection.Faces(listOf(top))) }
        runOnIdle { assertEquals(true, workspace.runKeys("R")) }
        waitForIdle()
        val edge = Pickables(sample.view.shown).edges.map { it.key }
            .first { it.body == "F1" && top.face.name in it.faces && it.edge.curve is dittocad.kernel.geometry.Line }
        runOnIdle { assertEquals(true, sample.turnsAboutClicked(Pick.OnEdge(edge))) }
        waitForIdle()
        runOnIdle { assertEquals(true, sample.turnPickedFace(0, 10.0), "the ring about the edge turns it") }
        waitForIdle()
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    @Test
    fun theMoveToolRotatesAboutAPivotPickedAndKeepsItsOrigin() {
        sample.view.select(Selection.Body(plate))
        assertEquals(true, workspace.runKeys("R"))
        val before = sample.evaluation.bodies.getValue(plate).bounds
        val count = sample.part.features.size
        sample.pivotTo(before.min)
        val (_, rings) = assertNotNull(sample.toolHandles())
        val aboutZ = rings.first { kotlin.math.abs(it.direction.z) > 0.999 }
        assertEquals(0.0, (aboutZ.at - before.min).length, 1e-9, "the rings stand at the pivot")
        assertEquals(true, sample.turnMoveRing(Vec3.Z, 90.0), "the ring about Z turns it")
        sample.applyMove()
        val after = sample.evaluation.bodies.getValue(plate).bounds
        // A quarter about Z through the plate's corner: its corner stays, and it lies across the other way.
        val corner = Vec3(before.min.x, before.min.y, before.min.z)
        assertEquals(before.max.y - before.min.y, after.max.x - after.min.x, 1e-6)
        assertEquals(before.max.x - before.min.x, after.max.y - after.min.y, 1e-6)
        assertEquals(
            true,
            (after.min - corner).length < 1e-6 || (Vec3(after.max.x, after.min.y, after.min.z) - corner).length < 1e-6,
            "the corner picked stays where it is: $after",
        )
        assertEquals(count, sample.part.features.size, "nothing added: the pivot is the tool's, never kept")
        assertEquals("90 deg", sample.part.feature(FeatureId("F1")).rotation[2].trim(), "in its rotation")
    }
}
