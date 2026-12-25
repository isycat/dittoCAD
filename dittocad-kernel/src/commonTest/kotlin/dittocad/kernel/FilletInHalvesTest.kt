package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.withHalvesJoined
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet a file wrote as two faces, parted along its length: a block's rounded corner with its top rim filleted, the
 * bend's torus drawn as a lower and an upper half, each wrapping its tube from its own place, and the borders they share
 * with the straight fillets drawn as two B-splines each, one running on from the other.
 */
class FilletInHalvesTest {
    private fun rimmed(radius: Double): Body {
        val block = box(LENGTH, WIDTH, HEIGHT)
        val upright = block.edges.single { it.midpoint.distanceTo(Vec3(LENGTH, WIDTH, HEIGHT / 2)) < 1e-9 }
        val corner = Blends.fillet(block, listOf(upright), CORNER, "v").orThrow()
        val rim = corner.edges.filter { edge ->
            val m = edge.midpoint
            abs(m.z - HEIGHT) < 1e-9 && m.x > 1e-9 && m.y > 1e-9
        }
        return Blends.fillet(corner, rim, radius, "t").orThrow()
    }

    /** The arc [edge] from [from] to [to] of its parameters, drawn as a cubic through [PIECES] stretches of it, over parameters going on from it. */
    private fun drawn(edge: Edge, from: Double, to: Double, start: Vertex, end: Vertex): Edge {
        val circle = edge.curve as Circle
        val step = (to - from) / PIECES
        // The handles of a cubic that follows an arc of this turn, in lengths of the derivative by angle.
        val handle = 4.0 / 3.0 * tan(step / 4.0)
        val points = (0 until PIECES).flatMap { piece ->
            val (a, b) = from + piece * step to from + (piece + 1) * step
            listOf(circle.point(a) + circle.derivative(a) * handle, circle.point(b) - circle.derivative(b) * handle, circle.point(b))
        }
        val knots = (0..PIECES).flatMap { k -> List(if (k == 0 || k == PIECES) 4 else 3) { from + k * step } }
        return Edge(BSplineCurve(3, knots, listOf(start.position) + points.dropLast(1) + end.position), from, to, start, end)
    }

    private fun halved(body: Body): Body {
        val turn = body.faces.single { it.surface is Torus }
        val torus = turn.surface as Torus
        val ends = turn.edges.filter { abs((it.curve as Circle).radius - torus.minor) < 1e-9 }
        val middles = ends.associateWith { Vertex(it.midpoint) }
        val pieces = ends.associateWith { edge ->
            val (middle, at) = (edge.start + edge.end) / 2.0 to middles.getValue(edge)
            drawn(edge, edge.start, middle, edge.startVertex, at) to drawn(edge, middle, edge.end, at, edge.endVertex)
        }
        val across = run {
            val (a, b) = ends.map(middles::getValue)
            val centre = torus.frame.origin + torus.frame.z * ((a.position - torus.frame.origin) dot torus.frame.z)
            val circle = Circle(torus.frame.copy(origin = centre), a.position.distanceTo(centre))
            val (from, to) = circle.parameter(a.position) to circle.parameter(b.position)
            val turned = (to - from + 2 * PI) % (2 * PI)
            if (turned < PI) Edge(circle, from, from + turned, a, b) else Edge(circle, to, to + 2 * PI - turned, b, a)
        }
        fun uses(use: Coedge): List<Coedge> {
            val (first, second) = pieces[use.edge] ?: return listOf(use)
            return if (use.forward) {
                listOf(
                    Coedge(first, true),
                    Coedge(second, true),
                )
            } else {
                listOf(Coedge(second, false), Coedge(first, false))
            }
        }
        val round = turn.loops.single().coedges.flatMap(::uses)
        val cuts = round.indices.filter { round[it].startVertex in middles.values }
        val halves = listOf(cuts[0] to cuts[1], cuts[1] to cuts[0] + round.size).map { (from, to) ->
            val open = (from until to).map { round[it % round.size] }
            Loop(open + Coedge(across, across.startVertex === open.last().endVertex))
        }
        return Body(
            body.faces.flatMap { face ->
                if (face === turn) {
                    listOf(
                        Face(torus, turn.forward, listOf(halves[0]), turn.name),
                        Face(torus.copy(seam = torus.seam + SEAM), turn.forward, listOf(halves[1]), HALF),
                    )
                } else {
                    listOf(Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(::uses)) }, face.name))
                }
            },
        )
    }

    @Test
    fun theHalvesAreOneFaceAgainWithWholeBorders() {
        val whole = rimmed(RADIUS)
        val parted = halved(whole)
        assertEquals(whole.faces.size + 1, parted.faces.size)
        val joined = parted.withHalvesJoined(parted.faces.filter { it.surface is Torus }, Tolerance.DEFAULT)
        assertEquals(whole.faces.size, joined.faces.size)
        assertEquals(whole.edges.size, joined.edges.size)
        assertNear(checkedProperties(whole).volume, checkedProperties(joined).volume, 1e-6, "the volume")
    }

    @Test
    fun aRimWithABendInHalvesTakesAnotherRadius() = listOf(SMALLER, LARGER).forEach { radius ->
        val parted = halved(rimmed(RADIUS))
        val rounds = parted.faces.filter { it.name == HALF || it.name.value.startsWith("t[") }.mapTo(LinkedHashSet()) { it.name }
        val made = Rounds.resize(parted, rounds, radius, alone = true).orThrow()
        assertTrue(made.faces.count { it.surface is Torus } == 1, "the bend is one face")
        assertNear(checkedProperties(rimmed(radius)).volume, checkedProperties(made).volume, 1e-6, "the volume at $radius")
    }

    private companion object {
        const val LENGTH = 30.0
        const val WIDTH = 20.0
        const val HEIGHT = 10.0
        const val CORNER = 5.0
        const val RADIUS = 1.0
        const val SMALLER = 0.6
        const val LARGER = 1.5
        const val PIECES = 8

        /** How far on round the tube the second half's seam lies from the first's. */
        const val SEAM = 0.25
        val HALF = FaceName("half")
    }
}
