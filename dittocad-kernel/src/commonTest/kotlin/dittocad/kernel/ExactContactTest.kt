package dittocad.kernel

import dittocad.kernel.exact.ExactCylinder
import dittocad.kernel.exact.ExactPlane
import dittocad.kernel.exact.ExactSphere
import dittocad.kernel.exact.ExactVec
import dittocad.kernel.exact.RulingContact
import dittocad.kernel.exact.Surd
import dittocad.kernel.exact.coincides
import dittocad.kernel.exact.quadric
import dittocad.kernel.exact.rulingContact
import dittocad.kernel.math.Vec3
import dittocad.numbers.Rational
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where surfaces touch, and whether they are one, decided exactly on their definitions: a tee of equal cylinders touches
 * at two points, the same tee with one radius a thousandth of a millimetre larger touches nowhere, and 0.1 + 0.2 is 0.3.
 */
class ExactContactTest {
    private fun r(n: Long, d: Long = 1) = Rational.of(n, d)

    private fun at(x: Long, y: Long, z: Long) = ExactVec(r(x), r(y), r(z))

    private val origin = at(0, 0, 0)
    private val alongX = at(1, 0, 0)
    private val alongZ = at(0, 0, 1)

    private fun assertPoints(expected: List<Vec3>, actual: List<Vec3>) {
        assertEquals(expected.size, actual.size, "$actual")
        expected.forEach { e -> assertTrue(actual.any { it.distanceTo(e) <= 1e-12 }, "$e among $actual") }
    }

    @Test
    fun aTeeOfEqualCylindersTouchesWhereItsTwoEllipsesCross() {
        val upright = ExactCylinder(origin, alongZ, r(25))
        val across = ExactCylinder(origin, alongX, r(25))
        val contact = assertIs<RulingContact.Touches>(rulingContact(upright, across.quadric()))
        assertPoints(listOf(Vec3(0.0, 5.0, 0.0), Vec3(0.0, -5.0, 0.0)), contact.touching)
        assertEquals(emptyList(), contact.isolated)
    }

    @Test
    fun aTeeWithOneRadiusAThousandthLargerTouchesNowhere() {
        val upright = ExactCylinder(origin, alongZ, r(5001 * 5001L, 1_000_000))
        val across = ExactCylinder(origin, alongX, r(25))
        assertEquals(RulingContact.Crossing, rulingContact(upright, across.quadric()))
    }

    @Test
    fun anInclinedTeeOfEqualCylindersStillTouches() {
        // Axes (1, 2, 2) and (2, -2, 1) are perpendicular and meet at (1, 1, 1); neither is normalised.
        val first = ExactCylinder(at(1, 1, 1), at(1, 2, 2), r(9, 4))
        val second = ExactCylinder(at(1, 1, 1), at(2, -2, 1), r(9, 4))
        val contact = assertIs<RulingContact.Touches>(rulingContact(first, second.quadric()))
        assertEquals(2, contact.touching.size)
        // The touching points lie on both axes' common normal, (1, 2, 2) × (2, -2, 1) = (6, 3, -6), at the radius.
        val normal = Vec3(6.0, 3.0, -6.0) / 9.0
        assertPoints(listOf(Vec3(1.0, 1.0, 1.0) + normal * 1.5, Vec3(1.0, 1.0, 1.0) - normal * 1.5), contact.touching)
    }

    @Test
    fun vivianisCylinderTouchesItsSphereWhereItsCurveCrossesItself() {
        val sphere = ExactSphere(origin, r(100))
        val cylinder = ExactCylinder(at(5, 0, 0), alongZ, r(25))
        val contact = assertIs<RulingContact.Touches>(rulingContact(cylinder, sphere.quadric()))
        assertPoints(listOf(Vec3(10.0, 0.0, 0.0)), contact.touching)
    }

    @Test
    fun aSphereOutsideACylinderTouchesItAtOneIsolatedPoint() {
        val cylinder = ExactCylinder(origin, alongZ, r(25))
        val sphere = ExactSphere(at(8, 0, 0), r(9))
        val contact = assertIs<RulingContact.Touches>(rulingContact(cylinder, sphere.quadric()))
        assertEquals(emptyList(), contact.touching)
        assertPoints(listOf(Vec3(5.0, 0.0, 0.0)), contact.isolated)
    }

    @Test
    fun cylindersOfDifferentRadiiCrossWithoutTouching() {
        val upright = ExactCylinder(origin, alongZ, r(25))
        val across = ExactCylinder(at(0, 0, 3), alongX, r(4))
        assertEquals(RulingContact.Crossing, rulingContact(upright, across.quadric()))
    }

    @Test
    fun coincidenceIsExact() {
        val tenth = r(1, 10)
        val sum = ExactVec(Rational.ZERO, Rational.ZERO, tenth + r(2, 10))
        val plane = ExactPlane(ExactVec(Rational.ZERO, Rational.ZERO, r(3, 10)), alongZ)
        assertTrue(plane.coincides(ExactPlane(sum, at(0, 0, 7))), "0.1 + 0.2 lies on the plane at 0.3")
        assertFalse(plane.coincides(ExactPlane(ExactVec.of(Vec3(0.0, 0.0, 0.1 + 0.2)), alongZ)), "the double 0.1 + 0.2 does not")
        assertTrue(ExactCylinder(at(0, 0, 4), at(0, 0, 2), r(9)).coincides(ExactCylinder(origin, alongZ, r(9))))
        assertFalse(ExactCylinder(at(0, 1, 4), at(0, 0, 2), r(9)).coincides(ExactCylinder(origin, alongZ, r(9))))
        assertTrue(ExactSphere(at(1, 2, 3), r(4)).coincides(ExactSphere(at(1, 2, 3), r(4))))
    }

    @Test
    fun surdSignsAreExact() {
        val two = r(2)
        // 1.4142 − √2 is just below zero; 1.4143 − √2 just above.
        assertEquals(-1, Surd(r(14142, 10000), -Rational.ONE, two).signum)
        assertEquals(1, Surd(r(14143, 10000), -Rational.ONE, two).signum)
        assertEquals(0, (Surd(Rational.ZERO, Rational.ONE, two) * Surd(Rational.ZERO, Rational.ONE, two) + -two).signum)
    }
}
