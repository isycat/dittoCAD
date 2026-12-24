package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer of one rounded corner alone, on the rim of a hole through a sloping face: past the corner's ends it follows the
 * line the slope and the round go on to share, and narrows to nothing beside the straight edges there. It adds no flat step.
 */
class ChamferAslantRimTest {
    /** A block with a sloping top, and a hole through it: a rectangle with [straightX] and [straightY] between corners of [RADIUS]. */
    private fun holed(straightX: Double, straightY: Double): Body {
        val side = listOf(-WIDE to -WIDE, WIDE to -WIDE, WIDE to SLOPE * WIDE, -WIDE to -SLOPE * WIDE).map { (x, z) -> Vec2(x, z) }
        val block = Solids.extrude(Profile.polygon(side), Frame(Vec3(0.0, WIDE, 0.0), Vec3.X, Vec3.Z), 2 * WIDE, "block").orThrow()
        val right = straightX + RADIUS
        val high = straightY + RADIUS
        val outline = ProfileLoop.Path(
            Vec2(RADIUS, 0.0),
            listOf(
                Segment.ArcTo(Vec2(0.0, RADIUS), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(-straightX, RADIUS)),
                Segment.ArcTo(Vec2(-right, 0.0), Vec2(-straightX, 0.0), true),
                Segment.LineTo(Vec2(-right, -straightY)),
                Segment.ArcTo(Vec2(-straightX, -high), Vec2(-straightX, -straightY), true),
                Segment.LineTo(Vec2(0.0, -high)),
                Segment.ArcTo(Vec2(RADIUS, -straightY), Vec2(0.0, -straightY), true),
                Segment.LineTo(Vec2(RADIUS, 0.0)),
            ),
        )
        val through = Solids.extrude(Profile(outline), Frame(Vec3.Z * (-2 * WIDE), Vec3.X, Vec3.Y), 4 * WIDE, "hole").orThrow()
        return Booleans.subtract(block, through).orThrow()
    }

    /** How far [p] is from the ellipse the slope and the picked corner's cylinder share. */
    private fun fromSharedLine(p: Vec3): Double = (0 until STEPS).minOf {
        val turn = 2 * PI * it / STEPS
        p.distanceTo(Vec3(RADIUS * cos(turn), RADIUS * sin(turn), SLOPE * RADIUS * cos(turn)))
    }

    private fun Edge.points(): List<Vec3> = (0..PARTS).map { curve.point(start + (end - start) * it / PARTS) }

    private fun onSlope(p: Vec3): Boolean = abs(p.z - SLOPE * p.x) < NEAR

    /** [body] with its one rounded corner chamfered [size]. */
    private fun chamfered(body: Body, size: Double): Body {
        val corner = body.edges.single { edge ->
            onSlope(edge.midpoint) && edge.midpoint.x > 0.0 && edge.midpoint.y > 0.0 && body.facesOn(edge).any { it.surface is Cylinder }
        }
        return Blends.chamfer(body, listOf(corner), size, "bevel").orThrow()
    }

    private fun assertFollows(body: Body) {
        val made = chamfered(body, SIZE)
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one face more: ${made.faces.map { it.name.value }}")
        val bevel = made.faces.single { "bevel" in it.name.value }
        val borders = bevel.edges.filter { edge -> edge.points().all(::onSlope) }.flatMap { it.points() }
        val past = borders.filter { it.x < 0.0 || it.y < 0.0 }
        assertTrue(past.any { it.x < 0.0 } && past.any { it.y < 0.0 }, "the chamfer goes on past both ends")
        val off = borders.maxOf { abs(fromSharedLine(it) - SIZE) }
        assertTrue(off < Tolerance.DEFAULT.linear * 10, "the border on the slope is $off off its distance from the line")
    }

    @Test
    fun aCornerChamferFollowsTheLineItsSurfacesShare() = assertFollows(holed(3.0, 3.0))

    /** The next corner bends the same way again, before the chamfer has narrowed to nothing. */
    @Test
    fun aCornerChamferReachesPastAShortEdgeBesideIt() = assertFollows(holed(3.0, 0.2))

    /** Beside this one the chamfer's flanks fold where a curve is looked for: the search stops at the fold and does not creep along it. */
    @Test
    fun aSearchStopsWhereAFlankFolds() {
        val steps = TracingWork.walkSteps
        assertFollows(holed(3.0, 0.4))
        val walked = TracingWork.walkSteps - steps
        assertTrue(walked < Marcher.MAX_STEPS / 100, "$walked steps walked")
    }

    /** A length that leaves the wedge's flat end standing leaves it whatever the length at the other end, and is cut once. */
    @Test
    fun aLengthThatLeavesItsEndStandingIsNotCutAgain() {
        val body = holed(0.2, 0.2)
        val cuts = Booleans.runs
        chamfered(body, SIZE / 2)
        assertEquals(2, Booleans.runs - cuts)
    }

    /** Carried far round the corner's circle the wedge's flat ends pass through each other: it is neither built nor checked. */
    @Test
    fun aWedgeWhoseEndsCrossIsNotBuilt() {
        val body = holed(3.0, 0.2)
        val checked = CheckWork.solids
        chamfered(body, SIZE)
        assertEquals(3, CheckWork.solids - checked)
    }

    private companion object {
        const val RADIUS = 0.475
        const val SIZE = 0.5
        const val SLOPE = 0.5
        const val WIDE = 8.0
        const val STEPS = 20000
        const val PARTS = 16
        const val NEAR = 1e-6
    }
}
