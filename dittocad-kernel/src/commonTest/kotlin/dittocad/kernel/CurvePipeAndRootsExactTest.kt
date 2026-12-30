package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.Harmonic
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.framed
import dittocad.kernel.geometry.from
import dittocad.kernel.geometry.halvings
import dittocad.kernel.geometry.touchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Exact output-identity and 10 vs 1,000 scale tests for packed math, curve, pipe, box-clip and mass paths. */
class CurvePipeAndRootsExactTest {
    private val frame = Frame.fromZ(Vec3(1.5, -2.0, 0.75), Vec3(1.0, 2.0, 3.0))

    @Test
    fun matrixFormAndEigenRangeMatchReference() {
        val random = Random(11)
        repeat(40) {
            val a = random.nextDouble(-5.0, 5.0)
            val b = random.nextDouble(-5.0, 5.0)
            val c = random.nextDouble(-5.0, 5.0)
            val d = if (it % 4 == 0) 0.0 else random.nextDouble(-3.0, 3.0)
            val e = if (it % 4 == 0) 0.0 else random.nextDouble(-3.0, 3.0)
            val f = if (it % 4 == 0) 0.0 else random.nextDouble(-3.0, 3.0)
            val m = Matrix3(Vec3(a, d, e), Vec3(d, b, f), Vec3(e, f, c))
            val v = Vec3(random.nextDouble(-4.0, 4.0), random.nextDouble(-4.0, 4.0), random.nextDouble(-4.0, 4.0))
            assertEquals(v dot (m * v), m.form(v), 1e-12)
            val range = m.symmetricEigenRange()
            assertTrue(range.start <= range.endInclusive)
            val unit = v.normalized()
            val rayleigh = m.form(unit)
            assertTrue(rayleigh in (range.start - 1e-10)..(range.endInclusive + 1e-10))
        }
    }

