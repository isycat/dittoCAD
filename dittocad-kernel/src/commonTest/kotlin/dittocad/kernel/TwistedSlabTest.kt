package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.CurvedOffsetSlab
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.buildPolyhedronBody
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TwistedSlabTest {
    private val fit = Tolerance.DEFAULT
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)
    private val foot = listOf(Vec3.ZERO, Vec3.X, Vec3.X + Vec3.Y, Vec3.Y)

    private fun twisted(height: (Vec3) -> Double): Body {
        val top = foot.map { it + Vec3.Z * height(it) }
        val walls = foot.indices.map { i ->
            val j = (i + 1) % foot.size
            listOf(foot[i], foot[j], top[j], top[i]) to ((foot[j] - foot[i]) cross Vec3.Z)
        }
        val block = assertNotNull(buildPolyhedronBody(walls + listOf(foot to -Vec3.Z, top to Vec3.Z), fit))
        val surface = BSplineSurface(1, 1, knots, knots, listOf(listOf(top[0], top[3]), listOf(top[1], top[2])))
        val upper = block.faces.last()
        val roof = Face(surface, true, upper.loops, upper.name)
        return Body(block.faces.dropLast(1) + roof)
    }

    private fun roof() = twisted { 1.0 + 4.0 * it.x * it.y }

    @Test
    fun aWallThatLeansMoreAtItsEndStillMeetsTheOffsetThere() {
        val body = roof()
        val roof = body.faces.last()
        assertEquals(emptyList(), BodyCheck.findings(body))
        val cut = assertNotNull(CurvedOffsetSlab.moved(body, roof.name, -0.1, fit))
        assertEquals(emptyList(), BodyCheck.findings(cut))
        assertEquals(body.faces.size, cut.faces.size)
        val landing = assertNotNull(cut.faceNamed(roof.name))
        val offset = assertIs<OffsetSurface>(landing.surface)
        for (edge in landing.edges) {
            val at = edge.startVertex.position
            assertTrue(offset.point(offset.parameters(at)).distanceTo(at) <= fit.linear)
        }
    }

    @Test
    fun theOffsetCannotFoldWithinTheOriginalFace() {
        val body = roof()
        assertNull(CurvedOffsetSlab.slabOf(body, body.faces.last(), -0.5, fit))
    }

    @Test
    fun onlyTheSurfacesOfTheSlabAreLaidOnWalls() {
        fun laid(count: Int): Long {
            val block = roof()
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (it + 1.0) * 2.0, "box$it") }
            val body = Body(block.faces + others.flatMap { it.faces })
            val before = MoveWork.surfacesRead
            val cut = assertNotNull(CurvedOffsetSlab.moved(body, block.faces.last().name, -0.1, fit))
            assertEquals(body.faces.size, cut.faces.size)
            return MoveWork.surfacesRead - before
        }
        val small = laid(10)
        assertTrue(small > 0)
        assertEquals(small, laid(1000))
    }

    @Test
    fun aFittedWallAtAnAngleStaysOnItsSurface() {
        val block = twisted { 1.0 + it.x + it.x * it.y }
        val side = block.faces.first()
        val grid = listOf(listOf(Vec3.ZERO, Vec3.Z), listOf(Vec3.X, Vec3.X + Vec3.Z * 2.0))
        val fitted = Face(BSplineSurface(1, 1, knots, knots, grid), true, side.loops, side.name)
        val body = Body(listOf(fitted) + block.faces.drop(1))
        assertEquals(emptyList(), BodyCheck.findings(body))
        val cut = assertNotNull(CurvedOffsetSlab.moved(body, block.faces.last().name, -0.1, fit))
        assertEquals(emptyList(), BodyCheck.findings(cut))
        assertEquals(body.faces.size, cut.faces.size)
        val movedSide = assertNotNull(cut.faceNamed(side.name))
        assertIs<BSplineSurface>(movedSide.surface)
        movedSide.edges.forEach { assertNear(0.0, it.midpoint.y) }
    }

    private fun splitRoof(rise: Double = 0.0): Body {
        fun above(p: Vec3) = p + Vec3.Z * (1.0 + rise * maxOf(0.0, p.x - 1.0))

        val rim = listOf(Vec3.ZERO, Vec3.X, Vec3.X * 2.0, Vec3.X * 2.0 + Vec3.Y, Vec3.X + Vec3.Y, Vec3.Y)
        val sides = rim.indices.map { i ->
            val a = rim[i]
            val b = rim[(i + 1) % rim.size]
            listOf(a, b, above(b), above(a)) to ((b - a) cross Vec3.Z)
        }
        val left = foot.map { it + Vec3.Z }
        val right = foot.map { above(it + Vec3.X) }
        val normal = (Vec3.Z - Vec3.X * rise).normalized()
        val shell = assertNotNull(buildPolyhedronBody(sides + listOf(rim to -Vec3.Z, left to Vec3.Z, right to normal), fit))
        val first = shell.faces[shell.faces.lastIndex - 1]
        val last = shell.faces.last()
        val flat = BSplineSurface(1, 1, knots, knots, listOf(listOf(left[0], left[3]), listOf(left[1], left[2])))
        val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val grid = List(3) { i ->
            List(3) { j ->
                val height = if (i == 1 && j == 1) 1.1 else 1.0
                Vec3(1.0 + i / 2.0, j / 2.0, height + rise * i / 2.0)
            }
        }
        val bent = BSplineSurface(2, 2, quadratic, quadratic, grid)
        return Body(shell.faces.dropLast(2) + Face(flat, true, first.loops, first.name) + Face(bent, true, last.loops, last.name))
    }

    @Test
    fun aFittedSeamTangentAtBothEndsKeepsItsSideOnAPull() = checkStep(0.25)

    @Test
    fun aFittedSeamTangentAtBothEndsKeepsItsSideOnAPush() = checkStep(-0.25)

    @Test
    fun aLooseFitDoesNotTurnACreaseIntoAnUprightSide() {
        val loose = fit.copy(linear = 0.001)
        val block = splitRoof(rise = 0.00025)
        val picked = block.faces[block.faces.lastIndex - 1]
        val other = block.faces.last()
        val seam = picked.edges.single { it in other.edges }
        assertEquals(emptyList(), BodyCheck.findings(block, fit))
        val reach = maxOf(picked.bounds.size.length, other.bounds.size.length)
        listOf(seam.startVertex, seam.endVertex).forEach {
            val parting = picked.normalAt(it.position).distanceTo(other.normalAt(it.position)) * reach
            assertTrue(parting > fit.linear && parting < loose.linear)
        }
        val moved = CurvedOffsetSlab.moved(block, picked.name, 0.25, loose)
        val joint = 1.0 - loose.linear..1.0 + loose.linear
        assertNull(moved?.faces?.firstOrNull { it.bounds.size.x <= loose.linear && it.bounds.center.x in joint })
    }

    @Test
    fun aFittedSeamKeepsItsSideWhenTheEndsTravelTogether() = checkStep(0.25, fit.angular * 2.0)

    private fun checkStep(distance: Double, rise: Double = 0.0) {
        val body = splitRoof(rise)
        val picked = body.faces[body.faces.lastIndex - 1]
        assertEquals(emptyList(), BodyCheck.findings(body))
        val moved = assertNotNull(CurvedOffsetSlab.moved(body, picked.name, distance, fit))
        assertEquals(emptyList(), BodyCheck.findings(moved))
        assertEquals(body.properties.volume + distance, moved.properties.volume, fit.linear)
        val side = moved.faces.single { it.bounds.size.x <= fit.linear && it.bounds.center.x in 1.0 - fit.linear..1.0 + fit.linear }
        assertEquals(0.25, side.area(), fit.linear)
    }

    @Test
    fun onlyTheFacesOfTheSplitRoofSetTheSeam() {
        val roof = splitRoof(fit.angular * 2.0)
        val picked = roof.faces[roof.faces.lastIndex - 1]
        fun laid(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (it + 2.0) * 2.0, "box$it") }
            val body = Body(roof.faces + others.flatMap { it.faces })
            val before = MoveWork.surfacesRead
            val cut = assertNotNull(CurvedOffsetSlab.moved(body, picked.name, 0.25, fit))
            assertEquals(body.faces.size - 1, cut.faces.size)
            return MoveWork.surfacesRead - before
        }
        val small = laid(10)
        assertTrue(small > 0)
        assertEquals(small, laid(1000))
    }
}
