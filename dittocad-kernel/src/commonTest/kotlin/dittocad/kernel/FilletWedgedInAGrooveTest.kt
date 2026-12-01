package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val HALF = 1.0
private const val RADIUS = 2.0

// The ticks' own sizes: a groove 0.11 deep, a round of 0.3, the ring's chamfer 0.5.
private const val TICK = 0.11
private const val TICK_RADIUS = 0.3
private const val TICK_CHAMFER = 0.5
private const val RING = 15.0
private const val RING_HIGH = 2.6

/**
 * A fillet in the bottom of a groove whose sides are narrower than the fillet's contact on them (Wabeco Anneau gradué's
 * ticks, where a dragged face leaves a round's two sides narrower than it): the ball rolled between the sides would touch
 * each past its top edge, so it rests on both top edges, and the fillet's cylinder runs from one to the other. Both sides
 * are gone under it, and the blend's section is cut along the groove.
 */
class FilletWedgedInAGrooveTest {
    // A block with its top at z = 0, and a groove along y with 45° sides from x = -1 and x = 1 at the top to its foot at
    // (0, -1), the box's ends at y = 0 and y = 30.
    private val step = Booleans.subtract(
        box(20.0, LONG, 5.0, Vec3(-10.0, 0.0, -5.0), "block"),
        Solids.extrude(
            Profile.polygon(listOf(Vec2(-HALF - 1.0, 1.0), Vec2(0.0, -HALF), Vec2(HALF + 1.0, 1.0))),
            Frame(Vec3(0.0, LONG + 1.0, 0.0), Vec3.X, Vec3.Z),
            LONG + 2.0,
            "groove",
        ).orThrow(),
    ).orThrow()

    private val foot = step.edges.single { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z + HALF) < 1e-9
    }

    @Test
    fun aFilletWiderThanItsGroovesSidesRestsOnTheirTopEdges() {
        val filleted = Blends.fillet(step, listOf(foot), RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        // The ball through both top edges, (±1, 0), its centre on the groove's middle above them.
        val height = sqrt(RADIUS * RADIUS - HALF * HALF)
        val round = filleted.faces.single { it.surface is Cylinder }.surface as Cylinder
        assertNear(RADIUS, round.radius, what = "the fillet's radius:")
        assertNear(Vec3(0.0, 0.0, height), round.frame.origin.let { Vec3(it.x, 0.0, it.z) }, what = "its axis:")
        assertTrue(filleted.faces.none { it.name.value.startsWith("groove") }, "both of the groove's sides are gone under it")
        // What it adds across: the groove's triangle less the circle's segment below the top.
        val segment = RADIUS * RADIUS * acos(height / RADIUS) - height * HALF
        assertNear(step.properties.volume + (HALF * HALF - segment) * LONG, filleted.properties.volume, what = "volume:")
    }

    /**
     * The ticks themselves: a ring 15 in radius with its outer edge at the bottom chamfered 0.5, and a groove 0.11 deep
     * with 45° sides cut up its outside, which ends on the chamfer at the bottom and on the ring's top. The section cut
     * along the groove stops at the chamfer's cone past the groove's foot, as it stops at a plane or a cylinder. It was
     * refused: "a fillet whose ball rolls over more than one rim along an edge is not built yet", and the reason under it
     * was "the radius is too large for the faces at this corner: the blend runs past the edge it would end on".
     */
    @Test
    fun aFilletRestingOnATicksTopEdgesEndsOnTheRingsChamfer() {
        val ring = cylinder(RING, RING_HIGH, name = "ring")
        val bottom = ring.edges.single { it.isClosed && abs(it.midpoint.z) < 1e-9 }
        val tick = Booleans.subtract(
            Blends.chamfer(ring, listOf(bottom), TICK_CHAMFER, "chamfer").orThrow(),
            Solids.extrude(
                Profile.polygon(listOf(Vec2(-TICK - 1.0, RING + 1.0), Vec2(0.0, RING - TICK), Vec2(TICK + 1.0, RING + 1.0))),
                Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y),
                RING_HIGH + 2.0,
                "tick",
            ).orThrow(),
        ).orThrow()
        val edge = tick.edges.single { edge ->
            val line = edge.curve as? Line
            line != null && abs(line.direction.z) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.y - (RING - TICK)) < 1e-9
        }
        val filleted = Blends.fillet(tick, listOf(edge), TICK_RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        assertTrue(filleted.faces.none { it.name.value.startsWith("tick") && it.surface !is Cylinder }, "both of the tick's sides are gone")
        // Across, it adds what it adds in a flat groove of the tick's size: over the tick's height above the chamfer at
        // least, and at most over its whole height down to its foot on the chamfer.
        val height = sqrt(TICK_RADIUS * TICK_RADIUS - TICK * TICK)
        val across = TICK * TICK - (TICK_RADIUS * TICK_RADIUS * acos(height / TICK_RADIUS) - height * TICK)
        val added = filleted.properties.volume - tick.properties.volume
        assertTrue(added in across * (RING_HIGH - TICK_CHAMFER)..across * (RING_HIGH - TICK_CHAMFER + TICK), "it adds $added")
    }
}
