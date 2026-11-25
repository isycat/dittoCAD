package dittocad.ui

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.alone
import dittocad.model.document.rotatingFace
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
 * Faces linked to faces from the selection's actions (Model: links), their distance typed on the model and kept through
 * what changes before them; parallel, concentric and tangent faces kept so as what they are linked to moves; never an
 * element of their own. And a face's own size no number drives set by moving the face it ends on.
 */
class FaceToFaceLinksTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun Session.flat(normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    // A 60 x 40 x 10 plate, a hole of radius 5 through it at (20, 20) and one of radius 3 at (40, 25).
    private val plate = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first
        .adding("hole", hole("5 mm", "20 mm", "20 mm")).first
        .adding("pin", hole("3 mm", "40 mm", "25 mm")).first

    // The same plate with the wider hole a counterbore 5 deep from the top.
    private val counterbored = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first
        .adding("hole", hole("5 mm", "20 mm", "20 mm", "-10 mm")).first
        .adding("pin", hole("3 mm", "40 mm", "25 mm")).first

    private fun hole(radius: String, x: String, y: String, depth: String = "-20 mm") =
        ExtrudeFeature(ProfileDefinition.Circle(radius), depth, origin = listOf(x, y, "15 mm"), operation = Operation.Cut())

    private fun Session.wall(radius: Double): FaceKey =
        view.shown.faces.single { (it.face.surface as? Cylinder)?.radius?.let { r -> abs(r - radius) < 1e-9 } == true }

    private fun Session.noConstraintRows() =
        assertTrue(part.features.none { it.definition is FaceConstraintFeature }, "no element for a dependency")

    @Test
    fun aDistanceLinkedBetweenTopAndBottomIsTypedOnTheModelAndKeptThroughAChangedHeight() {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), session.flat(Vec3.Z))))
        assertFalse(workspace.runsOnPicks(Commands.MAKE_PARALLEL), "parallel already")
        assertTrue(workspace.runCommand(Commands.LINK_DISTANCE))
        // The top's extension follows the bottom, standing off it as far as it is now.
        val link = session.document.snapLinks.single()
        assertEquals("20 mm", link.offset, "linked where it is")
        session.noConstraintRows()
        // Typed into the distance drawn between the two faces picked, it is the link's to set.
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), session.flat(Vec3.Z))))
        relationSizes(session).single { it.first.label == RelationKind.BETWEEN_PLANES.label }.second("30 mm")
        assertEquals("30 mm", session.document.snapLinks.single().offset)
        assertEquals(40.0 * 30.0 * 30.0, session.volume(), 1e-6)
        session.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "50 mm")) }
        assertEquals(40.0 * 30.0 * 30.0, session.volume(), 1e-6, "the block made taller, its top still 30 up")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun aTurnedTopMadeParallelToTheBottomIsLevelAgainAndStaysParallelAsTheBottomTurns() {
        val about = RotationAxis.Edge(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val session = Session(block.adding("tilt", FaceRotation(FaceReference("F1.top"), about, "10 deg").alone()).first, "tilted")
        val top = { session.view.shown.faces.single { it.face.name.value == "F1.top" } }
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), top())))
        assertFalse(Workspace(session).runsOnPicks(Commands.LINK_DISTANCE), "no one distance between faces that lean")
        assertTrue(Workspace(session).runCommand(Commands.MAKE_PARALLEL))
        assertEquals(emptyList(), session.evaluation.problems)
        session.noConstraintRows()
        assertTrue(session.document.snapLinks.single().parallel, "a parallel link")
        assertEquals(1.0, abs((top().face.surface as Plane).frame.z dot Vec3.Z), 1e-9, "level")
        // The bottom tilted about its own edge: the top follows it.
        val bottom = FaceReference("F1.bottom")
        val edge = RotationAxis.Edge(EdgeReference(bottom, FaceReference("F1.side1")))
        session.change(session.part.rotatingFace(FaceRotation(bottom, edge, "7 deg"), null))
        assertEquals(emptyList(), session.evaluation.problems)
        val under = session.view.shown.faces.single { it.face.name.value == "F1.bottom" }.face.surface as Plane
        assertTrue(abs(under.frame.z dot Vec3.Z) < 1.0 - 1e-6, "the bottom leans")
        assertEquals(1.0, abs((top().face.surface as Plane).frame.z dot under.frame.z), 1e-9, "the top stays parallel to it")
    }

    @Test
    fun aCounterboreMadeConcentricWithAHoleIsLinkedToItsCentreAndFollowsIt() {
        val session = Session(counterbored, "plate")
        session.view.select(Selection.Faces(listOf(session.wall(3.0), session.wall(5.0))))
        assertTrue(Workspace(session).runCommand(Commands.MAKE_CONCENTRIC))
        assertEquals(emptyList(), session.evaluation.problems)
        session.noConstraintRows()
        assertIs<Anchor.Centre>(session.document.snapLinks.single().to)
        val axis = { (session.wall(5.0).face.surface as Cylinder).frame.origin }
        assertEquals(40.0, axis().x, 1e-9, "on the hole's axis")
        assertEquals(25.0, axis().y, 1e-9, "on the hole's axis")
        // A solid the move made wrong, a hole of the top lying in the counterbore's mouth and its shell inside out, is no answer.
        session.evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it), "a sound solid") }
        session.update(FeatureId("F3")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf("45 mm", "20 mm", "15 mm")))
        }
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(45.0, axis().x, 1e-6, "followed the hole")
        assertEquals(20.0, axis().y, 1e-6, "followed the hole")
    }

    @Test
    fun aHoleMadeConcentricWithAWiderHoleItWouldLieInsideSaysWhyAndStaysPut() {
        // Report 385: the narrow hole on the wide one's axis would hang wholly inside it.
        val session = Session(plate, "plate")
        session.view.select(Selection.Faces(listOf(session.wall(5.0), session.wall(3.0))))
        assertTrue(Workspace(session).runCommand(Commands.MAKE_CONCENTRIC))
        assertTrue("wholly inside" in assertNotNull(session.view.refused, "refused, saying why").message, "${session.view.refused}")
        assertTrue(session.document.snapLinks.isEmpty(), "not kept")
        assertEquals(40.0, (session.wall(3.0).face.surface as Cylinder).frame.origin.x, 1e-9, "left where it was")
    }

    @Test
    fun aFlatFaceAndAHoleCanBeMadeTangentButNotConcentric() {
        val session = Session(plate, "plate")
        val side = session.view.shown.faces.first { key ->
            key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(-Vec3.Y) < 1e-9
        }
        session.view.select(Selection.Faces(listOf(side, session.wall(5.0))))
        val workspace = Workspace(session)
        assertFalse(workspace.runsOnPicks(Commands.MAKE_CONCENTRIC), "a flat face has no axis")
        assertTrue(workspace.runCommand(Commands.MAKE_TANGENT))
        assertEquals(emptyList(), session.evaluation.problems)
        session.noConstraintRows()
        assertEquals(5.0, (session.wall(5.0).face.surface as Cylinder).frame.origin.y, 1e-6, "touching the front")
        assertEquals(60.0 * 40.0 * 10.0 - kotlin.math.PI * (25.0 + 9.0) * 10.0, session.volume(), 1e-6)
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
