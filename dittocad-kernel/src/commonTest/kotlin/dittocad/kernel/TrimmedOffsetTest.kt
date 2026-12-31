package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.construct.trimmedOffset
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrimmedOffsetTest {
    private val fit = Tolerance.DEFAULT

    private fun clippedBox(): Pair<Body, Face> {
        val stock = box(4.0, 4.0, 2.0)
        val plane = Plane(Frame.fromZ(Vec3.X, Vec3(1.0, 1.0, 1.0)))
        val keep = assertNotNull(halfSpaceBox(plane, true, stock.bounds to 1.0, "corner", fit))
        val part = Booleans.intersect(stock, keep, fit).orFail()
        val top = part.faces.single { it.edges.all { edge -> edge.midpoint.z == 2.0 } }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(0.0, 4.0)
        val surface = BSplineSurface(1, 1, knots, knots, ends.map { x -> ends.map { y -> Vec3(x, y, 2.0) } })
        val pick = Face(surface, true, top.loops, top.name)
        return Body(part.faces.map { if (it === top) pick else it }) to pick
    }

    @Test
    fun aFoldInsideTheNewRimIsStillRefused() {
        val (part, top) = clippedBox()
        val knots = List(5) { 0.0 } + List(5) { 1.0 }
        val net = (0..4).map { x ->
            (0..4).map { y -> Vec3(x.toDouble(), y.toDouble(), if (x == 2 && y == 2) 12.0 else 2.0) }
        }
        val pick = Face(BSplineSurface(4, 4, knots, knots, net), true, top.loops, top.name)
        val stock = Body(part.faces.map { if (it === top) pick else it })
        assertTrue(BodyCheck.findings(stock).isEmpty())
        assertNull(trimmedOffset(stock, pick, -1.5, fit))
    }

    @Test
    fun aDistantFoldDoesNotSetTheLocalBend() {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val v = listOf(0.0, 0.0, 1.0, 1.0)
        val rail = listOf(Vec3(0.0, 0.0, -2.0), Vec3(2.0, 0.0, 2.0), Vec3(4.0, 0.0, -2.0))
        val surface = BSplineSurface(2, 1, u, v, rail.map { listOf(it, it + Vec3.Y * 4.0) })
        val offset = OffsetSurface(surface, -1.5).also { it.trimmed = true }
        val p = offset.point(Vec2(0.0, 0.5))
        assertTrue(offset.bendBound(p, 0.1).isFinite())
        assertTrue(offset.bends.fits(p, 0.1) { it.isFinite() })
        assertTrue(offset.bendBound(p, 4.0).isInfinite())
    }

    @Test
    fun aFoldBeyondTheSideCannotStopTheCut() {
        val (part, top) = clippedBox()
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0)
        val v = listOf(0.0, 0.0, 1.0, 1.0)
        val rail = listOf(0.0 to 2.0, 2.0 to 2.0, 4.0 to 2.0, 6.0 to 2.0, 6.0 to 0.0)
        val surface = BSplineSurface(2, 1, u, v, rail.map { (x, z) -> listOf(Vec3(x, 0.0, z), Vec3(x, 4.0, z)) })
        val pick = Face(surface, true, top.loops, top.name)
        val stock = Body(part.faces.map { if (it === top) pick else it })
        val made = Shells.moveFace(stock, pick.name, -1.5, fit).orFail()
        assertEquals(5, assertNotNull(made.faceNamed(top.name)).edges.size)
        assertTrue(BodyCheck.findings(made).isEmpty())
        val again = Shells.moveFace(made, pick.name, -0.1, fit).orFail()
        assertTrue(BodyCheck.findings(again).isEmpty())
        assertEquals(16.0 - 0.6 * 0.6 / 2.0, assertNotNull(again.faceNamed(top.name)).boundedArea(), fit.linear)
    }

    @Test
    fun aCornerPassedSplitsIntoTwoOnTheSlopingWall() {
        val (part, pick) = clippedBox()
        assertTrue(BodyCheck.findings(part).isEmpty())
        val made = assertNotNull(trimmedOffset(part, pick, -1.5, fit))
        val top = assertNotNull(made.faceNamed(pick.name))
        assertEquals(5, top.edges.size)
        assertEquals(16.0 - 0.5 * 0.5 / 2.0, top.boundedArea(), fit.linear)
        // The clipped corner below z = 0.5 is the difference of two tetrahedra.
        assertEquals(8.0 - (1.0 - 0.5 * 0.5 * 0.5) / 6.0, made.properties.volume, fit.linear)
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    @Test
    fun theNewRimChecksOnlyTheFacesItReaches() {
        val counts = listOf(10, 1000).map { count ->
            val (part, pick) = clippedBox()
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * it), "far$it").faces }
            val stock = Body(part.faces + boxes)
            forgetLately()
            val before = CheckWork.faces
            val made = assertNotNull(trimmedOffset(stock, pick, -1.5, fit))
            val checks = CheckWork.faces - before
            assertTrue(checks > 0)
            assertEquals(-24.0 + 0.5 * 0.5 * 0.5 / 6.0, MassProperties.taken(made, stock, part.bounds), fit.linear)
            checks
        }
        assertEquals(counts.first(), counts.last())
    }
}
