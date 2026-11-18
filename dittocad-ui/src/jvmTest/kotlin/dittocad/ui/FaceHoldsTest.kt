package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Faces held to faces from the selection's actions, their distance typed on the model and held through what changes
 * before them; and a face's own size no number drives set by moving the face it ends on.
 */
class FaceHoldsTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun Session.flat(normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    @Test
    fun aDistanceHeldBetweenTopAndBottomIsTypedOnTheModelAndHoldsThroughAChangedHeight() {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), session.flat(Vec3.Z))))
        assertFalse(workspace.runsOnPicks(Commands.MAKE_PARALLEL), "parallel already")
        assertTrue(workspace.runCommand(Commands.HOLD_DISTANCE))
        val held = session.part.features.last()
        assertEquals("20 mm", assertIs<FaceConstraintFeature>(held.definition).distance, "held where it is")
        assertEquals(Opening(held.id, SizeField.DISTANCE), session.view.opening, "open to type")
        val drawn = assertNotNull(heldSize(held.definition as FaceConstraintFeature, session.view.shown), "drawn between the faces")
        assertIs<Annotation.Span>(drawn.annotation)
        // Typed into the distance drawn between the two faces picked, it is the constraint's to set.
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), session.flat(Vec3.Z))))
        relationSizes(session).single { it.first.label == RelationKind.BETWEEN_PLANES.label }.second("30 mm")
        assertEquals("30 mm", (session.part.features.last().definition as FaceConstraintFeature).distance)
        assertEquals(40.0 * 30.0 * 30.0, session.volume(), 1e-6)
        session.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "50 mm")) }
        assertEquals(40.0 * 30.0 * 30.0, session.volume(), 1e-6, "the block made taller, its top still held 30 up")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun aTurnedTopMadeParallelToTheBottomIsLevelAgain() {
        val about = TurnAxis.Edge(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val session = Session(block.adding("tilt", FaceTurnFeature(FaceReference("F1.top"), about, "10 deg")).first, "tilted")
        val top = session.view.shown.faces.single { it.face.name.value == "F1.top" }
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), top)))
        assertFalse(Workspace(session).runsOnPicks(Commands.HOLD_DISTANCE), "no one distance between faces that lean")
        assertTrue(Workspace(session).runCommand(Commands.MAKE_PARALLEL))
        assertEquals(emptyList(), session.evaluation.problems)
        val level = session.view.shown.faces.single { it.face.name.value == "F1.top" }.face.surface as Plane
        assertEquals(1.0, abs(level.frame.z dot Vec3.Z), 1e-9)
    }

    @Test
    fun aFacesOwnSizeIsSetByMovingTheFaceItEndsOn() {
        val session = Session(block, "block")
        val top = session.flat(Vec3.Z)
        // Across the top from the front to the back, 30 long.
        val across = Annotation.Span(Vec3(5.0, 0.0, 20.0), Vec3(5.0, 30.0, 20.0), null, "30 mm")
        val size = assertNotNull(session.faceSpanSize(top, across, 0), "the back ends it, and moves")
        session.setFaceSpan(top, size, "35 mm")
        assertEquals(40.0 * 35.0 * 20.0, session.volume(), 1e-6, "the back moved out 5, through the rectangle's size")
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
