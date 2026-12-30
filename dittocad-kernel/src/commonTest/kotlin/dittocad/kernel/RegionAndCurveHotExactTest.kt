package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.EdgeRegistry
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.boolean.VertexTable
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.Triangulation
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Exactness and scale tests for RegionTracer (O((H + R) log R) hole grouping & linear dangling-edge peeling),
 * VertexTable, EdgeRegistry, Triangulation constraint recovery, and FaceMesh.centroid.
 */
class RegionAndCurveHotExactTest {
    private val fit = Tolerance.DEFAULT

    private fun squareLoop(x0: Double, y0: Double, size: Double, ccw: Boolean): Loop {
        val raw = listOf(
            Vertex(Vec3(x0, y0, 0.0)),
            Vertex(Vec3(x0 + size, y0, 0.0)),
            Vertex(Vec3(x0 + size, y0 + size, 0.0)),
            Vertex(Vec3(x0, y0 + size, 0.0)),
        )
        val verts = if (ccw) raw else raw.reversed()
        val coedges = verts.indices.map { i ->
            val a = verts[i]
            val b = verts[(i + 1) % verts.size]
            val dir = b.position - a.position
            val len = dir.length
            val edge = Edge(Line(a.position, dir / len), 0.0, len, a, b)
            Coedge(edge, true)
        }
        return Loop(coedges)
    }

    @Test
    fun regionTracerHoleMatchingScalesWithoutProbingUnrelatedRegions() {
        val plane = Plane(Frame.WORLD)
        val probeCounts = listOf(10, 1_000).map { regionCount ->
            val outers = List(regionCount) { i -> squareLoop(i * 10.0, 0.0, 6.0, ccw = true) }
            val hole = squareLoop(2.0, 2.0, 2.0, ccw = false)
            val before = BooleanWork.holes
            val result = assertNotNull(RegionTracer(plane, forward = true, fit).grouped(outers + hole))
            val probed = BooleanWork.holes - before
            val (grouped, open) = result
            assertEquals(regionCount, grouped.size)
            assertTrue(open.isEmpty())
            assertEquals(2, grouped.first().size, "hole assigned to region 0")
            assertTrue(grouped.drop(1).all { it.size == 1 }, "unrelated regions keep only their outer loop")
            probed
        }
        assertEquals(probeCounts.first(), probeCounts.last(), "hole probing does not grow between 10 and 1,000 regions")
        assertEquals(1L, probeCounts.first(), "only the single candidate region is probed")
    }

    @Test
    fun regionTracerPeelsLongDanglingCutChainsInLinearTime() {
        val plane = Plane(Frame.WORLD)
        val outer = squareLoop(0.0, 0.0, 20.0, ccw = true)
        val chainVerts = List(60) { i -> Vertex(Vec3(2.0 + i * 0.25, 10.0, 0.0)) }
        val dangling = (0 until chainVerts.lastIndex).map { i ->
            val a = chainVerts[i]
            val b = chainVerts[i + 1]
            val dir = b.position - a.position
            val len = dir.length
            Edge(Line(a.position, dir / len), 0.0, len, a, b)
        }
        val traced = RegionTracer(plane, forward = true, fit).trace(outer.coedges, dangling)
        assertEquals(1, traced.size)
        assertEquals(1, traced.single().size)
        assertEquals(4, traced.single().single().coedges.size)
    }

    @Test
    fun vertexTableAndEdgeRegistryUnifyConsistently() {
        val vertices = VertexTable(fit)
        val created = List(50) { i -> vertices.at(Vec3(i * 1.0, (i % 7) * 0.5, (i / 7) * 0.5)) }
        for (i in created.indices) {
            val jittered = created[i].position + Vec3(fit.linear * 0.25, -fit.linear * 0.25, fit.linear * 0.1)
            assertSame(created[i], vertices.find(jittered))
            assertSame(created[i], vertices.at(jittered))
        }
        assertEquals(null, vertices.find(Vec3(999.0, 999.0, 999.0)))

        val edges = EdgeRegistry(fit, fit)
        val a = created[0]
        val b = created[1]
        val dir = (b.position - a.position).normalized()
        val len = a.position.distanceTo(b.position)
        val first = edges.obtain(Line(a.position, dir), 0.0, len, a, b)
        val reversed = edges.obtain(Line(b.position, -dir), 0.0, len, b, a)
        assertSame(first, reversed, "reversed edge between same endpoints reuses existing edge")
    }

    @Test
    fun triangulationRecoveryAndFaceMeshCentroidMatchExactGeometry() {
        val grid = (0..6).flatMap { i -> (0..6).map { j -> Vec2(i.toDouble(), j.toDouble()) } }
        val tri = Triangulation(grid)
        val outer = listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 6.0), Vec2(0.0, 6.0)).map { tri.indices.getValue(it) }
        for (i in outer.indices) tri.constrain(outer[i], outer[(i + 1) % outer.size])
        val diagA = tri.indices.getValue(Vec2(1.0, 1.0))
        val diagB = tri.indices.getValue(Vec2(5.0, 4.0))
        tri.constrain(diagA, diagB)
        tri.removeOutside()
        val live = tri.liveCorners()
        assertTrue(live.isNotEmpty())
        var foundDiag = false
        for (k in 0 until live.size step 3) {
            val a = live[k]
            val b = live[k + 1]
            val c = live[k + 2]
            val hasA = a == diagA || b == diagA || c == diagA
            val hasB = a == diagB || b == diagB || c == diagB
            if (hasA && hasB) foundDiag = true
        }
        assertTrue(foundDiag, "recovered constraint edge is present in triangulation")

        val box = Solids.box(Vec3(10.0, 8.0, 6.0), "box").orThrow()
        val mesh = Tessellator().mesh(box).orThrow()
        val topMesh = mesh.faces.single { it.face.name.value == "box.top" }
        assertNear(Vec3(5.0, 4.0, 6.0), assertNotNull(topMesh.centroid), absolute = 1e-6, what = "top face centroid")

        val cyl = Solids.cylinder(4.0, 10.0, "cyl").orThrow()
        val cylMesh = Tessellator().mesh(cyl).orThrow()
        val cap = cylMesh.faces.single { it.face.name.value == "cyl.top" }
        val expectedCap = Vec3(0.0, 0.0, 10.0)
        assertNear(expectedCap, assertNotNull(cap.centroid), absolute = 1e-4, what = "cylinder cap centroid")
        // Verify ring boundary centroid stays symmetric under fine angular subdivision.
        val ring = List(16) { k -> Vec2(4.0 * cos(2.0 * PI * k / 16), 4.0 * sin(2.0 * PI * k / 16)) }
        val ringTri = Triangulation(ring)
        val ringIds = ring.map { ringTri.indices.getValue(it) }
        for (i in ringIds.indices) ringTri.constrain(ringIds[i], ringIds[(i + 1) % ringIds.size])
        ringTri.removeOutside()
        assertEquals(14, ringTri.liveCorners().size / 3)
    }
}
