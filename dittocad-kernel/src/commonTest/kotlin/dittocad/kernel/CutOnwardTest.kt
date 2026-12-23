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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet whose edge ends where the solid goes on under its ball: the cut goes on until it comes out of the solid, and
 * the fillet ends on the solid's own faces, not in a flat face of its own across its section.
 */
class CutOnwardTest {
    private fun box(from: Vec3, to: Vec3, name: String): Body = Solids.box(to - from, name, Frame(from, Vec3.X, Vec3.Y)).orThrow()

    private fun filleted(body: Body, edge: Edge): Body = Blends.filletMade(body, listOf(edge), SIZE, "f").orThrow().also { made ->
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val own = made.faces.filter { it.name.value.startsWith("f[") }
        assertEquals(1, own.size, "${own.map { it.name }}")
    }

    /** The edge under a leaning side runs on under an upright one, out of the block at one end and up to a wall at the other. */
    @Test
    fun aFilletGoesOnAlongTheEdgeItsOwnRunsOnInto() {
        val upright = box(Vec3(0.0, 0.0, 0.0), Vec3(10.0, LONG + 2 * PAST, 10.0), "block")
        val side = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 10.0), Vec2(-LEAN, 10.0)))
        val leaning = Solids.extrude(side, Frame(Vec3(0.0, PAST + LONG, 0.0), Vec3.X, Vec3.Z), LONG, "lean").orThrow()
        val wall = box(Vec3(-10.0, -5.0, -5.0), Vec3(10.0, 0.0, 10.0), "wall")
        val body = Booleans.union(Booleans.union(upright, leaning).orThrow(), wall).orThrow()
        val edge = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, PAST + LONG / 2, 0.0)) <= 1e-9 }
        val made = filleted(body, edge)

        // Between the bottom and the leaning side the ball touches both; past them the upright side cuts its cylinder off.
        val turn = atan2(10.0, LEAN)
        val foot = SIZE * tan(turn / 2)
        val between = SIZE * foot - SIZE * SIZE * turn / 2
        val past = SIZE * foot - (foot * sqrt(SIZE * SIZE - foot * foot) + SIZE * SIZE * asin(foot / SIZE)) / 2
        val removed = MassProperties.of(body).volume - MassProperties.of(made).volume
        assertEquals(between * LONG + 2 * past * PAST, removed, 1e-6)
    }

    /** Two leaning sides in one line, an upright one between them: the fillet under the one leaves the other's edge alone. */
    @Test
    fun aFilletLeavesAnotherEdgeFurtherAlongItsLineAlone() {
        val upright = box(Vec3(0.0, 0.0, 0.0), Vec3(10.0, 2 * LONG + 3 * PAST, 10.0), "block")
        val side = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 10.0), Vec2(-LEAN, 10.0)))
        val body = listOf(PAST, 2 * PAST + LONG).foldIndexed(upright) { index, made, from ->
            val frame = Frame(Vec3(0.0, from + LONG, 0.0), Vec3.X, Vec3.Z)
            Booleans.union(made, Solids.extrude(side, frame, LONG, "lean$index").orThrow()).orThrow()
        }
        val edge = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, PAST + LONG / 2, 0.0)) <= 1e-9 }
        val made = Blends.filletMade(body, listOf(edge), SIZE, "f").orThrow()
        val other = body.faces.single { it.name.value.startsWith("lean1") && it.normalAt(it.edges.first().midpoint).x < -HALF }
        assertTrue(made.faces.any { it === other })
    }

    /** A round rim that comes to a point against a hole it touches: past the point the ball still reaches the hole's side. */
    @Test
    fun aFilletRoundARimGoesOnPastThePointItEndsIn() {
        val far = -RIM / sqrt(2.0)
        val out = -(RIM + HOLE)
        val rim = Segment.ArcTo(Vec2(0.0, RIM), Vec2(0.0, 0.0), counterclockwise = false)
        val hole = Segment.ArcTo(Vec2(-HOLE, RIM + HOLE), Vec2(0.0, RIM + HOLE), counterclockwise = false)
        val sides = listOf(rim, hole, Segment.LineTo(Vec2(out, RIM + HOLE)), Segment.LineTo(Vec2(far, -far)))
        val body = Solids.extrude(Profile(ProfileLoop.Path(Vec2(far, -far), sides)), Frame.WORLD, 3.0, "plate").orThrow()
        val middle = Vec3(-RIM * sin(PI / 8), RIM * cos(PI / 8), 3.0)
        filleted(body, body.edges.single { it.midpoint.distanceTo(middle) <= 1e-9 })
    }

    private companion object {
        const val SIZE = 0.5
        const val LONG = 17.6
        const val PAST = 2.4
        const val LEAN = 4.9
        const val RIM = 6.5
        const val HOLE = 2.0
        const val HALF = 0.5
    }
}
