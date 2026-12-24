package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DEEP = 10.0
private const val BEND = 12.0
private const val TURN = 0.7
private const val TOP = 4.0
private const val SLANT = 0.3
private const val RADIUS = 1.0

/**
 * A fillet up the corner of two walls that each bend back smoothly from the corner's one point on, one along a level line
 * and one along a slanted one, so that the ball comes to the bend of one wall before that of the other.
 */
class StaggeredPassTest {
    /** A wall facing along [out], upright below the origin and bent back above it, [along] the line it bends from. */
    private fun wall(out: Vec3, along: Vec3, name: String): Body {
        val end = Vec2(BEND * cos(TURN) - BEND, BEND * sin(TURN))
        val section = ProfileLoop.Path(
            Vec2(0.0, -DEEP),
            listOf(
                Segment.LineTo(Vec2(0.0, 0.0)),
                Segment.ArcTo(end, Vec2(-BEND, 0.0), true),
                Segment.LineTo(Vec2(-2 * DEEP, end.y)),
                Segment.LineTo(Vec2(-2 * DEEP, -DEEP)),
                Segment.LineTo(Vec2(0.0, -DEEP)),
            ),
        )
        return Solids.extrude(Profile(section), Frame(along * (-2 * DEEP), out, along cross out), 4 * DEEP, name).orThrow()
    }

    private fun corner(slant: Double): Body {
        val walls = Booleans.intersect(wall(Vec3.X, Vec3(0.0, -cos(slant), -sin(slant)), "a"), wall(Vec3.Y, Vec3.X, "b")).orThrow()
        return Booleans.intersect(walls, box(DEEP, DEEP, DEEP / 2 + TOP, Vec3(-DEEP, -DEEP, -DEEP / 2), "c")).orThrow()
    }

    /** The corner's edge, below the point the walls bend from and above it. */
    private fun Body.up(): List<Edge> = edges.filter { edge ->
        val (from, to) = edge.startVertex.position to edge.endVertex.position
        minOf(from.length, to.length) < 1e-6 && abs(from.z - to.z) > RADIUS && hypot(from.x - to.x, from.y - to.y) < RADIUS
    }

    private fun filleted(body: Body): Body = Blends.fillet(
        body,
        body.up().also {
            assertEquals(2, it.size, "the edge below the bends and above")
        },
        RADIUS,
        "u",
    ).orThrow()

    @Test
    fun aBallComingToOneBendBeforeTheOtherRollsOnBetweenThem() {
        listOf(0.0 to 2, SLANT to 3, -SLANT to 3).forEach { (slant, pieces) ->
            val body = corner(slant)
            val made = filleted(body)
            assertEquals(pieces, made.faces.count { it.name.value.startsWith("u[") }, "the fillet's pieces with one bend slanted by $slant")
            assertTrue(checkedProperties(made).volume < checkedProperties(body).volume, "an outside corner loses some")
        }
    }

    /** The corner cut out of a block round it: the fillet there fills what the one round the corner takes off. */
    @Test
    fun theSameFilletFillsAnInsideCorner() {
        val solid = corner(SLANT)
        val round = box(2 * DEEP, 2 * DEEP, DEEP / 2 + TOP, Vec3(-DEEP, -DEEP, -DEEP / 2), "r")
        val room = Booleans.subtract(round, solid).orThrow()
        val cut = checkedProperties(solid).volume - checkedProperties(filleted(solid)).volume
        val filled = checkedProperties(filleted(room)).volume - checkedProperties(room).volume
        assertNear(cut, filled, relative = 1e-6, what = "filled:")
    }
}
