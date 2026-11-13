package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SIDE = 100.0
private const val RADIUS = 12.0
private const val SLIVER = 0.0005
private const val CHORD = 0.01

/** Where the near arc is parted in two edges, as the file's is by the bore beside it. */
private const val SPLIT = 1.0

/**
 * A plate with a sliver of a hole: two arcs of one radius, a two-thousandth of a millimetre apart, joined at their ends,
 * as a robot file leaves where two bores nearly coincide (four plates of a public KR600 file). Drawn in chords a
 * hundredth long, its two sides cross each other; it is narrower than the chords and the plate is meshed without it.
 */
class SliverHoleMeshTest {
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

    private fun line(from: Vertex, to: Vertex): Edge =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    private fun plate(): Face {
        val corners = listOf(Vec3(-1.0, -1.0, 0.0), Vec3(1.0, -1.0, 0.0), Vec3(1.0, 1.0, 0.0), Vec3(-1.0, 1.0, 0.0))
            .map { Vertex(it * (SIDE / 2)) }
        val outer = Loop(corners.indices.map { Coedge(line(corners[it], corners[(it + 1) % 4]), true) })
        val raised = Vec3(0.0, SLIVER, 0.0)
        val (inner, outerArc) = Circle(frame, RADIUS) to Circle(Frame(raised, Vec3.X, Vec3.Y), RADIUS)
        val (a, b) = Vertex(inner.point(0.0)) to Vertex(inner.point(PI))
        val (c, d) = Vertex(outerArc.point(0.0)) to Vertex(outerArc.point(PI))
        val split = Vertex(inner.point(SPLIT))
        // Along the near arc counterclockwise, in two edges, and back along the far one: clockwise round the sliver, a
        // hole. Divided apart, the two arcs' chords cut across each other.
        val sliver = Loop(
            listOf(
                Coedge(Edge(inner, 0.0, SPLIT, a, split), true),
                Coedge(Edge(inner, SPLIT, PI, split, b), true),
                Coedge(line(b, d), true),
                Coedge(Edge(outerArc, 0.0, PI, c, d), false),
                Coedge(line(c, a), true),
            ),
        )
        return Face(Plane(frame), true, listOf(outer, sliver), FaceName("plate"))
    }

    private fun meshArea(mesh: FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { i ->
        val (p, q, r) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
        ((q - p) cross (r - p)).length / 2.0
    }

    @Test
    fun aPlateWithASliverOfAHoleIsMeshedWhole() {
        val mesh = Tessellator(CHORD).mesh(Body(listOf(plate()))).orThrow().faces.single()
        val area = meshArea(mesh)
        assertTrue(area <= SIDE * SIDE && area >= SIDE * SIDE - 2 * RADIUS * PI * SLIVER, "the plate's mesh covers $area")
    }

    /**
     * A plate with a round hole that runs on into a sliver: from the hole's rim, two arcs a two-thousandth of a
     * millimetre apart, as four plates of a public KR600 file have. The sliver's sides drawn cross each other; the hole
     * is meshed round without it.
     */
    @Test
    fun aPlateWithARoundHoleAndASliverTailIsMeshedWhole() {
        val corners = listOf(Vec3(-1.0, -1.0, 0.0), Vec3(1.0, -1.0, 0.0), Vec3(1.0, 1.0, 0.0), Vec3(-1.0, 1.0, 0.0))
            .map { Vertex(it * (SIDE / 2)) }
        val outer = Loop(corners.indices.map { Coedge(line(corners[it], corners[(it + 1) % 4]), true) })
        // A hole of radius 5 about (12, 0), its rim through (7, 0); the tail runs from there round the plate's middle at
        // radius 7, out a sliver to radius 7 + SLIVER, and back to where that circle meets the rim, just above (7, 0).
        val centre = Vec3(RADIUS, 0.0, 0.0)
        val hole = Circle(Frame(centre, Vec3.X, Vec3.Y), 5.0)
        val (near, far) = Circle(frame, 7.0) to Circle(frame, 7.0 + SLIVER)
        val x = ((7.0 + SLIVER) * (7.0 + SLIVER) - 25.0 + RADIUS * RADIUS) / (2 * RADIUS)
        val met = Vec3(x, sqrt((7.0 + SLIVER) * (7.0 + SLIVER) - x * x), 0.0)
        val (rim, back) = Vertex(near.point(0.0)) to Vertex(met)
        val (turn, turned) = Vertex(near.point(PI / 2)) to Vertex(far.point(PI / 2))
        val around = atan2(met.y, met.x - RADIUS) + 2 * PI
        val loop = Loop(
            listOf(
                Coedge(Edge(near, 0.0, PI / 2, rim, turn), true),
                Coedge(line(turn, turned), true),
                Coedge(Edge(far, atan2(met.y, met.x), PI / 2, back, turned), false),
                Coedge(Edge(hole, PI, around, rim, back), false),
            ),
        )
        val mesh = Tessellator(CHORD).mesh(Body(listOf(Face(Plane(frame), true, listOf(outer, loop), FaceName("plate"))))).orThrow()
        val area = meshArea(mesh.faces.single())
        val open = SIDE * SIDE - PI * 25.0
        assertTrue(abs(area - open) <= open * 1e-3, "the plate's mesh covers $area, the plate less its hole $open")
    }

    /**
     * A window in a cylinder's side, four millimetres round it and under one along it, is no sliver, though the chart
     * its face is meshed in draws the straight way along the cylinder many times shorter and the window a line's width
     * (a cylinder and four cones of a public RC buggy file were meshed with their windows filled in).
     */
    @Test
    fun aWindowInACylindersSideIsLeftOpenInItsMesh() {
        val cylinder = Cylinder(frame, 4.5)
        // A window from one corner to the other, counterclockwise seen from outside.
        val window = { low: Vec2, high: Vec2 ->
            val corner = { u: Double, v: Double -> Vertex(cylinder.point(Vec2(u, v))) }
            val (a, b) = corner(low.x, low.y) to corner(high.x, low.y)
            val (c, d) = corner(high.x, high.y) to corner(low.x, high.y)
            val arc = { v: Double, from: Vertex, to: Vertex ->
                Edge(Circle(Frame(Vec3(0.0, 0.0, v), Vec3.X, Vec3.Y), cylinder.radius), low.x, high.x, from, to)
            }
            val side = { u: Double, from: Vertex, to: Vertex -> Edge(Line(cylinder.point(Vec2(u, 0.0)), Vec3.Z), low.y, high.y, from, to) }
            Loop(
                listOf(
                    Coedge(arc(low.y, a, b), true),
                    Coedge(side(high.x, b, c), true),
                    Coedge(arc(high.y, d, c), false),
                    Coedge(side(low.x, a, d), false),
                ),
            )
        }
        val (outer, hole) = window(Vec2(0.2, -0.49), Vec2(5.3, 0.49)) to window(Vec2(2.26, -0.4), Vec2(3.22, 0.4))
        val face = Face(cylinder, true, listOf(outer, hole.reversed()), FaceName("side"))
        val open = cylinder.radius * (5.1 * 0.98 - 0.96 * 0.8)
        // A chord a fiftieth of a millimetre off a circle of this radius covers its arc's area to within a hundredth of it.
        val area = meshArea(Tessellator(2 * CHORD).mesh(Body(listOf(face))).orThrow().faces.single())
        assertTrue(abs(area - open) <= open * 1e-2, "the side's mesh covers $area, the side less its window $open")
    }
}
