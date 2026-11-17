package dittocad.model

import dittocad.constraints.Motion
import dittocad.kernel.geometry.Cylinder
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
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hinges and sliders with motion limits (the brief: "hinges/sliders/motion limits"): one joint picked from two round
 * faces, leaving one way free, kept between its limits as the part is dragged.
 */
class HingeSliderTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A 40 x 40 x 10 plate with a hole of radius 5 at (20, 20), and a pin of radius 5, 30 long, standing apart. */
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

    private fun bodies(document: Document) = { part: PartId -> Evaluator().evaluate(document.part(part)).bodies.values }

    private fun round(document: Document, part: PartId) =
        Evaluator().evaluate(document.part(part)).bodies.values.flatMap { it.faces }.first { it.surface is Cylinder }.name.value

    /** The document with [kind] between the hole and the pin, limited from [from] to [to], placed so it holds. */
    private fun joined(kind: JointKind, from: String, to: String): Document {
        val start = document()
        val joint =
            Joint("Pivot", PartFace(p1, FaceReference(round(start, p1))), PartFace(p2, FaceReference(round(start, p2))), kind, from, to)
        val withJoint = start.copy(joints = listOf(joint))
        val placed = Joining.placed(withJoint, bodies(withJoint), emptyMap())
        assertEquals(emptyMap(), placed.problems)
        return Joining.placing(withJoint, placed.placements)
    }

    @Test
    fun aHingeLeavesThePinFreeOnlyToTurnAboutTheHolesAxis() {
        val document = joined(JointKind.HINGE, "0 deg", "0 deg")
        val placed = Joining.placed(document, bodies(document), emptyMap())
        assertEquals(1, placed.freedom)
        val motion = placed.motions.getValue(p2).single()
        assertTrue(motion is Motion.Rotation && kotlin.math.abs(motion.direction.normalized().z) > 1 - 1e-6, "turns about Z: $motion")
        // Pulled up along its axis, it does not rise.
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val before = Joining.placementOf(document, p2).point(grabbed)
        val moved = Joining.dragged(document, bodies(document), emptyMap(), Pull(p2, grabbed, before + Vec3(0.0, 0.0, 20.0)))!!
        assertEquals(before.z, moved.getValue(p2).point(grabbed).z, 1e-6, "a hinge does not slide")
        val written = DocumentFormat.encode(document)
        assertTrue("\"hinge\"" in written)
        assertEquals(document.joints, DocumentFormat.decode(written).joints, "kept in the file")
    }

    /** [document] with the pin dragged by [grabbed] towards [target] of the point it is at, in [steps] steps. */
    private fun dragged(document: Document, grabbed: Vec3, steps: Int, target: (Int) -> Vec3): Document {
        val bodies = bodies(document)
        var now = document
        repeat(steps) { step ->
            Joining.dragged(now, bodies, emptyMap(), Pull(p2, grabbed, target(step + 1)))?.let { now = Joining.placing(now, it) }
        }
        return now
    }

    @Test
    fun aHingeLimitedToAQuarterTurnTurnsAQuarterTurnFromStopToStop() {
        val document = joined(JointKind.HINGE, "0 deg", "90 deg")
        // Grabbed on the pin's side and pulled round the axis one way, then the other, well past each stop.
        val grabbed = Vec3(105.0, 50.0, 30.0)
        val axis = Joining.placementOf(document, p2).point(Vec3(100.0, 50.0, 30.0))
        val start = Joining.placementOf(document, p2).point(grabbed) - axis
        val from = atan2(start.y, start.x)
        fun round(by: Double) = { step: Int ->
            val angle = from + by * step / TURN_STEPS
            axis + Vec3(kotlin.math.cos(angle), kotlin.math.sin(angle), 0.0) * 5.0
        }
        fun angleOf(now: Document) = (Joining.placementOf(now, p2).point(grabbed) - axis).let { atan2(it.y, it.x) }
        val one = dragged(document, grabbed, TURN_STEPS, round(PI * 0.9))
        val other = dragged(one, grabbed, TURN_STEPS, round(-PI * 0.9))
        var range = angleOf(one) - angleOf(other)
        while (range < 0) range += 2 * PI
        assertEquals(PI / 2, range, 0.05, "from stop to stop a quarter turn")
    }

    @Test
    fun aSliderLeavesThePinFreeOnlyToSlideFifteenMillimetresFromStopToStop() {
        val document = joined(JointKind.SLIDER, "-5 mm", "10 mm")
        val placed = Joining.placed(document, bodies(document), emptyMap())
        assertEquals(1, placed.freedom)
        assertTrue(placed.motions.getValue(p2).single() is Motion.Translation)
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val before = Joining.placementOf(document, p2)
        val start = before.point(grabbed)
        // Pulled far up and round, then far down: it does not turn, and goes 15 mm from one stop to the other.
        val up = dragged(document, grabbed, 4) { step -> start + Vec3(5.0, 5.0, 20.0 * step) }
        val down = dragged(up, grabbed, 8) { step -> start + Vec3(-5.0, 0.0, -20.0 * step) }
        val (high, low) = listOf(up, down).map { Joining.placementOf(it, p2) }
        assertEquals(before.direction(Vec3.X).x, high.direction(Vec3.X).x, 1e-6, "not turned")
        assertEquals(15.0, high.point(grabbed).z - low.point(grabbed).z, 0.05)
    }

    /** [document] with its joint held at [at], placed so it holds. */
    private fun heldAt(document: Document, at: String): Document {
        val held = document.copy(joints = document.joints.map { it.copy(at = at) })
        val placed = Joining.placed(held, bodies(held), emptyMap())
        assertEquals(emptyMap(), placed.problems)
        return Joining.placing(held, placed.placements)
    }

    @Test
    fun aHingeHeldAtAnAngleTurnsThatFarAndASliderHeldAtATravelSlidesThatFar() {
        val hinge = joined(JointKind.HINGE, "0 deg", "90 deg")
        val side = Vec3(105.0, 50.0, 30.0)
        val axisPoint = Vec3(100.0, 50.0, 30.0)
        fun angleOf(document: Document) = Joining.placementOf(document, p2).let { at ->
            (at.point(side) - at.point(axisPoint)).let { atan2(it.y, it.x) }
        }
        var turned = angleOf(heldAt(hinge, "60 deg")) - angleOf(heldAt(hinge, "15 deg"))
        while (turned < 0) turned += 2 * PI
        while (turned > PI) turned -= 2 * PI
        assertEquals(PI / 4, kotlin.math.abs(turned), 1e-6, "45 degrees between 15 and 60")
        val slider = joined(JointKind.SLIDER, "-5 mm", "10 mm")
        val grabbed = Vec3(100.0, 50.0, 30.0)
        val travel =
            Joining.placementOf(heldAt(slider, "8 mm"), p2).point(grabbed).z -
                Joining.placementOf(heldAt(slider, "-2 mm"), p2).point(grabbed).z
        assertEquals(10.0, kotlin.math.abs(travel), 1e-6)
    }

    private companion object {
        const val TURN_STEPS = 12
    }
}
