package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A narrow strip of floor that falls away in a round on one side and rises in one on the other, and a post standing on it
 * with a wall aslant across the strip and a square one beside it. The ball of a fillet along the slanted wall's foot
 * touches the strip at its low end alone: from part-way along, it rolls on the round that falls away. Cut as though it
 * lay on the strip all along, the fillet once stood out over that round as a fin folded back on it.
 */
class FilletOffAStripPartWayTest {
    @Test
    fun aFilletRollsOffAStripPartWayAlongItsEdge() = assertNear(FILLED, added(part()), FILLED_WITHIN, "what the fillet adds:")

    @Test
    fun aFilletRunsOutOnARoundWhoseEdgeAFileDrewBesideIt() {
        val exact = part(bent = true)
        val brow = exact.edges.single { edge -> edge.midpoint.let { it.x in -1.0..-EDGE && it.y in -STEP..-EDGE } && edge.curve !is Line }
        val filed = exact.asFiled(brow)
        assertNear(added(exact), added(filed), FILLED_WITHIN, "what the fillet adds:")
    }

    /** What the fillet of the slanted wall's foot adds to [body], which it leaves sound and in two pieces that roll on. */
    private fun added(body: Body): Double {
        val made = Blends.filletMade(body, listOf(foot(body)), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message }, "the check")
        val was = body.faces.map { it.name }
        assertEquals(2, made.faces.count { it.name !in was && it.surface !is Plane }, "the rounds the fillet is made of")
        assertEquals(body.faces.count { it.surface is Plane }, made.faces.count { it.surface is Plane }, "the flat faces")
        return made.properties.volume - body.properties.volume
    }

    /** Where the slanted wall stands on the strip. */
    private fun foot(body: Body): Edge = body.edges.single { edge ->
        abs(edge.startVertex.position.z) < EDGE && abs(edge.endVertex.position.z) < EDGE &&
            edge.midpoint.let { it.x in -1.0..-EDGE && it.y in EDGE..CORNER_Y }
    }

    /**
     * This body with [brow] drawn as a spline that strays from it, and its far lower edge [FAR] out, as a file's may be: with
     * an edge so far out the part is worked on at the model's own resolution, which the spline does not keep.
     */
    private fun Body.asFiled(brow: Edge): Body {
        val heel = edges.single { edge -> edge.midpoint.let { it.y > REACH && it.z < 1 - REACH && abs(it.x) < EDGE } }
        val curve = brow.curve.asCubic(brow.start, brow.end, STRAY)
        val line = heel.curve as Line
        val drawn = mapOf(
            brow to Edge(curve, curve.from, curve.to, brow.startVertex, brow.endVertex),
            heel to Edge(Line(line.origin + Vec3(0.0, FAR, -FAR), line.direction), heel.start, heel.end, heel.startVertex, heel.endVertex),
        )
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> drawn[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(faces.map { it.withLoops(it.loops.map(retraced)) })
    }

    /** The part, its slanted wall flat, or [bent] to an arc. */
    private fun part(bent: Boolean = false): Body {
        val start = Vec2(-REACH, -REACH)
        val s = sqrt(ROUND * ROUND - STEP * STEP)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(STRIP + REACH, -REACH)),
                Segment.LineTo(Vec2(STRIP + REACH, s - ROUND)),
                Segment.LineTo(Vec2(STRIP + STEP, s - ROUND)),
                Segment.ArcTo(Vec2(STRIP, 0.0), Vec2(STRIP, -ROUND), true),
                Segment.LineTo(Vec2(0.0, 0.0)),
                Segment.ArcTo(Vec2(-STEP, ROUND - s), Vec2(0.0, ROUND), false),
                Segment.LineTo(Vec2(-REACH, ROUND - s)),
                Segment.LineTo(start),
            ),
        )
        val floor = Solids.extrude(Profile(path), Frame(Vec3(-REACH, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * REACH, "floor").orThrow()
        val corner = Vec2(0.0, CORNER_Y)
        val low = Vec2(-OUT, CORNER_Y - OUT * SLOPE)
        // An arc about a point square out from the wall's middle, past the part.
        val arcTo = { to: Vec2 -> Segment.ArcTo(to, (corner + to) * 0.5 + Vec2(-SLOPE, 1.0) * BEND, false) }
        val post = Profile(
            ProfileLoop.Path(
                corner,
                listOf(if (bent) arcTo(low) else Segment.LineTo(low)) + listOf(
                    Vec2(REACH / 2, CORNER_Y - OUT * SLOPE),
                    Vec2(REACH / 2, REACH / 2),
                    Vec2(0.0, REACH / 2),
                    corner,
                ).map(Segment::LineTo),
            ),
        )
        val stand = Solids.extrude(post, Frame(Vec3(0.0, 0.0, -REACH / 2), Vec3.X, Vec3.Y), REACH, "post").orThrow()
        return Booleans.union(floor, stand).orThrow()
    }

    private companion object {
        const val RADIUS = 0.5
        const val ROUND = 1.0
        const val STRIP = 0.26
        const val STEP = 0.96
        const val REACH = 8.0
        const val CORNER_Y = 0.18
        const val SLOPE = 1.7
        const val OUT = 1.5
        const val BEND = 8.0
        const val EDGE = 1e-6
        const val STRAY = 1e-4
        const val FAR = 2e-3

        // What lies between the part and the ball in the wedge of its two contacts, summed on a grid 0.004 fine.
        const val FILLED = 0.0468
        const val FILLED_WITHIN = 2e-4
    }
}
