package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.sphere
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.Snap
import dittocad.model.evaluation.SnapScope
import dittocad.model.evaluation.Snapping
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.laidOut
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Joints inferred from geometry as a part is dragged (the brief: "infer relationships from geometry, constrained
 * dragging, alignment"): a face come near a face it fits takes the part there, turned to fit, and that joint is offered.
 */
class SnapTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A 40 x 40 x 10 plate, its corner at the origin, with a hole of radius 5 through its middle; and [second] as part two. */
    private fun document(second: (dittocad.model.document.Part) -> dittocad.model.document.Part): Document {
        val plate = Document().updatingPart(p1) { part ->
            part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
                .adding(
                    "hole",
                    ExtrudeFeature(
                        ProfileDefinition.Circle("5 mm"),
                        "-20 mm",
                        origin = listOf("20 mm", "20 mm", "15 mm"),
                        operation = Operation.Cut(),
                    ),
                ).first
        }
        val (two, other) = plate.addingPart("Second")
        return two.updatingPart(other, second)
    }

    /** A 10 x 10 x 10 block, its corner at its origin. */
    private fun block() = document { it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }

    /** A pin of radius 5 and 30 long standing up from its origin. */
    private fun pin() = document { it.adding("pin", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm")).first }

    /** [document] with part two placed by [at], dragged by its point [grabbed] to where it stands, snapping within [reach]. */
    private fun snapped(document: Document, at: Transform, grabbed: Vec3, reach: Double = 3.0): Snap? {
        val placed = Joining.placing(document, mapOf(p2 to at))
        return Snapping.snapped(
            placed,
            { Evaluator().evaluate(placed.part(it)).bodies.values },
            emptyMap(),
            Pull(p2, grabbed, at.point(grabbed)),
            reach,
            { _, _ -> Vec3.ZERO },
        )
    }

    private fun near(a: Vec3, b: Vec3) = (a - b).length < 1e-6

    @Test
    fun aBlockDraggedTiltedJustAboveThePlateSnapsFlatOnItAndOffersAMate() {
        // Turned 5 degrees about X and held 1.5 mm above the plate's top.
        val at = Transform.translation(Vec3(15.0, 15.0, 11.5)) after Transform.rotation(Vec3.X, 5.0 * PI / 180.0)
        val snap = assertNotNull(snapped(block(), at, Vec3(5.0, 5.0, 5.0)))
        assertEquals(JointKind.MATE, snap.joint.holds)
        assertEquals(p1, snap.joint.a.part, "the face it came to is the joint's first end")
        val placed = snap.placements.getValue(p2)
        listOf(Vec3.ZERO, Vec3(10.0, 0.0, 0.0), Vec3(0.0, 10.0, 0.0), Vec3(10.0, 10.0, 0.0)).forEach { corner ->
            assertEquals(10.0, placed.point(corner).z, 1e-6, "its underside flat on the plate's top: ${placed.point(corner)}")
        }
        assertEquals(Transform.IDENTITY, snap.placements.getValue(p1), "the plate stays where it is")
    }

    @Test
    fun aBlockDraggedFarAboveThePlateSnapsToNothing() {
        assertNull(snapped(block(), Transform.translation(Vec3(15.0, 15.0, 25.0)), Vec3(5.0, 5.0, 5.0)))
    }

    @Test
    fun aBlockTurnedFarFromFacingThePlateSnapsToNothing() {
        // Its underside turned 40 degrees from the plate's top, only just above it.
        val at = Transform.translation(Vec3(15.0, 15.0, 11.0)) after Transform.rotation(Vec3.X, 40.0 * PI / 180.0)
        assertNull(snapped(block(), at, Vec3(5.0, 5.0, 5.0))?.takeIf { it.joint.holds == JointKind.MATE })
    }

    @Test
    fun aPinDraggedLeaningAndOffTheHolesAxisSnapsIntoItAndOffersConcentric() {
        // Leaning 8 degrees and 2 mm off the hole's axis, through the plate.
        val at = Transform.translation(Vec3(22.0, 20.0, -5.0)) after Transform.rotation(Vec3.Y, 8.0 * PI / 180.0)
        val snap = assertNotNull(snapped(pin(), at, Vec3(0.0, 0.0, 15.0)))
        assertEquals(JointKind.CONCENTRIC, snap.joint.holds)
        val placed = snap.placements.getValue(p2)
        listOf(Vec3.ZERO, Vec3(0.0, 0.0, 30.0)).forEach { end ->
            val point = placed.point(end)
            assertTrue(near(Vec3(point.x, point.y, 0.0), Vec3(20.0, 20.0, 0.0)), "on the hole's axis: $point")
        }
    }

    @Test
    fun aBallDraggedNearAnotherSnapsToItsCentreAndOffersABallJoint() {
        val start = document { it.adding("ball", sphere("3 mm")).first }
            .updatingPart(p1) { it.adding("knob", sphere("4 mm", listOf("20 mm", "20 mm", "40 mm"))).first }
        val snap = assertNotNull(snapped(start, Transform.translation(Vec3(21.0, 20.5, 40.0)), Vec3.ZERO))
        assertEquals(JointKind.BALL, snap.joint.holds)
        assertTrue(near(snap.placements.getValue(p2).point(Vec3.ZERO), Vec3(20.0, 20.0, 40.0)), "its centre on the knob's")
    }

    @Test
    fun facesAlreadyJoinedAreNotSnappedToAgain() {
        val at = Transform.translation(Vec3(15.0, 15.0, 11.5))
        val first = assertNotNull(snapped(block(), at, Vec3(5.0, 5.0, 5.0)))
        val joinedDocument = block().copy(joints = listOf(first.joint))
        val again =
            snapped(
                joinedDocument,
                Joining.placing(joinedDocument, first.placements).let {
                    Joining.placementOf(it, p2)
                },
                Vec3(5.0, 5.0, 5.0),
            )
        assertTrue(again == null || again.joint.a != first.joint.a || again.joint.b != first.joint.b, "not the same faces again: $again")
    }

    @Test
    fun aPinLaidDownJustAboveThePlateSnapsToRestOnItAndOffersTangent() {
        // Lying along X, a little tilted, its side 1.5 mm above the plate's top.
        val at = Transform.translation(Vec3(5.0, 10.0, 16.5)) after Transform.rotation(Vec3.Y, (90.0 + 4.0) * PI / 180.0)
        val snap = assertNotNull(snapped(pin(), at, Vec3(0.0, 0.0, 15.0)))
        assertEquals(JointKind.TANGENT, snap.joint.holds)
        val placed = snap.placements.getValue(p2)
        listOf(Vec3.ZERO, Vec3(0.0, 0.0, 30.0)).forEach { end ->
            assertEquals(15.0, placed.point(end).z, 1e-6, "its axis a radius above the plate's top: ${placed.point(end)}")
        }
    }

    /**
     * Owner, 2026-11-26 (PERF-57): a drag weighs only the faces near each other, never every face of the part against
     * every face near it, and looks only at the faces of the parts near it that are near its own. A block over one corner
     * of a plate holed 20 by 20 times: of its faces and the plate's 400 holes, the faces looked at and the pairs weighed
     * are those within reach of each other, counted, never timed.
     */
    @Test
    fun aBlockOverAPlateOfManyHolesWeighsOnlyTheFacesNearIt() {
        val holed = Document().updatingPart(p1) { part ->
            val (plate, _) = part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("400 mm", "400 mm"), "10 mm"))
            val (cut, hole) = plate.adding(
                "hole",
                ExtrudeFeature(
                    ProfileDefinition.Circle("2 mm"),
                    "-20 mm",
                    origin = listOf("10 mm", "10 mm", "15 mm"),
                    operation = Operation.Cut(),
                ),
            )
            cut.adding(
                "holes",
                PatternFeature(hole, Placement.Along(Axis.X, "20 mm"), "20", Operation.Cut(), across = Across(Axis.Y, "20 mm", "20")),
            ).first
        }
        val (two, other) = holed.addingPart("Block")
        val document = two.updatingPart(other) {
            it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        }
        val placed = Joining.placing(document, mapOf(p2 to Transform.translation(Vec3(15.0, 15.0, 11.5))))
        val bodies = placed.parts.associate { it.id to Evaluator().evaluate(it).bodies.values }
        val plateFaces = bodies.getValue(p1).sumOf { it.solid.faces.size }
        val blockFaces = bodies.getValue(p2).sumOf { it.solid.faces.size }
        assertTrue(plateFaces > HOLES, "the plate holed: $plateFaces faces")
        val scope = SnapScope(placed, bodies::getValue, p2)
        val pull = Pull(p2, Vec3(5.0, 5.0, 5.0), Vec3(20.0, 20.0, 16.5))
        val (before, seenBefore) = Snapping.pairsWeighed to Snapping.facesSeen
        val snap = Snapping.snapped(placed, { bodies.getValue(it) }, emptyMap(), pull, 3.0, scope = scope)
        assertEquals(JointKind.MATE, assertNotNull(snap).joint.holds, "flat on the plate")
        val weighed = Snapping.pairsWeighed - before
        assertTrue(weighed <= blockFaces * NEAR_FACES, "$weighed pairs weighed of ${blockFaces * plateFaces}")
        // Only the plate's faces near the block are looked at, found in the trees the drag keeps of its faces by kind.
        val seen = Snapping.facesSeen - seenBefore
        assertTrue(seen <= blockFaces + NEAR_FACES, "$seen faces looked at of ${blockFaces + plateFaces}")
        // The trees are made once a drag: the next step indexes nothing again.
        val indexed = scope.facesIndexed
        assertEquals(blockFaces + plateFaces, indexed, "each body's faces put in its trees once")
        Snapping.snapped(placed, { bodies.getValue(it) }, emptyMap(), pull, 3.0, scope = scope)
        assertEquals(indexed, scope.facesIndexed, "a second step indexes nothing")
    }

    /**
     * Owner, 2026-11-26 (PERF-57): narrowing what a drag looks at changes nothing it finds. Blocks, a pin and a ball
     * dragged to many places and turns over a holed plate, a block beside it and a plate joined to it, each step kept in
     * one scope as a drag keeps it: every snap is the one weighing every pair of faces found, joint and placements.
     */
    @Test
    fun aNarrowedDragSnapsExactlyAsWeighingEveryPairDid() {
        val plate = document { it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
        val (more, beside) = plate.addingPart("Beside")
        val crowded = more.updatingPart(beside) {
            it.adding(
                "beside",
                ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "40 mm"), "12 mm", origin = listOf("41 mm", "0 mm", "0 mm")),
            ).first
        }
        val joinedToo = crowded.copy(
            joints = listOf(
                dittocad.model.document.Joint(
                    "held",
                    dittocad.model.document.PartFace(p1, dittocad.model.document.FaceReference("F1.top")),
                    dittocad.model.document.PartFace(beside, dittocad.model.document.FaceReference("F1.top")),
                    JointKind.PARALLEL,
                ),
            ),
        )
        val balls = document { it.adding("ball", sphere("3 mm")).first }
            .updatingPart(p1) { it.adding("knob", sphere("4 mm", listOf("20 mm", "20 mm", "12 mm"))).first }
        val documents = listOf(block(), pin(), crowded, joinedToo, balls)
        val places = listOf(-3.0, 5.0, 15.0, 20.0, 29.0, 36.0, 41.0).flatMap { x ->
            listOf(-2.0, 15.0, 20.0, 33.0).flatMap { y ->
                listOf(9.0, 10.5, 12.0).flatMap { z -> listOf(0.0, 4.0, 90.0).map { degrees -> Vec3(x, y, z) to degrees } }
            }
        }
        var compared = 0
        var snapped = 0
        for (document in documents) {
            // What each part makes does not hang on where it is placed: made once a document.
            val bodies = document.parts.associate { it.id to Evaluator().evaluate(it).bodies.values }
            for ((where, degrees) in places) {
                if (snapsAsEveryPair(document, bodies, where, degrees)) snapped++
                compared++
            }
        }
        assertTrue(snapped > compared / 10, "enough of them snap to tell: $snapped of $compared")
    }

    /**
     * Whether [document]'s part 2, dragged to [where] turned [degrees] about X, snaps at all; failing where it snaps
     * otherwise than weighing every pair does.
     */
    private fun snapsAsEveryPair(document: Document, bodies: Map<PartId, Collection<Volume>>, where: Vec3, degrees: Double): Boolean {
        val at = Transform.translation(where) after Transform.rotation(Vec3.X, degrees * PI / 180.0)
        val placed = Joining.placing(document, mapOf(p2 to at))
        val grabbed = Vec3(2.0, 2.0, 2.0)
        val pull = Pull(p2, grabbed, at.point(grabbed))
        val scope = SnapScope(placed, bodies::getValue, p2)
        val narrowed = Snapping.snapped(placed, { bodies.getValue(it) }, emptyMap(), pull, 3.0, scope = scope)
        val every = EveryPairSnapping.snapped(placed, { bodies.getValue(it) }, emptyMap(), pull, 3.0)
        assertEquals(every?.joint, narrowed?.joint, "the same joint at $where turned $degrees")
        assertEquals(every?.placements, narrowed?.placements?.let { placed.placedAs(it) }, "the same placements at $where turned $degrees")
        return every != null
    }

    private companion object {
        const val HOLES = 400

        // The plate's own faces and the holes within reach of a face of the block, at most.
        const val NEAR_FACES = 30
    }
}