    @Test
    fun placementFrameTransformAndAabbMatchReference() {
        val random = Random(17)
        val rotation = Transform.rotation(Vec3(1.0, -2.0, 3.0), 0.73, Vec3(2.0, 1.0, -0.5))
        val second = Transform.rotation(Vec3(-1.0, 0.5, 2.0), -1.1, Vec3(-1.0, 3.0, 0.25))
        val composed = second after rotation
        repeat(30) {
            val p = Vec3(random.nextDouble(-5.0, 5.0), random.nextDouble(-5.0, 5.0), random.nextDouble(-5.0, 5.0))
            assertEquals(frame.origin + frame.x * p.x + frame.y * p.y + frame.z * p.z, frame.toWorld(p))
            val expectedLocal = Vec3((p - frame.origin) dot frame.x, (p - frame.origin) dot frame.y, (p - frame.origin) dot frame.z)
            assertEquals(expectedLocal, frame.toLocal(p))
            assertTrue(second.point(rotation.point(p)).distanceTo(composed.point(p)) <= 1e-12)
            val box = Aabb(p, p + Vec3(1.2, 2.3, 0.7))
            val dir = Vec3(random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0)).normalized()
            val origin = Vec3(random.nextDouble(-3.0, 3.0), random.nextDouble(-3.0, 3.0), random.nextDouble(-3.0, 3.0))
            assertEquals(box.corners.maxOf { (it - origin) dot dir }, box.reachAlong(origin, dir), 1e-12)
            assertEquals(box.min.hashCode() * (Int.SIZE_BITS - 1) + box.max.hashCode(), box.hashCode())
            val placed = rotation.placed(box)
            for (corner in box.corners) assertTrue(placed.contains(rotation.point(corner), 1e-12))
        }
    }

    @Test
    fun framedAnalyticSurfacesMatchPointAndDerivativesBitForBit() {
        val surfaces: List<Surface> = listOf(
            Plane(frame),
            Cylinder(frame, 3.5),
            Cone(frame, 2.2, 0.35),
            Sphere(frame, 4.1),
            Torus(frame, 5.0, 1.4),
        )
        val into = DoubleArray(Framed.SIZE)
        val uvs = listOf(Vec2(0.0, 0.0), Vec2(1.23, -0.45), Vec2(4.7, 1.1), Vec2(5.9, -1.2))
        for (surface in surfaces) {
            for (uv in uvs) {
                surface.framed(uv.x, uv.y, into)
                val p = surface.point(uv)
                val (du, dv) = surface.derivatives(uv)
                assertEquals(p.x, into[Framed.POINT])
                assertEquals(p.y, into[Framed.POINT + 1])
                assertEquals(p.z, into[Framed.POINT + 2])
                assertEquals(du.x, into[Framed.ALONG_U])
                assertEquals(du.y, into[Framed.ALONG_U + 1])
                assertEquals(du.z, into[Framed.ALONG_U + 2])
                assertEquals(dv.x, into[Framed.ALONG_V])
                assertEquals(dv.y, into[Framed.ALONG_V + 1])
                assertEquals(dv.z, into[Framed.ALONG_V + 2])
            }
        }
    }

    @Test
    fun harmonicZerosMinimaGrazesAndShiftMatchExpected() {
        val simple = Harmonic(0.0, 1.0, 0.0, 0.0, 0.0)
        val simpleZeros = simple.zeros()
        assertEquals(2, simpleZeros.size)
        assertEquals(PI / 2, simpleZeros[0].at, 1e-12)
        assertEquals(3 * PI / 2, simpleZeros[1].at, 1e-12)
        val doubleRoot = Harmonic(1.0, 1.0)
        val doubled = doubleRoot.zeros()
        assertEquals(1, doubled.size)
        assertTrue(doubled[0].double)
        assertEquals(PI, doubled[0].at, 1e-6)
        val fourthOrder = Harmonic(1.0, 1.0) product Harmonic(1.0, 1.0)
        val quartic = fourthOrder.zeros()
        assertEquals(1, quartic.size)
        assertTrue(quartic[0].double)
        assertEquals(PI, quartic[0].at, 1e-4)
        val grazing = Harmonic(1.0 + 1e-15, 1.0)
        assertEquals(1, grazing.grazes { false }.size)
        val shifted = Harmonic(0.3, 0.7, -0.4, 0.2, 0.5).from(0.8)
        assertEquals(Harmonic(0.3, 0.7, -0.4, 0.2, 0.5)(0.8 + 1.1), shifted(1.1), 1e-12)
        val diff = Harmonic(1.0, 2.0, 3.0, 4.0, 5.0) - Harmonic(0.5, 1.5, 2.5, 3.5, 4.5)
        assertEquals(Harmonic(0.5, 0.5, 0.5, 0.5, 0.5), diff)
    }

    @Test
    fun curvesAndParabolaEvaluationsAndParametersAreExact() {
        val line = Line(Vec3(1.0, 2.0, 3.0), Vec3(1.0, -2.0, 2.0).normalized())
        val circle = Circle(frame, 4.2)
        val ellipse = Ellipse(frame, 6.0, 1.5)
        val section = TorusSection(frame.origin, frame.z, frame.x, frame.y, 5.0, 2.0)
        val parabola = Parabola(Vec3(0.0, 0.0, 0.0), Vec3(3.0, 4.0, 1.0), Vec3(7.0, 0.5, -2.0))
        val buf = DoubleArray(3)
        for (t in listOf(0.2, 1.1, 2.7, 4.5)) {
            assertEquals(t, line.parameter(line.point(t)), 1e-12)
            assertEquals(t, circle.parameter(circle.point(t)), 1e-12)
            assertEquals(t, ellipse.parameter(ellipse.point(t)), 1e-10)
            parabola.pointInto(t / 5.0, buf)
            val pp = parabola.point(t / 5.0)
            assertEquals(pp, Vec3(buf[0], buf[1], buf[2]))
            assertEquals(t / 5.0, parabola.parameter(pp), 1e-10)
        }
        section.pointInto(2.2, buf)
        assertEquals(section.point(2.2), Vec3(buf[0], buf[1], buf[2]))
        assertEquals(2.2, section.parameter(section.point(2.2)), 1e-10)
        assertTrue(section.extremes(frame.z).isNotEmpty())
        val box = Aabb(Vec3(0.5, 0.5, -0.5), Vec3(4.5, 3.0, 1.5))
        val span = assertNotNull(parabola.spanWithin(box, 0.0))
        assertTrue(span.first < span.second)
        assertTrue(box.contains(parabola.point((span.first + span.second) / 2.0), 1e-9))
    }

    @Test
    fun pipeConstantAndEasedCanalMatchGeometryAndCurvature() {
        val plane = Plane(Frame.WORLD)
        val circlePipe = Pipe(Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 6.0), 2.0, plane, 0.0)
        for (u in listOf(0.3, 1.8, 4.1)) {
            for (v in listOf(0.2, 2.0, 5.1)) {
                val uv = Vec2(u, v)
                val p = circlePipe.point(uv)
                val n = circlePipe.normal(uv)
                assertEquals(1.0, n.length, 1e-12)
                assertEquals(0.0, circlePipe.signedDistance(p), 1e-11)
                val back = circlePipe.parameters(p)
                assertEquals(p.distanceTo(circlePipe.point(back)), 0.0, 1e-11)
                val (du, dv) = circlePipe.derivatives(uv)
                assertEquals(0.0, du dot n, 1e-11)
                assertEquals(0.0, dv dot n, 1e-11)
            }
        }
        val law = Easing(1.4, 2.2, 0.0, 6.0)
        val spine = EasedSpine(Line(Vec3.ZERO, Vec3.X), Vec3(0.0, 1.0, 1.0), 0.0, law, 0.0..6.0)
        val canal = Pipe(spine, law.from, plane, 0.0, law = law)
        val uv = Vec2(3.0, 1.2)
        val at = canal.point(uv)
        assertEquals(0.0, canal.signedDistance(at), 1e-9)
        assertEquals(0.0, canal.point(canal.parameters(at)).distanceTo(at), 1e-9)
        assertTrue(canal.easedCurvature(at, 1.0) > 0.0)
        assertEquals(0.0, canal.easedCurvature(Vec3(100.0, 100.0, 100.0), 1.0))
    }

    @Test
    fun curveContactHalvingsAndTouchNearAreExact() {
        val cyl = Cylinder(Frame.WORLD, 2.0)
        val line = Line(Vec3(-5.0, 0.0, 1.0), Vec3.X)
        val hit = curveSurfaceContact(line, 0.0, 10.0, cyl, Tolerance.DEFAULT)
        assertEquals(2, hit.parameters.size)
        assertEquals(3.0, hit.parameters[0], 1e-12)
        assertEquals(7.0, hit.parameters[1], 1e-12)
        val sphere = Sphere(Frame.WORLD, 2.0)
        val tangent = Line(Vec3(-5.0, 2.0, 0.0), Vec3.X)
        val touch = curveSurfaceContact(tangent, 0.0, 10.0, sphere, Tolerance.DEFAULT)
        assertEquals(1, touch.parameters.size)
        assertEquals(5.0, touch.parameters[0], 1e-12)
        val pieces = halvings(0.0, 4.0) { a, b -> if (b - a <= 0.5) listOf((a + b) / 2.0) else null }
        assertEquals(8, pieces.size)
        assertEquals(0.25, pieces.first(), 1e-12)
        assertEquals(3.75, pieces.last(), 1e-12)
        val rate = OfNumber { t -> t - 1.25 }
        assertEquals(1.25, touchNear(rate, 1.25 + 1e-6, 0.0, 3.0), 1e-12)
    }

    @Test
    fun bSplineBoxOverIsExactAndConstantInUnrelatedSpans() {
        val small = wavyPatch(10)
        val large = wavyPatch(1000)
        val boxSmall = assertNotNull(small.boxOver(4.2, 4.8, 0.2, 0.8))
        for (i in 0..8) {
            for (j in 0..8) {
                val u = 4.2 + 0.6 * i / 8
                val v = 0.2 + 0.6 * j / 8
                assertTrue(boxSmall.contains(small.point(Vec2(u, v)), 1e-12))
            }
        }
        SplineWork.boxControls = 0L
        small.boxOver(4.2, 4.8, 0.2, 0.8)
        val workSmall = SplineWork.boxControls
        SplineWork.boxControls = 0L
        val boxLarge = assertNotNull(large.boxOver(4.2, 4.8, 0.2, 0.8))
        val workLarge = SplineWork.boxControls
        assertEquals(workSmall, workLarge)
        assertEquals(boxSmall, boxLarge)
    }

    @Test
    fun massPropertiesAndBoundedAreaRemainExact() {
        val box = Solids.box(Vec3(3.0, 4.0, 5.0), "box").orFail()
        val boxProps = MassProperties.of(box)
        assertEquals(60.0, boxProps.volume, 1e-9)
        assertEquals(94.0, boxProps.area, 1e-9)
        assertEquals(Vec3(1.5, 2.0, 2.5), boxProps.centroid)
        val cyl = Solids.cylinder(2.0, 5.0, "cyl").orFail()
        val cylProps = MassProperties.of(cyl)
        assertEquals(PI * 4.0 * 5.0, cylProps.volume, 1e-6)
        assertEquals(2.0 * PI * 4.0 + TWO_PI * 2.0 * 5.0, cylProps.area, 1e-6)
        assertTrue(cyl.faces.all { abs(it.boundedArea()) > 0.0 })
    }

    private fun wavyPatch(spans: Int): BSplineSurface {
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = spans + 3
        val net = List(rows) { r ->
            val x = r.toDouble()
            val z = 0.4 * sin(x * 0.5)
            listOf(Vec3(x, 0.0, z), Vec3(x, 2.0, z + 0.2 * cos(x * 0.3)))
        }
        val weights = List(rows) { r -> listOf(1.0 + 0.1 * (r % 3), 1.0 + 0.05 * (r % 2)) }
        return BSplineSurface(3, 1, knotsU, knotsV, net, weights)
    }
}
