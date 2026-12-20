package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where a line meets a cone or a torus is found by formula, however long the line: it was sought at eight places to
 * each millimetre of the line, so a ray a kilometre long, as a face tried a kilometre out casts through its body, ran
 * the machine out of memory (regression case 388).
 */
class LineRootsTest {
    private val tolerance = Tolerance.DEFAULT

    /** A cone 10 wide at the origin that narrows by one for each millimetre up: its apex is at 10. */
    private val cone = Cone(Frame.WORLD, 10.0, -1.0)

    /** A torus about the z axis, its tube 2 thick round a circle of 6. */
    private val torus = Torus(Frame.WORLD, 6.0, 2.0)

    /** How far along the line from [origin] towards [way], [reach] long, it meets [surface]. */
    private fun roots(surface: Surface, origin: Vec3, way: Vec3, reach: Double = 100.0): List<Double> {
        val line = Line(origin, way.normalized())
        return curveSurfaceContact(line, 0.0, reach, surface, tolerance).parameters.onEach {
            assertTrue(abs(surface.signedDistance(line.point(it))) <= 1e-7, "on the surface at $it")
        }
    }

    private fun assertRoots(expected: List<Double>, actual: List<Double>, within: Double = 1e-9) {
        assertEquals(expected.size, actual.size, "$actual")
        expected.zip(actual).forEach { (want, got) -> assertTrue(abs(want - got) <= within, "expected $want, got $got") }
    }

    @Test
    fun aLineCrossesAConeTwiceTouchesItOnceOrPassesItsApexBy() {
        assertRoots(listOf(14.0, 26.0), roots(cone, Vec3(-20.0, 0.0, 4.0), Vec3.X))
        assertRoots(listOf(20.0), roots(cone, Vec3(-20.0, 6.0, 4.0), Vec3.X))
        assertRoots(emptyList(), roots(cone, Vec3(-20.0, 7.0, 4.0), Vec3.X))
        // Beyond the apex the cone's formula would widen again: the cone itself is not there.
        assertRoots(emptyList(), roots(cone, Vec3(-20.0, 0.0, 14.0), Vec3.X))
        // Down along the cone's own slope the line runs beside one side of it and meets the other once, 1 from the axis.
        assertRoots(listOf(3.0 * sqrt(2.0)), roots(cone, Vec3(-4.0, 0.0, 12.0), Vec3(1.0, 0.0, -1.0)), 1e-8)
    }

    @Test
    fun aLineCrossesATorusUpToFourTimesAndTouchesItWhereItLiesOnItsTop() {
        assertRoots(listOf(12.0, 16.0, 24.0, 28.0), roots(torus, Vec3(-20.0, 0.0, 0.0), Vec3.X))
        assertRoots(listOf(14.0, 26.0), roots(torus, Vec3(-20.0, 0.0, 2.0), Vec3.X), 1e-7)
        assertRoots(emptyList(), roots(torus, Vec3(-20.0, 0.0, 2.5), Vec3.X))
        // Down the axis, through the hole.
        assertRoots(emptyList(), roots(torus, Vec3(0.0, 0.0, 20.0), Vec3(0.0, 0.0, -1.0)))
        // Down through the tube, 5 from the axis: in and out where the tube is sqrt(3) from its middle height.
        assertRoots(listOf(20.0 - sqrt(3.0), 20.0 + sqrt(3.0)), roots(torus, Vec3(5.0, 0.0, 20.0), Vec3(0.0, 0.0, -1.0)))
    }

    /** A leaning line that misses the axis: the roots are those a search by small steps along it finds. */
    @Test
    fun aLeaningLineMeetsATorusWhereItsDistanceFromItChangesSign() {
        val (origin, way) = Vec3(-15.0, 2.5, -3.0) to Vec3(4.0, -0.3, 0.9).normalized()
        val line = Line(origin, way)
        val steps = 400_000
        val stepped = (0 until steps).map { 40.0 * it / steps }.zipWithNext().filter { (a, b) ->
            torus.signedDistance(line.point(a)) * torus.signedDistance(line.point(b)) < 0.0
        }.map { (a, b) -> (a + b) / 2 }
        assertRoots(stepped, roots(torus, origin, way, 40.0), 1e-3)
        assertTrue(stepped.size >= 2, "the line passes through the tube: $stepped")
    }

    @Test
    fun aRayAKilometreLongIsMetByFormula() {
        assertRoots(listOf(1e6 - 6.0, 1e6 + 6.0), roots(cone, Vec3(-1e6, 0.0, 4.0), Vec3.X, 2e6), 1e-6)
        assertRoots(listOf(1e6 - 8.0, 1e6 - 4.0, 1e6 + 4.0, 1e6 + 8.0), roots(torus, Vec3(-1e6, 0.0, 0.0), Vec3.X, 2e6), 1e-6)
    }
}
