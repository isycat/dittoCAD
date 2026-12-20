package dittocad.kernel

import dittocad.kernel.blend.ConeSection
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConeSectionTest {
    private val cone = Cone(Frame.WORLD, 5.0, -2.0)
    private val tol = Tolerance.DEFAULT
    private val offset = 3.0
    private val y = 4.0
    private val upright = Frame(Vec3.X * offset, Vec3.Y, Vec3.Z)
    private val plane = Plane(upright)

    private fun point(x: Double, y: Double) = Vertex(Vec3(x, y, (hypot(x, y) - cone.radius) / cone.slope))

    @Test
    fun offsetPlaneCutsTheWholeBranchBetweenItsEnds() {
        val section = ConeSection(cone, plane, tol)
        val a = point(offset, -y)
        val b = point(offset, y)
        val edge = assertNotNull(section.edge(a, b))
        val reversed = assertNotNull(section.edge(b, a))
        val curve = assertIs<BSplineCurve>(edge.curve)
        assertEquals(2, curve.degree)
        assertEquals(0.0, edge.midpoint.distanceTo(point(offset, 0.0).position), tol.linear)
        listOf(0.0, 0.25, 0.5, 0.75, 1.0).forEach { t ->
            val p = curve.point(t)
            assertEquals(0.0, plane.signedDistance(p), tol.linear)
            assertEquals(0.0, cone.signedDistance(p), tol.linear)
            assertEquals(0.0, p.distanceTo(reversed.curve.point(1.0 - t)), tol.linear)
        }
    }

    @Test
    fun aPlaneThroughTheAxisHasTwoLinesInstead() {
        val through = Plane(upright.copy(origin = Vec3.ZERO))
        val a = point(0.0, -y)
        val b = point(0.0, y)
        assertNull(ConeSection(cone, through, tol).edge(a, b))
    }

    @Test
    fun aPlaneAcrossTheAxisAndAnOffConeEndpointAreExcluded() {
        val a = point(offset, -y)
        val b = point(offset, y)
        assertNull(ConeSection(cone, Plane(Frame.WORLD), tol).edge(a, b))
        val off = Vertex(b.position + Vec3.Z * (2 * tol.linear))
        assertNull(ConeSection(cone, plane, tol).edge(a, off))
    }
}
