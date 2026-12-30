package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.straightOnCone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun aBSplineContactOnAPlaneCapturesMissedInteriorExtreme() {
        val plane = Plane(Frame.WORLD)
        // y(t) = 100 * (t^3 - 0.45 * t^2 + 0.06 * t) has y'(t) = 300 * (t - 0.1) * (t - 0.2), all > 0 at t = 0, 0.25, 0.5, 0.75, 1.
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val pts = listOf(Vec3(0.0, 0.0, 1.0), Vec3(1.0 / 3.0, 2.0, 1.0), Vec3(2.0 / 3.0, -11.0, 1.0), Vec3(1.0, 61.0, 1.0))
        val spline = BSplineCurve(3, knots, pts)
        val contact = ContactCurve(spline, plane)
        val stops = contact.outermost(axes, 0.0, 0.15)
        val box = Aabb.of((listOf(0.0, 0.15) + stops).map(contact::point))
        val peak = contact.point(0.1)
        assertTrue(peak.y > contact.point(0.15).y + 0.02, "peak $peak must lie well above endpoints")
        assertTrue(box.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside $box")
        val edge = Edge(contact, 0.0, 0.15, Vertex(contact.point(0.0)), Vertex(contact.point(0.15)))
        assertTrue(edge.bounds.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside edge bounds ${edge.bounds}")
    }

    private fun shortPeakIntersection(): IntersectionCurve {
        val offsetPlane = Plane(Frame(Vec3(0.0, 0.0, 1.0), Vec3.X, Vec3.Y))
        val cylinder = Cylinder(Frame(Vec3(0.0, 100.0, 0.0), Vec3.X, Vec3.Y), 1.0)
        val delta = 5e-8
        val left = (0..18).map { i -> 0.15 + (PI / 2.0 - delta - 0.15) * i / 18.0 }
        val right = (0..18).map { i -> PI / 2.0 + delta + (PI - 0.25 - (PI / 2.0 + delta)) * i / 18.0 }
        val angles = left + listOf(PI / 2.0) + right
        val points = angles.map { a -> Vec3(cos(a), 100.0 + sin(a), 1.0) }
        val tangents = angles.map { a -> Vec3(-sin(a), cos(a), 0.0) }
        val trace = Trace(points, tangents, closed = false, curvatures = List(angles.lastIndex) { 1.0 })
        return IntersectionCurve(offsetPlane, cylinder, trace)
    }

    @Test
    fun anIntersectionCurveOutermostCapturesPeakAtShortKnotPiece() {
        val spine = shortPeakIntersection()
        val end = spine.knots.last()
        val stops = spine.outermost(axes, 0.0, end)
        val box = Aabb.of((listOf(0.0, end) + stops).map(spine::point))
        val peak = Vec3(0.0, 101.0, 1.0)
        assertTrue(peak.y > maxOf(spine.point(0.0).y, spine.point(end).y) + 0.5, "peak $peak must lie well above endpoints")
        assertTrue(box.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside $box")
        val edge = Edge(spine, 0.0, end, Vertex(spine.point(0.0)), Vertex(spine.point(end)))
        assertTrue(edge.bounds.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside edge bounds ${edge.bounds}")
    }

    @Test
    fun anIntersectionCurveContactOnAPlaneCapturesPeakAtShortKnotPiece() {
        val spine = shortPeakIntersection()
        val contact = ContactCurve(spine, Plane(Frame.WORLD))
        val end = spine.knots.last()
        val stops = contact.outermost(axes, 0.0, end)
        val box = Aabb.of((listOf(0.0, end) + stops).map(contact::point))
        val peak = Vec3(0.0, 101.0, 0.0)
        assertTrue(peak.y > maxOf(contact.point(0.0).y, contact.point(end).y) + 0.5, "peak $peak must lie well above endpoints")
        assertTrue(box.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside $box")
        val edge = Edge(contact, 0.0, end, Vertex(contact.point(0.0)), Vertex(contact.point(end)))
        assertTrue(edge.bounds.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside edge bounds ${edge.bounds}")
    }

    @Test
    fun anAnalyticContactOnAPlaneTakesNoContactTangents() {
        val plane = Plane(Frame.fromZ(Vec3.ZERO, (Vec3.X + Vec3.Z).normalized()))
        val parabola = Parabola(Vec3(0.0, 0.0, 1.0), Vec3(2.0, 4.0, 2.0), Vec3(5.0, 0.0, 1.0))
        val contact = ContactCurve(parabola, plane)
        val before = ContactWork.rates
        val stops = contact.outermost(axes, 0.0, 1.0)
        assertEquals(0L, ContactWork.rates - before)
        val box = Aabb.of((listOf(0.0, 1.0) + stops).map(contact::point))
        (0..200).forEach { i ->
            val p = contact.point(i / 200.0)
            assertTrue(box.contains(p, Tolerance.DEFAULT.linear), "$p outside $box")
        }
    }

    @Test
    fun aShortCircumferentialLineOnAConeIsNotTreatedAsStraight() {
        val bigCone = Cone(Frame.WORLD, 10.0, 0.25)
        val spine = Line(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
        val from = -3e-6
        val to = 4e-6
        assertFalse(straightOnCone(bigCone, spine, from, to))
        val contact = ContactCurve(spine, bigCone)
        val pieces = contact.pieces(from to to)
        assertTrue(pieces.all { it.third > 0.0 }, "circumferential line must have positive turn bound: $pieces")
        val stops = contact.outermost(axes, from, to)
        val box = Aabb.of((listOf(from, to) + stops).map(contact::point))
        assertTrue(box.contains(contact.point(0.0), Tolerance.DEFAULT.linear), "midpoint ${contact.point(0.0)} outside $box")
    }

    @Test
    fun aSlightlyTiltedLargeCircleOnAConeCapturesItsAxialExcursion() {
        val largeCone = Cone(Frame.WORLD, 100.0, 0.5)
        val tilt = 8e-7
        val frame = Frame.fromZ(Vec3(0.0, 0.0, 5.0), Vec3(tilt, 0.0, 1.0), Vec3.Y)
        val spine = Circle(frame, 100.0)
        val contact = ContactCurve(spine, largeCone)
        val stops = contact.outermost(axes, 0.0, 2.5)
        val box = Aabb.of((listOf(0.0, 2.5) + stops).map(contact::point))
        val peak = contact.point(PI / 2.0)
        val endMaxZ = maxOf(contact.point(0.0).z, contact.point(2.5).z)
        assertTrue(peak.z - endMaxZ > 2e-5, "tilted circle must rise along z: $peak vs $endMaxZ")
        assertTrue(box.contains(peak, Tolerance.DEFAULT.linear), "peak $peak outside $box")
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
