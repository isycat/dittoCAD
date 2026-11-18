package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.extent
import dittocad.kernel.topology.locate
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 3.5
private const val WIDTH = 7.0

/** How far inside the round its file's fitted edges run: past the model resolution, as a writer's tolerance leaves them. */
private const val STRAY = 1.6e-3

/**
 * A bar with a half-round end, as a file brings it: the round a cylinder about y, its arcs at either end fitted
 * B-splines that run [STRAY] inside it. The round still bulges out to its full radius between them.
 */
private fun roundEndedBar(): Body {
    val inner = RADIUS - STRAY
    val at = { y: Double, z: Double -> Vertex(Vec3(0.0, y, z)) }
    val (a0, a1, b0, b1) = listOf(at(0.0, -inner), at(0.0, inner), at(WIDTH, -inner), at(WIDTH, inner))
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    val arc = { from: Vertex, to: Vertex ->
        val y = from.position.y
        val points = listOf(-inner to 0.0, -inner to inner, 0.0 to inner, inner to inner, inner to 0.0).map { (z, x) -> Vec3(x, y, z) }
        val half = sqrt(0.5)
        BSplineCurve(2, listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0), points, listOf(1.0, half, 1.0, half, 1.0))
            .let { Edge(it, it.from, it.to, from, to) }
    }
    val (lo, hi) = line(a0, b0) to line(a1, b1)
    val (endA, endB) = line(a1, a0) to line(b1, b0)
    val (arcA, arcB) = arc(a0, a1) to arc(b0, b1)
    val face = { name: String, surface: Surface, coedges: List<Coedge> -> Face(surface, true, listOf(Loop(coedges)), FaceName(name)) }
    return Body(
        listOf(
            face(
                "flat",
                Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)),
                listOf(Coedge(endA, false), Coedge(hi, true), Coedge(endB, true), Coedge(lo, false)),
            ),
            face(
                "round",
                Cylinder(Frame(Vec3.ZERO, Vec3.Z, Vec3.X), RADIUS),
                listOf(Coedge(lo, true), Coedge(arcB, true), Coedge(hi, false), Coedge(arcA, false)),
            ),
            face("near", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), listOf(Coedge(arcA, true), Coedge(endA, true))),
            face("far", Plane(Frame(Vec3(0.0, WIDTH, 0.0), Vec3.Z, Vec3.X)), listOf(Coedge(arcB, false), Coedge(endB, false))),
        ),
    )
}

/**
 * A face whose file's edges stray inside its surface's bulge still reaches the bulge: its extent holds it, and a ray that
 * leaves the solid through it is counted there. The swing arm of the RC buggy file was boxed by its edges alone, a ray
 * from the tip of a screw passed out through the bulge uncounted, and the screw's tip was found outside the arm.
 */
class StrayEdgeBoxTest {
    @Test
    fun aFaceExtentHoldsTheBulgeItsStrayEdgesMiss() {
        val round = roundEndedBar().faces.single { it.name.value == "round" }
        val bulge = Vec3(RADIUS, WIDTH / 2, 0.0)
        assertEquals(Containment.INSIDE, round.locate(bulge, Tolerance.DEFAULT))
        assertTrue(round.extent.contains(bulge), "the round's box ${round.extent} misses its bulge at $bulge")
    }

    @Test
    fun pointsBesideTheBulgeLieInside() {
        val bar = roundEndedBar()
        val beside = (-4..4).flatMap { k -> listOf(0.5, 3.5, 6.5).map { y -> Vec3(RADIUS - 0.005, y, k * 0.02) } }
        beside.forEach { assertEquals(Containment.INSIDE, bar.locate(it, Tolerance.DEFAULT), "at $it") }
    }
}
