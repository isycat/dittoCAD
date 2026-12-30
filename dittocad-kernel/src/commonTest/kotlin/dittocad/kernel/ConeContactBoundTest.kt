package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curvature
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConeContactBoundTest {
    private val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    private val cone = Cone(Frame.WORLD, 4.0, 0.25)

    @Test
    fun aStraightMeridianContactOnAConeTakesNoTangentsAtAnyLength() {
        for (length in listOf(10.0, 1000.0)) {
            val spine = Line(Vec3(5.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0))
            val contact = ContactCurve(spine, cone)
            val before = ContactWork.rates
            val stops = contact.outermost(axes, 0.0, length)
            assertEquals(0L, ContactWork.rates - before)
            assertTrue(stops.isEmpty())
            val pieces = contact.pieces(0.0 to length)
            assertTrue(pieces.all { it.third == 0.0 })
            val box = Aabb.of(listOf(contact.point(0.0), contact.point(length)))
            (0..200).forEach { i ->
                assertTrue(box.contains(contact.point(length * i / 200.0), Tolerance.DEFAULT.linear))
            }
        }
    }

    @Test
    fun aCoaxialCircleContactOnAConeTakesNoTangents() {
        val spine = Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 6.0)
        val contact = ContactCurve(spine, cone)
        val before = ContactWork.rates
        val stops = contact.outermost(axes, 0.2, 5.5)
        assertEquals(0L, ContactWork.rates - before)
        val box = Aabb.of((listOf(0.2, 5.5) + stops).map(contact::point))
        (0..400).forEach { i ->
            val p = contact.point(0.2 + (5.5 - 0.2) * i / 400.0)
            assertTrue(box.contains(p, Tolerance.DEFAULT.linear), "$p outside $box")
        }
    }

    @Test
    fun anEvenDistanceContactOnAConeRespectsItsTurnBound() {
        val ball = 1.0
        val slope = 0.25
        val offsetRadius = 4.0 + ball * hypot(1.0, slope)
        val outside = ContactCurve(Circle(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y), offsetRadius + slope), cone)
        val insideRadius = 4.0 - ball * hypot(1.0, slope)
        val inside = ContactCurve(Circle(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y), insideRadius + slope), cone)
        listOf(outside, inside).forEach { contact ->
            contact.pieces().forEach { (from, to, bend) ->
                assertTrue(bend.isFinite(), "$contact had infinite bend over $from..$to")
                val tangents = (0..200).map { contact.derivative(from + (to - from) * it / 200.0).normalized() }
                val turned = tangents.zipWithNext().sumOf { (a, b) -> acos((a dot b).coerceIn(-1.0, 1.0)) }
                assertTrue(turned <= bend + 1e-9, "$contact turns $turned from $from to $to, bound $bend")
            }
        }
    }

    @Test
    fun aBSplineContactOnAPlaneTakesNoContactTangentsAt10And1000Spans() {
        val plane = Plane(Frame.fromZ(Vec3.ZERO, (Vec3.X + Vec3.Z).normalized()))
        fun ratesFor(spans: Int): Long {
            val knots = List(3) { 0.0 } + (0..spans).map(Int::toDouble) + List(3) { spans.toDouble() }
            val pts = List(spans + 3) { i -> Vec3(i.toDouble(), sin(i * 0.4), cos(i * 0.3)) }
            val spline = BSplineCurve(3, knots, pts)
            val contact = ContactCurve(spline, plane)
            val before = ContactWork.rates
            val stops = contact.outermost(axes, 2.0, 5.0)
            val rates = ContactWork.rates - before
            val box = Aabb.of((listOf(2.0, 5.0) + stops).map(contact::point))
            (0..200).forEach { i ->
                val p = contact.point(2.0 + 3.0 * i / 200.0)
                assertTrue(box.contains(p, 1e-5), "$p outside $box")
            }
            return rates
        }
        assertEquals(0L, ratesFor(10))
        assertEquals(0L, ratesFor(1000))
    }

    @Test
    fun aBSplineBoundBesideAKnotNeverExceedsItsSpanBoundAndScalesConstantly() {
        fun check(spans: Int): Pair<Double, Long> {
            val knots = List(4) { 0.0 } + (0..spans).map(Int::toDouble) + List(4) { spans.toDouble() }
            val pts = List(spans + 4) { i -> Vec3(i.toDouble(), sin(i * 0.7), cos(i * 0.5)) }
            val ws = List(pts.size) { i -> 1.0 + 0.125 * sin(i.toDouble()) }
            val curve = BSplineCurve(4, knots, pts, ws)
            val at = 3.0
            val fullSpan = curve.curvatureOver(at, at + 1.0)
            val before = SplineWork.bendControls
            val tiny = curve.curvatureOver(at.nextUp(), at + 1e-6)
            val read = SplineWork.bendControls - before
            val actual = curve.curvature(at.nextUp()).length
            assertTrue(tiny >= actual && tiny <= fullSpan * 2.0, "tiny=$tiny fullSpan=$fullSpan actual=$actual")
            return tiny to read
        }
        val small = check(10)
        val large = check(1000)
        assertEquals(small.second, large.second)
        assertEquals(small.first, large.first, 1e-12)
    }
}
