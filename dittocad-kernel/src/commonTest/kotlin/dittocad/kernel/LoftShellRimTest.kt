package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.rimOffsets
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoftShellRimTest {
    private val fit = Tolerance.DEFAULT
    private val end = FaceName("sqc.end")

    private fun loft(depth: Double = 24.0): Body {
        val foot = Frame(Vec3(-12.0, -depth / 2.0, 0.0), Vec3.X, Vec3.Y)
        val top = Frame(Vec3.Z * 20.0, Vec3.X, Vec3.Y)
        val sections = listOf(
            LoftSection.Planar(Profile.rectangle(24.0, depth), foot),
            LoftSection.Planar(Profile.circle(8.0), top),
        )
        return Solids.loft(sections, "sqc").orThrow()
    }

    @Test
    fun openingKeepsAFlatRimAcrossTangentCorners() {
        val part = loft()
        val slope = (12.0 - 8.0) / 20.0
        for (wall in listOf(0.7, 1.5, 2.0, 2.5, 3.0)) {
            val hollow = Shells.shell(part, wall, setOf(end), "shell").orThrow()
            val cap = hollow.facesCalled(end).single()
            assertEquals(11, hollow.faces.size)
            assertEquals(2, cap.loops.size)
            val radii = cap.edges.map { edge ->
                val p = edge.midpoint
                assertEquals(20.0, p.z, fit.linear)
                (p - Vec3.Z * p.z).length
            }.sorted()
            assertEquals(8, radii.size)
            val inner = 8.0 - wall * sqrt(1.0 + slope * slope)
            radii.take(4).forEach { assertEquals(inner, it, fit.linear) }
            radii.drop(4).forEach { assertEquals(8.0, it, fit.linear) }
            assertEquals(emptyList(), BodyCheck.findings(hollow))
            assertEquals(emptyList(), BodyCheck.findingsSince(hollow, listOf(part), fit))
        }
    }

    @Test
    fun unequalWallsDoNotUseTheReflectionPlane() {
        val part = loft(20.0)
        assertNull(rimOffsets(part, part.facesCalled(end), 2.0, fit))
    }

    private fun traced(count: Int): Long {
        val part = loft()
        val distant = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * i), "far$i") }
        val stock = Body(part.faces + distant.flatMap { it.faces })
        val before = TracingWork.followed
        val offsets = assertNotNull(rimOffsets(stock, stock.facesCalled(end), 2.0, fit))
        val move = OffsetMove({ -2.0 }, fit, true, rim = offsets)
        val a = stock.facesCalled(FaceName("sqc.side0")).single()
        val b = stock.facesCalled(FaceName("sqc.side1")).single()
        val edge = a.edges.single { it in b.edges }
        val curve = assertNotNull(move.curveCarried(edge, a, b))
        val point = curve.point(curve.parameter(edge.midpoint))
        assertEquals(0.0, move.surfaceOf(a).signedDistance(point), fit.linear)
        assertEquals(0.0, move.surfaceOf(b).signedDistance(point), fit.linear)
        return TracingWork.followed - before
    }

    @Test
    fun tracingTheSharedEdgeIgnoresDistantSolids() {
        val small = traced(10)
        assertTrue(small > 0)
        assertEquals(small, traced(1000))
    }
}
