package dittocad.constraints

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A lid hinged on a base by a pin: the base is grounded, the lid mates its underside to the base's top and its hole
 * to the base's pin axis, leaving it free to turn about the pin and nothing else.
 */
class AssemblySolverTest {
    private val base = PartId("base")
    private val lid = PartId("lid")
    private val solver = AssemblySolver()

    private val baseTop = Reference.PlaneFace(base, Vec3(0.0, 0.0, 10.0), Vec3.Z)
    private val basePin = Reference.Axis(base, Vec3(5.0, 5.0, 0.0), Vec3.Z)
    private val lidBottom = Reference.PlaneFace(lid, Vec3.ZERO, -Vec3.Z)
    private val lidHole = Reference.Axis(lid, Vec3(5.0, 5.0, 0.0), Vec3.Z)
    private val lidEdge = Reference.Axis(lid, Vec3.ZERO, Vec3.X)
    private val baseEdge = Reference.Axis(base, Vec3.ZERO, Vec3.X)

    /** The lid starts tilted and off to one side; the relations must bring it home. */
    private fun hinged(vararg extra: Relation) = Assembly(
        placements = mapOf(
            base to Transform.IDENTITY,
            lid to (Transform.translation(Vec3(3.0, -2.0, 14.0)) after Transform.rotation(Vec3(1.0, 1.0, 0.0), 0.2)),
        ),
        grounded = setOf(base),
        relations = listOf(Relation.Mate(baseTop, lidBottom), Relation.Concentric(basePin, lidHole)) + extra,
    )

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) < 1e-6, "$what: expected $expected, got $actual")

    @Test
    fun aHingedLidKeepsOneRotationAboutThePin() {
        val placed = assertIs<Placement.Solved>(solver.place(hinged()))
        assertEquals(1, placed.freedom)
        val lidPlacement = placed.placements.getValue(lid)
        assertNear(
            Vec3(5.0, 5.0, 10.0),
            lidPlacement.point(Vec3(5.0, 5.0, 0.0)),
            "the lid's hole sits on the pin at the base's top",
        )
        assertNear(Vec3.Z, lidPlacement.direction(Vec3.Z), "the lid lies flat")
        val motion = assertIs<Motion.Rotation>(placed.motions.getValue(lid).single())
        assertTrue(abs(abs(motion.direction dot Vec3.Z) - 1.0) < 1e-6, "it turns about the pin's direction: $motion")
        assertTrue(
            abs(
                (motion.point - Vec3(5.0, 5.0, 0.0)).let { Vec3(it.x, it.y, 0.0) }.length,
            ) < 1e-5,
            "about the pin's line: $motion",
        )
    }

    @Test
    fun anAngleFixesTheLastFreedom() {
        val placed = assertIs<Placement.Solved>(solver.place(hinged(Relation.Angle(baseEdge, lidEdge, PI / 6))))
        assertEquals(0, placed.freedom)
        val direction = placed.placements.getValue(lid).direction(Vec3.X)
        assertTrue(abs((direction dot Vec3.X) - cos(PI / 6)) < 1e-9)
    }

    @Test
    fun aRelationTheOthersImplyIsRedundantNotAConflict() {
        val placed = assertIs<Placement.Solved>(solver.place(hinged(Relation.Parallel(basePin, lidHole))))
        assertEquals(1, placed.freedom)
        assertEquals(listOf<Relation>(Relation.Parallel(basePin, lidHole)), placed.redundant)
    }

    @Test
    fun aDistanceBetweenPointsSettlesTheHinge() {
        val basePoint = Reference.Point(base, Vec3(15.0, 5.0, 10.0))
        val lidPoint = Reference.Point(lid, Vec3(20.0, 5.0, 0.0))
        val placed = assertIs<Placement.Solved>(solver.place(hinged(Relation.Distance(basePoint, lidPoint, 10.0))))
        assertEquals(0, placed.freedom)
        val distance = basePoint.position.distanceTo(placed.placements.getValue(lid).point(lidPoint.position))
        assertTrue(abs(distance - 10.0) < 1e-6, "distance $distance")
    }

    @Test
    fun parallelAxesLeaveFourFreedoms() {
        val loose = Assembly(
            mapOf(base to Transform.IDENTITY, lid to Transform.rotation(Vec3(1.0, 0.0, 0.0), 0.3)),
            setOf(base),
            listOf(Relation.Parallel(basePin, lidHole)),
        )
        val placed = assertIs<Placement.Solved>(solver.place(loose))
        assertEquals(4, placed.freedom)
        assertNear(Vec3.Z, placed.placements.getValue(lid).direction(Vec3.Z), "the axes are parallel")
    }

    @Test
    fun theConflictLeavesOutRelationsThatCanHold() {
        val tooFar = Relation.Mate(baseTop, lidBottom, offset = 3.0)
        val conflict =
            assertIs<Placement.Conflict>(solver.place(hinged(Relation.Angle(baseEdge, lidEdge, PI / 6), tooFar)))
        assertEquals(listOf<Relation>(Relation.Mate(baseTop, lidBottom), tooFar), conflict.conflicting)
    }

    @Test
    fun relationsThatCannotHoldTogetherAreNamed() {
        val tooFar = Relation.Mate(baseTop, lidBottom, offset = 3.0)
        val conflict = assertIs<Placement.Conflict>(solver.place(hinged(tooFar)))
        assertEquals(listOf<Relation>(Relation.Mate(baseTop, lidBottom), tooFar), conflict.conflicting)
    }

    @Test
    fun draggingTheLidTurnsItAboutThePinUntilItsStop() {
        val stop = AngleLimit(baseEdge, lidEdge, minimum = 0.0, maximum = PI / 4, about = Vec3.Z)
        val start = assertIs<Placement.Solved>(solver.place(hinged())).placements
        val assembly = hinged().copy(placements = start, limits = listOf(stop))
        val corner = Vec3(20.0, 5.0, 0.0)
        val small =
            assertIs<Placement.Solved>(
                solver.drag(
                    assembly,
                    lid,
                    corner,
                    Vec3(
                        5.0 + 15.0 * cos(0.3),
                        5.0 + 15.0 * sin(0.3),
                        10.0,
                    ),
                ),
            )
        val turned = small.placements.getValue(lid)
        assertNear(Vec3(5.0, 5.0, 10.0), turned.point(Vec3(5.0, 5.0, 0.0)), "the hole stays on the pin")
        assertTrue(abs(atan2(turned.direction(Vec3.X).y, turned.direction(Vec3.X).x) - 0.3) < 1e-4)
        val far = assertIs<Placement.Solved>(solver.drag(assembly, lid, corner, Vec3(5.0, 20.0, 10.0)))
        val stopped = far.placements.getValue(lid).direction(Vec3.X)
        assertTrue(abs(atan2(stopped.y, stopped.x) - PI / 4) < 1e-6, "it stops at 45 degrees: $stopped")
    }

    @Test
    fun selectingTwoCylindricalFacesSuggestsConcentricFirst() {
        val peg = Solids.cylinder(3.0, 10.0, "peg", Frame.WORLD).orThrow()
        val pegFace = peg.faceNamed(FaceName("peg.side0"))!!
        val reference = Reference.of(lid, pegFace)
        assertIs<Reference.Axis>(reference)
        val suggestions = solver.suggest(basePin, reference, hinged().placements)
        assertIs<Relation.Concentric>(suggestions.first())
        val top = Reference.of(
            base,
            Solids.box(Vec3(10.0, 10.0, 10.0), "block").orThrow().faceNamed(FaceName("block.top"))!!,
        )
        assertIs<Reference.PlaneFace>(top)
        assertIs<Relation.Mate>(solver.suggest(top, lidBottom, hinged().placements).single())
    }
}
