package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** An upright round in an inside corner under a rim round that ends on a higher one, the top in two faces parted close behind it. */
class RimRolledOnTest {
    /** The corner's walls stand on x = 0 and y = 0, the second's rim round [STEP] higher than the first's, cut off at the top. */
    private fun whole(radius: Double): Body {
        val walls = Booleans.union(
            box(2 * SIZE, SIZE, DEPTH, Vec3(-SIZE, 0.0, -DEPTH), "one"),
            box(SIZE, 2 * SIZE, DEPTH, Vec3(0.0, -SIZE, -DEPTH), "other"),
        ).orThrow()
        val upright = walls.edges.single { edge -> edge.midpoint.let { hypot(it.x, it.y) < ON } }
        val filled = Blends.fillet(walls, listOf(upright), radius, "upright").orThrow()
        val rim = filled.edges.filter { edge ->
            val at = edge.midpoint
            abs(at.z) < ON && at.x < SIZE - ON && at.y < SIZE - ON && at.x > -SIZE + ON && at.y > -SIZE + ON
        }
        val low = Blends.fillet(filled, rim, RIM, "rim").orThrow()
        val ball = cylinder(RIM, 2 * SIZE, Frame(Vec3(RIM, -SIZE, STEP - RIM), Vec3.Z, Vec3.X), "higher")
        val under = box(RIM, 2 * SIZE, DEPTH - RIM + STEP, Vec3(0.0, -SIZE, -DEPTH), "under")
        val above = box(2 * SIZE, 2 * SIZE, SIZE, Vec3(-SIZE, -SIZE, 0.0), "above")
        return Booleans.union(low, Booleans.subtract(Booleans.union(under, ball).orThrow(), above).orThrow()).orThrow()
    }

    /** [body] with its top parted along a line from where the round over the upright one ends to the far side. */
    private fun parted(body: Body): Body {
        val top = body.faces.single { it.surface is Plane && it.edges.all { edge -> abs(edge.midpoint.z) < ON } }
        val from = top.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            .single { it.position.x > ON && it.position.x < RIM && it.position.y > -SIZE + ON && it.position.y < SIZE - ON }
        val side = top.edges.single { it.midpoint.y > SIZE - ON }
        val on = (side.startVertex.position + side.endVertex.position) / 2.0
        val at = Vertex(Vec3(from.position.x - (SIZE - from.position.y) * LEAN, on.y, on.z))
        val seam = (at.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, at) }
        val t = side.curve.parameter(at.position)
        val halves = listOf(Edge(side.curve, side.start, t, side.startVertex, at), Edge(side.curve, t, side.end, at, side.endVertex))
        val uses = { loop: Loop ->
            loop.coedges.flatMap { use ->
                val along = if (use.forward) halves else halves.reversed()
                if (use.edge === side) along.map { Coedge(it, use.forward) } else listOf(use)
            }
        }
        val round = uses(top.loops.single())
        val turned = { vertex: Vertex -> round.indexOfFirst { it.startVertex === vertex }.let { round.drop(it) + round.take(it) } }
        val pieces = listOf(from to at, at to from).mapIndexed { i, (start, end) ->
            val run = turned(start).let { all -> all.take(all.indexOfFirst { it.endVertex === end } + 1) }
            Face(top.surface, top.forward, listOf(Loop(run + Coedge(seam, i == 1))), FaceName("top$i"))
        }
        return Body(body.faces.filter { it !== top }.map { face -> face.withLoops(face.loops.map { Loop(uses(it)) }) } + pieces)
    }

    /** How high the part stands over the top of the upright walls at a place in the corner, its upright round of [radius]. */
    private fun height(x: Double, y: Double, radius: Double): Double {
        val inside = when {
            x < -radius -> y
            y < -radius -> x
            else -> hypot(x + radius, y + radius) - radius
        }
        val rolled = { off: Double, up: Double -> if (off <= 0.0) 0.0 else up + sqrt(RIM * RIM - (minOf(off, RIM) - RIM).let { it * it }) }
        return maxOf(rolled(inside, 0.0), minOf(rolled(x, STEP), RIM))
    }

    /** What the smaller round leaves free: its section below the rim's rounds, and the balls' heights over the corner. */
    private fun freed(from: Double, to: Double): Double {
        val step = (from + RIM) / CELLS
        val middles = (0 until CELLS).map { -from + step * (it + 0.5) }
        val above = middles.sumOf { x -> middles.sumOf { y -> height(x, y, from) - height(x, y, to) } } * step * step
        return (1 - PI / 4) * (from * from - to * to) * (DEPTH - RIM) + above
    }

    @Test
    fun theRimRollsOnOverTheFaceBehind() {
        val body = parted(whole(WAS))
        val round = body.faces.single { (it.surface as? Cylinder)?.let { on -> abs(on.radius - WAS) < ON } == true }.name
        listOf(0.05, 0.08).forEach { radius ->
            val made = Rounds.resize(body, setOf(round), radius, alone = true).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound at $radius")
            assertEquals(body.faces.size + 1, made.faces.size, "a face of the rim's round for each half of the top at $radius")
            assertNear(freed(WAS, radius), checkedProperties(body).volume - checkedProperties(made).volume, 1e-4, "at $radius")
        }
    }

    private companion object {
        const val SIZE = 3.0
        const val DEPTH = 2.0
        const val RIM = 0.2
        const val WAS = 0.3
        const val STEP = 0.06
        const val LEAN = 0.4
        const val ON = 1e-6
        const val CELLS = 1000
    }
}
