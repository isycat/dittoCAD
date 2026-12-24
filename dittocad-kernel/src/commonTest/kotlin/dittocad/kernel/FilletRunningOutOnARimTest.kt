package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A wall standing on a plate, its foot rounded, its end flush with the plate's border: the end's edge along the foot's
 * round comes down to the floor along the border. Below the floor the border leans in under the plate.
 */
class FilletRunningOutOnARimTest {
    private val root = 2.0
    private val height = 6.0
    private val length = 10.0
    private val radius = 0.5

    /** How far the ball's centre lies from the axis of the foot's round. */
    private val swing = root + radius

    private fun walled(): Body {
        val section = Profile(
            ProfileLoop.Path(
                Vec2(-5.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(-5.0, -4.0)),
                    Segment.LineTo(Vec2(8.0, -4.0)),
                    Segment.LineTo(Vec2(8.0, height)),
                    Segment.LineTo(Vec2(root, height)),
                    Segment.LineTo(Vec2(root, root)),
                    Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, root), counterclockwise = false),
                    Segment.LineTo(Vec2(-5.0, 0.0)),
                ),
            ),
        )
        val under = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(Segment.LineTo(Vec2(-1.0, -5.0)), Segment.LineTo(Vec2(1.0, -5.0)), Segment.LineTo(Vec2(0.0, 0.0))),
            ),
        )
        val body = Solids.extrude(section, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), length, "F1").orThrow()
        val cutter = Solids.extrude(under, Frame(Vec3(0.0, 20.0, 0.0), Vec3.X, Vec3.Z), 40.0, "F2").orThrow()
        return Booleans.subtract(body, cutter).orThrow()
    }

    /** What the ball takes off along the foot's round from [low] up, touching the wall's end: its section turned about the round's axis. */
    private fun turned(low: Double): Double =
        (PI / 2 - low) * (radius * radius * (root + radius / 2) - (PI * radius * radius / 4 * swing - radius * radius * radius / 3))

    /** The point a [share] of the way along the ball's arc from the rim to the foot's round, its centre [at] round the round's axis from below it. */
    private fun onArc(at: Double, share: Double): Vec3 {
        val up = root - swing * cos(at)
        val centre = Vec3(sqrt(radius * radius - up * up), swing * sin(at), up)
        val toRim = Vec3(0.0, centre.y, 0.0) - centre
        val toSide = Vec3(centre.x, root * sin(at), root - root * cos(at)) - centre
        val cosine = (toRim dot toSide) / (radius * radius)
        val turn = share * acos(cosine)
        return centre + toRim * cos(turn) + (toSide - toRim * cosine).normalized() * (radius * sin(turn))
    }

    /** What the ball takes off from the floor up to [high], turning on the floor's border: the depth of its arcs over the wall's end. */
    private fun onRim(high: Double): Double {
        val rows = (0..STEPS).map { i ->
            (0..STEPS).map { j -> if (i == 0) Vec3.ZERO else onArc(high * i / STEPS, j.toDouble() / STEPS) }
        }
        return rows.zipWithNext().sumOf { (low, up) ->
            low.indices.drop(1).sumOf { j ->
                val (one, other) = (up[j] - low[j - 1]) to (up[j - 1] - low[j])
                abs(one.y * other.z - one.z * other.y) / 2 * (low[j - 1].x + low[j].x + up[j - 1].x + up[j].x) / 4
            }
        }
    }

    @Test
    fun aFilletWhoseWallEndsAlongItsEdgeRunsOutOnTheWallsRim() {
        val body = walled()
        val edges = body.edges.filter { edge -> edge.midpoint.let { abs(it.x) < NEAR && it.y in NEAR..root + NEAR && it.z > NEAR } }
        assertEquals(2, edges.size)
        val made = Blends.filletMade(body, edges, radius, "F3").orThrow()
        val low = acos(root / swing)
        val taken = turned(low) + onRim(low) + (1 - PI / 4) * radius * radius * (height - root)
        assertNear(taken, checkedProperties(body).volume - checkedProperties(made).volume, relative = 1e-6, what = "the volume taken off")
        assertEquals(body.faces.size + 3, made.faces.size)
        assertNear(floorOf(body).boundedArea(), floorOf(made).boundedArea(), what = "the floor the fillet leaves whole")
    }

    private fun floorOf(body: Body) = body.faces.single { it.surface is Plane && it.bounds.maxZ < NEAR && it.bounds.minZ > -NEAR }

    private companion object {
        /** Far above the accuracy the part is made to, far below its sizes. */
        const val NEAR = 1e-6

        /** The pieces each way the depth is summed over: what they leave out falls with their square. */
        const val STEPS = 400
    }
}
