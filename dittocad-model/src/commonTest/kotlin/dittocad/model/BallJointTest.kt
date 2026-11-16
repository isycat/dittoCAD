package dittocad.model

import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.sphere
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A ball joint (docs/implementation-plan.md, owner report 15): two balls' centres, or origins, held at one place, free to turn. */
class BallJointTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A ball of radius 5 at (10, 0, 0) and another of radius 3 standing apart at (60, 40, 20). */
    private fun document(): Document {
        val one = Document().updatingPart(p1) { it.adding("ball", sphere("5 mm", listOf("10 mm", "0 mm", "0 mm"))).first }
        val (two, other) = one.addingPart("Socket")
        return two.updatingPart(other) { it.adding("ball", sphere("3 mm", listOf("60 mm", "40 mm", "20 mm"))).first }
    }

    private fun placed(document: Document) = Joining.placed(document, { part ->
        Evaluator().evaluate(document.part(part)).bodies.values
    }, emptyMap())

    private fun ball(document: Document, part: PartId) =
        Evaluator().evaluate(document.part(part)).bodies.values.flatMap { it.faces }.first { it.surface is Sphere }.name.value

    @Test
    fun twoBallsJoinedShareOneCentreAndStillTurn() {
        val start = document()
        val joint =
            Joint("Ball", PartFace(p1, FaceReference(ball(start, p1))), PartFace(p2, FaceReference(ball(start, p2))), JointKind.BALL)
        val joined = placed(start.copy(joints = listOf(joint)))
        assertEquals(emptyMap(), joined.problems)
        val centre = joined.placements.getValue(p2).point(Vec3(60.0, 40.0, 20.0))
        assertTrue((centre - Vec3(10.0, 0.0, 0.0)).length < 1e-6, "the second ball's centre on the first's: $centre")
        assertEquals(3, joined.freedom, "free to turn every way about the centre, and no more")
        val written = DocumentFormat.encode(start.copy(joints = listOf(joint)))
        assertTrue("\"ball\"" in written)
        assertEquals(listOf(joint), DocumentFormat.decode(written).joints, "kept in the file")
    }

    @Test
    fun twoOriginsJoinedAsABallMeet() {
        val start = document()
        val joined = placed(start.copy(joints = listOf(Joint("Ball", PartFace.origin(p1), PartFace.origin(p2), JointKind.BALL))))
        assertEquals(emptyMap(), joined.problems)
        assertTrue(joined.placements.getValue(p2).point(Vec3.ZERO).length < 1e-6, "the origins meet")
    }

    @Test
    fun aBallsCentreAndAnOriginMeet() {
        val start = document()
        val joint = Joint("Ball", PartFace(p1, FaceReference(ball(start, p1))), PartFace.origin(p2), JointKind.BALL)
        assertTrue(placed(start.copy(joints = listOf(joint))).problems.isEmpty(), "a ball's centre and an origin meet as well")
    }
}
