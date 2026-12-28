package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.MovedCopies
import dittocad.kernel.topology.PlacedOverlap
import dittocad.kernel.topology.PlacedSolid
import dittocad.kernel.topology.SolidIndex
import dittocad.kernel.topology.SurfaceClearance
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SurfaceClearanceTest {
    private val search = SurfaceClearance()
    private val fit = Tolerance.DEFAULT.linear

    private fun whole(surface: Surface) = Body(listOf(Face(surface, true, emptyList(), FaceName("whole"))))

    @Test
    fun distantInstancesInTheSamePartAddNoFaceMeasurements() {
        val block = Solids.box(Vec3(1.0, 1.0, 1.0), "block").orThrow()
        val first = SolidIndex(listOf(PlacedSolid(block, Transform.IDENTITY)))
        fun measured(count: Int): Int {
            val second = SolidIndex(List(count) { PlacedSolid(block, Transform.translation(Vec3.X * (it + 2.0))) })
            val work = SurfaceClearance()
            val gap = assertNotNull(work.between(first, second, Transform.IDENTITY, Transform.IDENTITY))
            assertEquals(1.0, gap.distance, fit)
            return work.measured
        }
        val few = measured(10)
        assertTrue(few > 0)
        assertEquals(few, measured(1_000))
    }

    @Test
    fun aPlacedPinOverlapsOnlyTheThicknessInsideThePlate() {
        val pin = Solids.cylinder(2.0, 10.0, "pin").orThrow()
        val plate = Solids.box(Vec3(10.0, 10.0, 3.0), "plate").orThrow()
        val a = SolidIndex(listOf(PlacedSolid(pin, Transform.translation(Vec3(5.0, 5.0, 0.0)))))
        val b = SolidIndex(listOf(PlacedSolid(plate, Transform.IDENTITY)))
        val before = MovedCopies.bodies
        fun volume(z: Double) = assertNotNull(PlacedOverlap().volume(a, b, Transform.translation(Vec3.Z * z), Transform.IDENTITY)).orThrow()
        assertEquals(PI * 4.0 * 3.0, volume(-1.0), fit)
        assertEquals(PI * 4.0, volume(2.0), fit)
        assertEquals(0.0, volume(3.0))
        assertEquals(before, MovedCopies.bodies)
    }

    @Test
    fun placedCylindersMeetAlongTheLineBetweenTheirAxesWithoutCopyingTheSolid() {
        val pin = Solids.cylinder(2.0, 10.0, "pin").orThrow()
        val shift = Vec3(6.0, 7.0, 0.0)
        val before = MovedCopies.bodies
        val gap = assertNotNull(search.between(pin, pin, otherAt = Transform.translation(shift)))
        assertEquals(shift.length - 4.0, gap.distance, fit)
        assertEquals(2.0, hypot(gap.from.x, gap.from.y), fit)
        assertEquals(before, MovedCopies.bodies)
    }

    @Test
    fun aBallAboveARingMeasuresToTheTubeNotItsChords() {
        val ring = whole(Torus(Frame.WORLD, 5.0, 1.0))
        val ball = whole(Sphere(Frame.WORLD, 0.5))
        val shift = Vec3(4.0, 5.0, 3.0)
        val gap = assertNotNull(search.between(ring, ball, otherAt = Transform.translation(shift)))
        assertEquals(hypot(hypot(4.0, 5.0) - 5.0, 3.0) - 1.5, gap.distance, fit)
        assertEquals(0.5, gap.to.distanceTo(shift), fit)
    }

    @Test
    fun aPlaneMeasuresToTheInteriorCrestOfACurvedSpline() {
        val block = Solids.box(Vec3(2.0, 2.0, 1.0), "block").orThrow()
        val top = block.faces.single { it.bounds.minZ == 1.0 }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = (0..2).map { x ->
            (0..2).map { y -> Vec3(x.toDouble(), y.toDouble(), if (x == 1 && y == 1) 5.0 else 1.0) }
        }
        val patch = Face(BSplineSurface(2, 2, knots, knots, net), true, top.loops, top.name)
        val gap = assertNotNull(search.between(Body(listOf(patch)), block, otherAt = Transform.translation(Vec3.Z * 3.0)))
        assertEquals(1.0, gap.distance, fit)
        assertEquals(2.0, gap.from.z, fit)
    }
}
