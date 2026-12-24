package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.heldOn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A lug rounded by a B-spline on a wall, a slot in the wall under it narrower than the ball: the lug's foot shows in the
 * slot as a sharp edge from one of the slot's walls to the other. Both walls run on over the ends of its fillet, though a
 * file wrote a corner of the edge a little behind the wall it lies on.
 */
class FilletInANarrowSlotTest {
    private fun lugOverASlot(): Body {
        val (from, to) = listOf(-SPREAD, SPREAD).map { Vec2(FOOT * cos(it), FOOT * sin(it)) }
        val round = conicArc(Vec3.ZERO, Vec3.X * FOOT, Vec3.Y * FOOT, -SPREAD, SPREAD)
        val outline = listOf(Segment.CurveTo(to, round), Segment.LineTo(from))
        val lug = Solids.extrude(Profile(ProfileLoop.Path(from, outline)), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), LONG, "lug").orThrow()
        val wall = box(WALL, WALL, WALL, Vec3(-WALL, -WALL / 2, -WALL / 2), "wall")
        val slot = box(DEEP, 2 * WALL, 2 * HALF, Vec3(-DEEP, -WALL, -HALF), "slot")
        return Booleans.subtract(Booleans.union(wall, lug).orThrow(), slot).orThrow()
    }

    private fun Body.foot(): Edge = edges.filter { abs(it.midpoint.x) <= NEAR && abs(it.midpoint.z) <= NEAR }.maxBy { it.midpoint.y }

    /**
     * This with the corner that ends [Body.foot] written [STRAY] further along it, behind the slot's wall, and a corner at
     * the wall's far side off by more than a file is held to, so that the part is worked on at the finest resolution.
     */
    private fun Body.strayed(): Body {
        val foot = foot()
        val past = foot.end + STRAY / foot.curve.derivative(foot.end).length
        val far = vertices.minBy { it.position.x + it.position.y + it.position.z }
        val written = mapOf(foot.endVertex to Vertex(foot.curve.point(past)), far to Vertex(far.position + Vec3.X * LOOSE))
        val moved = { vertex: Vertex -> written[vertex] ?: vertex }
        return refiled { listOf(Edge(it.curve, it.start, if (it === foot) past else it.end, moved(it.startVertex), moved(it.endVertex))) }
    }

    private fun assertEndedByTheSlot(body: Body) {
        val made = Blends.filletMade(body, listOf(body.foot()), RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.heldOn(body)), "no new fault")
        val were = body.faces.map { it.name }.toSet()
        val added = made.faces.count { it.name !in were && it.origins.none(were::contains) }
        assertEquals(1, added, "the round alone, both ends on the slot's walls")
        assertEquals(body.faces.size + 1, made.faces.size)
        assertNear(taken(), MassProperties.of(body).volume - MassProperties.of(made).volume, relative = 1e-3, what = "taken:")
    }

    /** What the ball leaves out between the lug's foot and its flank, each point's arc about the axis as long as the slot is wide there. */
    private fun taken(): Double {
        val step = RADIUS / STEPS
        return (0 until STEPS).sumOf { i ->
            (0 until STEPS).sumOf { j ->
                val (x, down) = (i + 0.5) * step to (j + 0.5) * step
                if (hypot(RADIUS - x, RADIUS - down) > RADIUS) 2 * (FOOT - down) * asin(HALF / (FOOT - down)) * step * step else 0.0
            }
        }
    }

    @Test
    fun theSlotsWallsEndTheFillet() = assertEndedByTheSlot(lugOverASlot())

    @Test
    fun theSlotsWallsEndTheFilletOfAnEdgeWrittenPastOne() = assertEndedByTheSlot(lugOverASlot().strayed())

    private companion object {
        const val FOOT = 2.0
        const val SPREAD = PI / 3
        const val LONG = 1.5
        const val WALL = 6.0
        const val DEEP = 0.254
        const val HALF = 0.127
        const val RADIUS = 0.5
        const val STRAY = 2.5e-6
        const val LOOSE = 2 * LOOSEST_FIT
        const val STEPS = 1000
        const val NEAR = 1e-5
    }
}
