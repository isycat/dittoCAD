package dittocad.model

import dittocad.constraints.Motion
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Parts joined by their faces: placed so each joint holds, the first part held kept as it stands, held through edits. */
class JointTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A 40 x 40 x 10 plate with a hole of radius 5 at its middle, and a pin of radius 5, 30 long, standing apart. */
    private fun document(): Document {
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
        val (two, pin) = plate.addingPart("Pin")
        return two.updatingPart(pin) { part ->
            part.adding("pin", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm"))).first
        }
    }

    private fun placed(document: Document) = Joining.placed(
        document,
        { part -> Evaluator().evaluate(document.part(part)).bodies.values },
        emptyMap(),
    )

    private fun round(document: Document, part: PartId) =
        Evaluator().evaluate(document.part(part)).solids.values.flatMap { it.faces }.first { it.surface is Cylinder }.name.value

    @Test
    fun aPinJoinedConcentricWithAHoleGoesIntoIt() {
        val start = document()
        val joint =
            Joint(
                "Pin in hole",
                PartFace(p1, FaceReference(round(start, p1))),
                PartFace(p2, FaceReference(round(start, p2))),
                JointKind.CONCENTRIC,
            )
        val joined = placed(start.copy(joints = listOf(joint)))
        assertEquals(emptyMap(), joined.problems)
        assertEquals(Transform.IDENTITY, joined.placements.getValue(p1), "the first part stays")
        val axis = joined.placements.getValue(p2).point(Vec3(100.0, 50.0, 0.0))
        val off = (axis - Vec3(20.0, 20.0, 0.0)).let { Vec3(it.x, it.y, 0.0) }
        // On the hole's axis, whichever way along it and round it it went.
        assertTrue(((axis - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "on the axis: $axis, $off")
        assertTrue(joined.freedom > 0, "it can still slide and turn on the axis")
    }

    @Test
    fun aPinsEndMatedToThePlatesTopStandsOnIt() {
        val start = document()
        val joint = Joint("On top", PartFace(p1, FaceReference("F1.top")), PartFace(p2, FaceReference("F1.bottom")), JointKind.MATE)
        val joined = placed(start.copy(joints = listOf(joint)))
        assertEquals(emptyMap(), joined.problems)
        val bottom = joined.placements.getValue(p2).point(Vec3(100.0, 50.0, 0.0))
        assertEquals(10.0, bottom.z, 1e-6, "its end on the plate's top")
        val up = joined.placements.getValue(p2).direction(Vec3.Z)
        assertEquals(1.0, up.z, 1e-6, "standing up from it")
    }

    @Test
    fun jointsThatCannotHoldTogetherEachNameTheOthersTheyCollideWith() {
        val start = document()
        val (top, bottom) = PartFace(p1, FaceReference("F1.top")) to PartFace(p2, FaceReference("F1.bottom"))
        val joints = listOf(
            Joint("On top", top, bottom, JointKind.MATE),
            Joint("Raised", top, bottom, JointKind.DISTANCE, value = "5 mm"),
        )
        val joined = placed(start.copy(joints = joints))
        assertEquals(
            "On top cannot hold together with Raised: no place of the parts satisfies them all",
            joined.problems.getValue(0).message,
        )
        assertTrue("On top" in joined.problems.getValue(1).message, joined.problems.getValue(1).message)
        assertEquals("change or remove one of On top and Raised", joined.problems.getValue(1).remedy)
    }

    @Test
    fun aJointTheOthersAlreadyHoldIsToldAsChangingNothing() {
        val start = document()
        val joints = listOf(
            Joint(
                "Pin in hole",
                PartFace(p1, FaceReference(round(start, p1))),
                PartFace(p2, FaceReference(round(start, p2))),
                JointKind.CONCENTRIC,
            ),
            Joint("Held", PartFace(p1, FaceReference("F1.top")), PartFace(p2, FaceReference("F1.bottom")), JointKind.FIXED),
        )
        // The pin put in the hole first, then held fast where it stands: the concentric joint holds nothing more.
        val inHole = placed(start.copy(joints = joints.take(1)))
        val joined = placed(Joining.placing(start, inHole.placements).copy(joints = joints))
        assertEquals(emptyMap(), joined.problems)
        assertEquals(setOf(0), joined.redundant, "the concentric joint changes nothing the fixed one does not")
    }

    @Test
    fun aJointToAFaceThatIsGoneSaysWhyAndPlacedPartsAreSavedAndReadBack() {
        val start = document()
        val joint = Joint("Lost", PartFace(p1, FaceReference("F9.top")), PartFace(p2, FaceReference("F1.bottom")), JointKind.MATE)
        val joined = placed(start.copy(joints = listOf(joint)))
        assertTrue("not there" in joined.problems.getValue(0).message)
        val moved = Joining.placing(start.copy(joints = listOf(joint)), mapOf(p2 to Transform.translation(Vec3(1.0, 2.0, 3.0))))
        val read = DocumentFormat.decode(DocumentFormat.encode(moved))
        assertEquals(moved.joints, read.joints)
        assertEquals(Vec3(1.0, 2.0, 3.0), Joining.placementOf(read, p2).translation)
    }

    @Test
    fun aPinInTheHoleDraggedSlidesAlongItsAxisAndStaysInIt() {
        val start = document()
        val joint =
            Joint(
                "Pin in hole",
                PartFace(p1, FaceReference(round(start, p1))),
                PartFace(p2, FaceReference(round(start, p2))),
                JointKind.CONCENTRIC,
            )
        val joined = start.copy(joints = listOf(joint)).let { Joining.placing(it, placed(it).placements) }
        val bodies = { part: PartId -> Evaluator().evaluate(joined.part(part)).bodies.values }
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val before = Joining.placementOf(joined, p2).point(grabbed)
        // Pulled up and sideways: it rises, and stays on the hole's axis.
        val moved = Joining.dragged(joined, bodies, emptyMap(), Pull(p2, grabbed, before + Vec3(15.0, 0.0, 20.0)))!!
        val at = moved.getValue(p2)
        assertTrue(((at.point(Vec3(100.0, 50.0, 0.0)) - Vec3(20.0, 20.0, 0.0)) cross Vec3.Z).length < 1e-6, "still on the axis")
        assertEquals(before.z + 20.0, at.point(grabbed).z, 0.1, "risen about as far as it was pulled up")
        // The first part moves as any other (regression case 654), as its joint lets it: up the pin's axis.
        val first = assertNotNull(Joining.dragged(joined, bodies, emptyMap(), Pull(p1, Vec3.ZERO, Vec3(0.0, 0.0, 5.0))))
        assertEquals(5.0, first.getValue(p1).point(Vec3.ZERO).z, 0.1, "the first part moved")
    }

    @Test
    fun aPinBetweenSlideStopsDraggedFarUpStopsAtTheFarStopAndCanStillSlideAndTurn() {
        val start = document()
        val (hole, pin) = PartFace(p1, FaceReference(round(start, p1))) to PartFace(p2, FaceReference(round(start, p2)))
        val joints = listOf(
            Joint("Pin in hole", hole, pin, JointKind.CONCENTRIC),
            // The pin's end from 20 below the plate's top to 5 above it.
            Joint(
                "Travel",
                PartFace(p1, FaceReference("F1.top")),
                PartFace(p2, FaceReference("F1.bottom")),
                JointKind.SLIDE_STOPS,
                "-20 mm",
                "5 mm",
            ),
        )
        val placed = placed(start.copy(joints = joints))
        assertEquals(emptyMap(), placed.problems)
        val motions = placed.motions.getValue(p2)
        assertTrue(motions.any { it is Motion.Translation } && motions.any { it is Motion.Rotation }, "it slides and turns: $motions")
        val joined = Joining.placing(start.copy(joints = joints), placed.placements)
        val bodies = { part: PartId -> Evaluator().evaluate(joined.part(part)).bodies.values }
        val end = Vec3(100.0, 50.0, 0.0)
        val from = Joining.placementOf(joined, p2).point(end)
        val moved = Joining.dragged(joined, bodies, emptyMap(), Pull(p2, end, Vec3(from.x, from.y, 80.0)))!!
        assertEquals(15.0, moved.getValue(p2).point(end).z, 1e-4, "stopped 5 above the top")
    }

    @Test
    fun aPinLaidOnThePlatesTopRestsAlongItAndOneFixedStaysWhereItIs() {
        val start = document()
        val side = PartFace(p2, FaceReference(round(start, p2)))
        val resting = placed(start.copy(joints = listOf(Joint("Resting", PartFace(p1, FaceReference("F1.top")), side, JointKind.TANGENT))))
        assertEquals(emptyMap(), resting.problems)
        val axis = resting.placements.getValue(p2).point(Vec3(100.0, 50.0, 0.0))
        assertEquals(15.0, axis.z, 1e-6, "its axis its radius above the top")
        assertEquals(0.0, resting.placements.getValue(p2).direction(Vec3.Z).z, 1e-6, "lying along it")
        val fixed = placed(start.copy(joints = listOf(Joint("Weld", PartFace(p1, FaceReference("F1.top")), side, JointKind.FIXED))))
        assertEquals(emptyMap(), fixed.problems)
        assertEquals(Transform.IDENTITY, fixed.placements.getValue(p2), "as it stood")
        assertTrue(fixed.motions[p2].isNullOrEmpty(), "held fast")
    }

    @Test
    fun twoOriginsHeldFixedLieAsOneTheElementsWhereItStandsInItsPart() {
        // The pin made in an element whose origin stands at (100, 50, 0) in the pin's part.
        val start = document().updatingPart(p2) { part ->
            val (withShaft, shaft) = part.addingElement("Shaft")
            withShaft.copy(
                elements = withShaft.elements.map {
                    if (it.id ==
                        shaft
                    ) {
                        it.copy(location = listOf("100 mm", "50 mm", "0 mm"))
                    } else {
                        it
                    }
                },
            )
        }
        val shaft = start.part(p2).elements.single().id
        val joint = Joint("Shaft on the plate", PartFace.origin(p1), PartFace.origin(p2, shaft), JointKind.FIXED)
        assertEquals("origin of \"Shaft\"", dittocad.model.evaluation.Names.ofEnd(start.part(p2), joint.b))
        assertEquals("origin of the part", dittocad.model.evaluation.Names.ofEnd(start.part(p1), joint.a))
        val joined = Joining.placed(
            start.copy(joints = listOf(joint)),
            { part -> Evaluator().evaluate(start.part(part)).bodies.values },
            emptyMap(),
            { part, element -> Evaluator().evaluate(start.part(part)).frameOf(element).point(Vec3.ZERO) },
        )
        assertEquals(emptyMap(), joined.problems)
        val placement = joined.placements.getValue(p2)
        assertTrue(placement.point(Vec3(100.0, 50.0, 0.0)).length < 1e-6, "the shaft's origin on the plate's: $placement")
        assertTrue((placement.direction(Vec3.X) - Vec3.X).length < 1e-6, "its axes running the plate's way")
        assertEquals(0, joined.freedom)
    }

    @Test
    fun anOriginMatedToAFaceLiesInItsPlane() {
        val start = document()
        val top = Evaluator().evaluate(start.part(p1)).solids.values.flatMap { it.faces }
            .first { it.surface is dittocad.kernel.geometry.Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }.name.value
        val joint = Joint("Pin on top", PartFace(p1, FaceReference(top)), PartFace.origin(p2), JointKind.MATE)
        val joined = placed(start.copy(joints = listOf(joint)))
        assertEquals(emptyMap(), joined.problems)
        val placement = joined.placements.getValue(p2)
        assertEquals(10.0, placement.point(Vec3.ZERO).z, 1e-6, "its origin on the top")
        assertTrue((placement.direction(Vec3.Z) - Vec3.Z).length < 1e-6, "standing up")
    }
}
