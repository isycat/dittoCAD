package dittocad.kernel

import dittocad.kernel.construct.RailBordersWork
import dittocad.kernel.construct.railBorder
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Counted scale and parity tests for [railBorder]:
 * - A B-spline face with no internal C0 knot never searches `face.edges` (0 edge parameter searches across 10 vs 1,000
 *   edges) and evaluates `surface.parameters(rail.midpoint)` once.
 * - A B-spline face with an internal C0 knot still cuts back to the exact border and side.
 */
class RailBordersWorkTest {
    private fun flatSpline(knotsU: List<Double>, knotsV: List<Double>, width: Double = 10.0, height: Double = 10.0): BSplineSurface {
        val nu = knotsU.size - 2
        val nv = knotsV.size - 2
        val net = List(nu) { i -> List(nv) { j -> Vec3(width * i / (nu - 1), height * j / (nv - 1), 0.0) } }
        return BSplineSurface(1, 1, knotsU, knotsV, net)
    }

    private fun polygonFace(surface: BSplineSurface, extraSegments: Int): Face {
        // Bottom edge runs from (0, 0) to (10, 0); top edge is subdivided into `extraSegments` collinear edges.
        val corners = ArrayList<Vertex>(extraSegments + 3)
        corners += Vertex(Vec3(0.0, 0.0, 0.0))
        corners += Vertex(Vec3(10.0, 0.0, 0.0))
        corners += Vertex(Vec3(10.0, 10.0, 0.0))
        for (k in 1 until extraSegments) {
            corners += Vertex(Vec3(10.0 * (extraSegments - k) / extraSegments, 10.0, 0.0))
        }
        corners += Vertex(Vec3(0.0, 10.0, 0.0))
        val coedges = List(corners.size) { i ->
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val d = b.position - a.position
            Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
        }
        return Face(surface, true, listOf(Loop(coedges)), FaceName("patch"))
    }

    private fun interiorRail(x: Double): Edge {
        val a = Vertex(Vec3(x, 2.0, 0.0))
        val b = Vertex(Vec3(x, 8.0, 0.0))
        return Edge(Line(a.position, Vec3.Y), 0.0, 6.0, a, b)
    }

    @Test
    fun railBorderSkipsFaceEdgeSearchesWhenNoInternalKnotExistsAcrossTenAndThousandEdges() {
        fun measure(extraSegments: Int): Pair<Long, Long> {
            val surface = flatSpline(listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0))
            val face = polygonFace(surface, extraSegments)
            val rail = interiorRail(5.0)
            forgetLately()
            val evals0 = surface.evaluations
            val edgeSearches0 = RailBordersWork.edgeParameterSearches
            assertNull(railBorder(surface, rail, face))
            return (surface.evaluations - evals0) to (RailBordersWork.edgeParameterSearches - edgeSearches0)
        }

        val (smallEvals, smallEdges) = measure(10)
        val (largeEvals, largeEdges) = measure(1_000)
        assertEquals(0L, smallEdges, "no face edge parameter searches without an internal knot (10 edges)")
        assertEquals(0L, largeEdges, "no face edge parameter searches without an internal knot (1,000 edges)")
        assertEquals(smallEvals, largeEvals, "B-spline evaluations must stay identical across 10 vs 1,000 edges")
    }

    @Test
    fun railBorderCutsBackAtInternalC0KnotAndPreservesExactBorder() {
        val surface = flatSpline(listOf(0.0, 0.0, 0.5, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0))
        // Face lies on x in [5, 10] (u in [0.5, 1.0]), rail runs along the internal knot at x = 5.0 (u = 0.5).
        val v0 = Vertex(Vec3(5.0, 0.0, 0.0))
        val v1 = Vertex(Vec3(10.0, 0.0, 0.0))
        val v2 = Vertex(Vec3(10.0, 10.0, 0.0))
        val v3 = Vertex(Vec3(5.0, 10.0, 0.0))
        fun seg(a: Vertex, b: Vertex): Edge {
            val d = b.position - a.position
            return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        }
        val rail = seg(v3, v0)
        val face = Face(
            surface,
            true,
            listOf(Loop(listOf(Coedge(seg(v0, v1), true), Coedge(seg(v1, v2), true), Coedge(seg(v2, v3), true), Coedge(rail, true)))),
            FaceName("half"),
        )
        val (cut, border) = assertNotNull(railBorder(surface, rail, face))
        assertEquals(true, border.alongU)
        assertEquals(false, border.atEnd)
        assertNear(0.5, cut.spanU.start, 1e-9)
        assertNear(1.0, cut.spanU.endInclusive, 1e-9)
    }
}
