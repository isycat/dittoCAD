package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.hermitesThrough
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
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A block's corner round, written as a B-spline that is a torus square to one of the two fillets it joins, offset by itself. */
class TubeRunOnTest {
    private val spine = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(REACH, 0.0, 0.0), Vec3(REACH, HANDLE - OFF, 0.0), Vec3(HANDLE, RING - OFF, 0.0), Vec3(0.0, RING - OFF, 0.0)),
    )

    /** The outward normal of the corner at [t] of its spine, and the rate it turns at. */
    private fun out(t: Double): Pair<Vec3, Vec3> {
        val rates = spine.points.zipWithNext { a, b -> (b - a) * 3.0 }
        val rate = spine.derivative(t)
        val bend = rates.zipWithNext { a, b -> (b - a) * 2.0 }.let { (a, b) -> a * (1.0 - t) + b * t }
        val way = rate.normalized()
        val turn = (bend - way * (way dot bend)) * (1.0 / rate.length)
        return (way cross Vec3.Z) to (turn cross Vec3.Z)
    }

    private fun line(a: Vertex, b: Vertex) =
        Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)

    private fun chain(from: Vertex, edges: List<Edge>): Loop = Loop(
        edges.fold(from to emptyList<Coedge>()) { (at, uses), edge ->
            Coedge(edge, edge.startVertex === at).let { it.endVertex to uses + it }
        }.second,
    )

    private fun face(name: String, surface: Surface, out: Vec3, from: Vertex, vararg edges: Edge): Face {
        val at = edges.first().midpoint
        val natural = surface.normal(surface.parameters(at))
        return Face(surface, (natural dot out) > 0.0, listOf(chain(from, edges.toList())), FaceName(name))
    }

    private fun flat(name: String, out: Vec3, from: Vertex, vararg edges: Edge) =
        face(name, Plane(Frame.fromZ(from.position, out)), out, from, *edges)

    /** The block under its rounded top: a fillet along y, the corner's round and a fillet along x, over the walls they run into. */
    private fun block(): Body {
        val (foot, side) = hermitesThrough(
            listOf(
                spine::point to spine::derivative,
                { t: Double -> spine.point(t) + out(t).first * ROUND } to { t: Double -> spine.derivative(t) + out(t).second * ROUND },
            ),
            0.0,
            1.0,
            1e-9,
        )
        fun sunk(curve: BSplineCurve, depth: Double) = BSplineCurve(curve.degree, curve.knots, curve.points.map { it - Vec3.Z * depth })
        val ends = listOf(Vec3(REACH, -LONG, 0.0), Vec3(REACH, 0.0, 0.0), Vec3(0.0, RING - OFF, 0.0), Vec3(-LONG, RING - OFF, 0.0))
        val outs = listOf(Vec3.X, Vec3.X, Vec3.Y, Vec3.Y)
        val tops = ends.map(::Vertex)
        val rims = ends.zip(outs) { end, out -> Vertex(end + out * ROUND - Vec3.Z * ROUND) }
        val feet = ends.zip(outs) { end, out -> Vertex(end + out * ROUND - Vec3.Z * HIGH) }
        val corner = Vertex(Vec3(-LONG, -LONG, 0.0))
        val base = Vertex(Vec3(-LONG, -LONG, -HIGH))
        val arcs = ends.indices.map { i ->
            Edge(Circle(Frame(ends[i] - Vec3.Z * ROUND, Vec3.Z, outs[i]), ROUND), 0.0, PI / 2, tops[i], rims[i])
        }
        val falls = rims.zip(feet, ::line)
        fun row(at: List<Vertex>, bent: Curve) = listOf(line(at[0], at[1]), Edge(bent, 0.0, 1.0, at[1], at[2]), line(at[2], at[3]))
        val (upper, middle, lower) = listOf(row(tops, foot), row(rims, sunk(side, ROUND)), row(feet, sunk(side, HIGH)))
        val span = listOf(0.0, 0.0, 1.0, 1.0)
        val patch = BSplineSurface(
            foot.degree,
            2,
            foot.knots,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            foot.points.zip(side.points) { a, b -> listOf(a, b, b - Vec3.Z * ROUND) },
            foot.points.map { listOf(1.0, sqrt(0.5), 1.0) },
        )
        val bend = BSplineSurface(side.degree, 1, side.knots, span, side.points.map { listOf(it - Vec3.Z * ROUND, it - Vec3.Z * HIGH) })
        val fillets = listOf(
            Cylinder(Frame.fromZ(ends[1] - Vec3.Z * ROUND, Vec3.Y), ROUND),
            patch,
            Cylinder(Frame.fromZ(ends[2] - Vec3.Z * ROUND, Vec3.X), ROUND),
        )
        val walls = listOf(Plane(Frame.fromZ(rims[0].position, Vec3.X)), bend, Plane(Frame.fromZ(rims[3].position, Vec3.Y)))
        val turned = listOf(Vec3.X, Vec3.X + Vec3.Y, Vec3.Y)
        val rounds = fillets.indices.map { i ->
            face(ROUNDS[i], fillets[i], Vec3.Z, tops[i + 1], upper[i], arcs[i], middle[i], arcs[i + 1])
        }
        val sides = walls.indices.map { i ->
            face("wall$i", walls[i], turned[i], rims[i + 1], middle[i], falls[i], lower[i], falls[i + 1])
        }
        val back = line(tops[3], corner)
        val front = line(corner, tops[0])
        val under = line(feet[3], base) to line(base, feet[0])
        val upright = line(corner, base)
        val rest = listOf(
            flat("top", Vec3.Z, tops[0], upper[0], upper[1], upper[2], back, front),
            flat("bottom", -Vec3.Z, feet[3], lower[2], lower[1], lower[0], under.second, under.first),
            flat("front", -Vec3.Y, tops[0], front, upright, under.second, falls[0], arcs[0]),
            flat("back", -Vec3.X, corner, back, arcs[3], falls[3], under.first, upright),
        )
        return Body(rest + rounds + sides)
    }

    /** What a tube of [radius] on the torus's ring stands over the ring's plane, [u] and [v] from its axis. */
    private fun height(radius: Double, u: Double, v: Double) = sqrt((radius * radius - (hypot(u, v) - RING).pow(2)).coerceAtLeast(0.0))

    /** The volume the torus adds past the end it passes at an angle, over the fillet there, on a grid. */
    private fun pastTheEnd(): Double {
        val step = (RING + ROUND + BY) / GRID
        return (0 until GRID).sumOf { i ->
            (0 until GRID).sumOf { j ->
                val across = (i + 0.5) * step
                val fillet = sqrt((ROUND * ROUND - across * across).coerceAtLeast(0.0))
                (height(ROUND + BY, REACH + across, (j + 0.5) * step - OFF) - fillet).coerceAtLeast(0.0)
            }
        } * step * step
    }

    @Test
    fun theTorusRunsOnPastTheEndItIsNotSquareTo() {
        val body = block()
        assertEquals(emptyList(), BodyCheck.findings(body, Tolerance.DEFAULT.over(body)))
        val made = FaceOffsets.offset(body, FaceName(ROUNDS[1]), BY).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made, Tolerance.DEFAULT.over(body)))
        val torus = assertIs<Torus>(made.faceCalled(FaceName(ROUNDS[1]))?.surface)
        assertEquals(ROUND + BY, torus.minor, 1e-9)
        assertEquals(RING, torus.major, 1e-9)
        // Pappus: the quarter ring between the two radii, turned a quarter round the ring's axis.
        val (inner, outer) = ROUND to ROUND + BY
        val turned = PI / 2 * (RING * PI / 4 * (outer * outer - inner * inner) + (outer.pow(3) - inner.pow(3)) / 3)
        assertEquals(turned + pastTheEnd(), made.properties.volume - body.properties.volume, 1e-3)
        assertEquals(body.faces.size + 3, made.faces.size)
        val kept = made.faces.filter { it.name.value != ROUNDS[1] }.associate { it.name to it.surface }
        body.faces.filter { it.name.value != ROUNDS[1] }.forEach { assertEquals(it.surface, kept[it.name]) }
    }

    private companion object {
        const val RING = 0.301
        const val OFF = 0.0015
        const val ROUND = 0.2
        const val BY = 0.5
        const val LONG = 3.0
        const val HIGH = 2.0
        const val GRID = 400

        /** Where the ring, its middle [OFF] past the end it does not run square to, comes to that end. */
        val REACH = sqrt(RING * RING - OFF * OFF)

        /** How far along its tangent the inner control point of a cubic quarter of the ring lies. */
        val HANDLE = RING * 4 / 3 * (sqrt(2.0) - 1.0)
        val ROUNDS = listOf("along", "corner", "across")
    }
}
