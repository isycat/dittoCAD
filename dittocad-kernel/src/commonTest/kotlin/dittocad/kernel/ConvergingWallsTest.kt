package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.ConvergingWalls
import dittocad.kernel.construct.CurvedOffsetSlab
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.buildPolyhedronBody
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvergingWallsTest {
    private val fit = Tolerance.DEFAULT
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)

    private fun roof(): Body {
        val section = listOf(
            Vec3(0.0, -1.0, 0.0),
            Vec3(0.0, 2.0, 0.0),
            Vec3(0.0, 2.0, 1.0),
            Vec3(0.0, 1.0, 1.0),
            Vec3(0.0, 0.0, 1.0),
            Vec3(0.0, -1.0, 0.5),
        )
        val sides = section.indices.map { i ->
            val a = section[i]
            val b = section[(i + 1) % section.size]
            listOf(a, b, b + Vec3.X, a + Vec3.X) to ((b - a) cross Vec3.X)
        }
        val ends = listOf(section to -Vec3.X, section.map { it + Vec3.X } to Vec3.X)
        val shell = assertNotNull(buildPolyhedronBody(ends + sides, fit))
        val picked = shell.faces[5]
        val grid = listOf(listOf(section[4], section[3]), listOf(section[4] + Vec3.X, section[3] + Vec3.X))
        val spline = BSplineSurface(1, 1, knots, knots, grid)
        return Body(shell.faces - picked + Face(spline, true, picked.loops, picked.name))
    }

    @Test
    fun aPlaneThatRunsOverTheEntireOffsetLeavesOnlyThePanelAtTheSmoothSeam() {
        val body = roof()
        val picked = body.faces.last()
        assertEquals(emptyList(), BodyCheck.findings(body))
        val made = assertNotNull(CurvedOffsetSlab.moved(body, picked.name, 2.0, fit))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertNull(made.faceNamed(picked.name))
        assertEquals(body.properties.volume + 0.25, made.properties.volume, fit.linear)
        val panel = made.faces.single { it.surface is BSplineSurface }
        assertEquals(0.5, panel.area(), fit.linear)
        val continued = body.facesBeside(picked).map { wall ->
            val same = assertNotNull(made.faceCalled(wall.name))
            assertEquals(same, made.faceNamed(wall.name))
            assertTrue(same.origins.containsAll(wall.origins))
            val point = same.edges.first().midpoint
            assertTrue(same.surface.coincidesWith(wall.surface, fit, point))
            assertTrue((same.normalAt(point) dot wall.normalAt(point)) > 0.0)
            same
        }
        assertEquals(continued.toSet(), made.facesBeside(panel))
    }

    @Test
    fun anOffsetThatStillMeetsTheRoofMustNotDisappear() {
        val body = roof()
        val picked = body.faces.last()
        val edges = picked.loops.single().coedges.map { it.edge }
        val walls = edges.associateWith { edge -> body.facesOn(edge).single { it !== picked } }
        val angled = walls.filterNot { (edge, wall) -> smoothAlong(edge, picked, wall, fit) }
        val closure = assertNotNull(ConvergingWalls.of(body, picked, edges, angled, fit))
        fun tool(d: Double) = assertNotNull(CurvedOffsetSlab.slabBetween(body, picked, 0.0, d, fit))
        assertFalse(closure.past(tool(0.25)))
        assertFalse(closure.past(tool(0.5)))
        assertTrue(closure.past(tool(0.75)))
        assertFalse(closure.joined(tool(0.75)))
    }

    private fun ridge(): Body {
        val left = Vec3(0.0, 0.0, 1.0)
        val right = Vec3(0.0, 1.0, 1.0)
        val rim = listOf(right, Vec3(0.0, 2.0, 0.5), Vec3.Y * 2.0, -Vec3.Y, Vec3(0.0, -1.0, 0.5), left)
        val at = listOf(-1.0, 0.0, 1.0, 2.0)
        fun row(p: Vec3) = if (p == left || p == right) at.map { p + Vec3.X * it } else listOf(p - Vec3.X, p + Vec3.X * 2.0)
        val sides = rim.zipWithNext { a, b -> (row(a) + row(b).asReversed()) to ((a - b) cross Vec3.X) }
        val ends = listOf(rim.map { it - Vec3.X } to -Vec3.X, rim.map { it + Vec3.X * 2.0 } to Vec3.X)
        val flat = at.zipWithNext { a, b ->
            listOf(left + Vec3.X * a, left + Vec3.X * b, right + Vec3.X * b, right + Vec3.X * a) to Vec3.Z
        }
        val shell = assertNotNull(buildPolyhedronBody(ends + sides + flat, fit))
        val picked = shell.faces[shell.faces.lastIndex - 1]
        val grid = listOf(listOf(left, right), listOf(left + Vec3.X, right + Vec3.X))
        return Body(shell.faces - picked + Face(BSplineSurface(1, 1, knots, knots, grid), true, picked.loops, picked.name))
    }

    @Test
    fun twoInclinedWallsMeetBeforeTheOffsetWhenNeitherAloneCoversIt() {
        val body = ridge()
        val picked = body.faces.last()
        assertEquals(emptyList(), BodyCheck.findings(body))
        val made = assertNotNull(CurvedOffsetSlab.moved(body, picked.name, 0.5, fit))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertNull(made.faceNamed(picked.name))
        assertEquals(body.properties.volume + 0.125, made.properties.volume, fit.linear)
        val panels = made.faces.filter { it.surface is BSplineSurface }
        assertEquals(2, panels.size)
        panels.forEach { assertEquals(0.125, it.area(), fit.linear) }
    }

    @Test
    fun onlyTheConvergingWallsAreRead() {
        fun work(count: Int): Pair<Long, Long> {
            val part = roof()
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (it + 1.0) * 2.0, "box$it") }
            val body = Body(part.faces + others.flatMap { it.faces })
            val before = MoveWork.surfacesRead
            val cuts = Booleans.runs
            val made = assertNotNull(CurvedOffsetSlab.moved(body, part.faces.last().name, 2.0, fit))
            assertNull(made.faceNamed(part.faces.last().name))
            return MoveWork.surfacesRead - before to Booleans.runs - cuts
        }
        val small = work(10)
        assertTrue(small.first > 0 && small.second > 0)
        assertEquals(small, work(1000))
    }
}
