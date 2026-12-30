package dittocad.kernel

import dittocad.kernel.check.CheckedCorners
import dittocad.kernel.check.checkedLooseness
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CheckedCornersTest {
    private fun loose(y: Double = 0.0, offset: Vec3 = Vec3(0.0, -0.02, -0.03)): Body {
        val frame = Frame(Vec3(0.0, y, 0.0), Vec3.X, Vec3.Y)
        val box = Solids.box(Vec3(1.0, 1.0, 1.0), "loose", frame).orThrow()
        val edge = box.edges.minBy { it.midpoint.y + it.midpoint.z }
        val line = edge.curve as Line
        val shifted = Line(line.origin + offset, line.direction)
        val moved = Edge(shifted, edge.start, edge.end, edge.startVertex, edge.endVertex)
        val use = { old: Coedge -> if (old.edge === edge) Coedge(moved, old.forward) else old }
        val faces = box.faces.map { face ->
            Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(use)) }, face.name)
        }
        return Body(faces)
    }

    @Test
    fun addingTheGapBackCanRoundShortOfTheEnd() {
        val part = loose(0.00001, Vec3(0.0, -0.005, 0.0))
        val edge = part.looseness.keys.single()
        val result = carriedBody(part, emptyMap(), emptyList())
        val at = edge.midpoint
        assertTrue(at.y + edge.endGap < edge.startVertex.position.y)
        assertEquals(listOf(edge), CheckedCorners(result).along(at))
        assertTrue(CheckedCorners(result).along(at + Vec3.Y * Tolerance.DEFAULT.linear).isEmpty())
    }

    @Test
    fun onlyLooseEdgesCanExcuseTheGapLeftByTheEdit() {
        val part = loose()
        val edge = part.looseness.keys.single()
        for (count in listOf(10, 1_000)) {
            val rest = (1..count).flatMap { i ->
                val base = Frame(Vec3(10.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$i", base).orThrow().faces
            }
            val stock = Body(rest)
            val result = carriedBody(stock, emptyMap(), part.faces)
            val expected = Body(rest + part.faces).looseness
            val before = FaceReads.faces
            assertEquals(expected.entries.toList(), result.checkedLooseness().entries.toList())
            assertEquals(listOf(edge), CheckedCorners(result).along(edge.midpoint))
            assertEquals(0L, FaceReads.faces - before)
        }
    }

    @Test
    fun distinctCornersAtOnePointStayInBodyOrderWithoutReadingTheOtherShells() {
        val first = Solids.box(Vec3(1.0, 1.0, 1.0), "first").orThrow()
        val at = Vec3(1.0, 1.0, 1.0)
        val next = Solids.box(Vec3(1.0, 1.0, 1.0), "next", Frame(at, Vec3.X, Vec3.Y)).orThrow()
        val counts = listOf(10, 1_000).map { count ->
            val rest = (1..count).flatMap { i ->
                val base = Frame(Vec3(10.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$i", base).orThrow().faces
            }
            val stock = Body(first.faces + rest)
            val result = carriedBody(stock, emptyMap(), next.faces)
            val expected = CheckedCorners(Body(first.faces + rest + next.faces)).at(at)
            assertEquals(2, expected.size)
            val before = FaceReads.faces
            val corners = CheckedCorners(result)
            assertEquals(expected, corners.at(at))
            assertTrue(corners.at(at + Vec3.X * 0.5).isEmpty())
            FaceReads.faces - before
        }
        assertEquals(listOf(0L, 0L), counts)
    }
}
