package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** How many times as fast a patch's v runs before its knot as after it. */
private const val FAST = 5.0

/** How far that patch's lines along v lean from those along u, in radians. */
private const val LEAN = 0.1

/** How wide that patch is along u. */
private const val WIDTH = 4.0

/** Cubic knots over three pieces and quadratic knots over two, each clamped. */
private val CUBIC = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0, 3.0)
private val QUADRATIC = listOf(0.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0)

/** A whole circle as a rational quadratic: nine points round a square, the corners weighted by the cosine of 45°. */
private val TURN = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0)
private val SQUARE =
    listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
private val TURN_WEIGHTS = List(9) { if (it % 2 == 0) 1.0 else sqrt(0.5) }

/**
 * The control values of a polynomial over [knots], from its polar form: the form's value at each run of [degree]
 * knots. [polar] is given those knots.
 */
private fun control(degree: Int, knots: List<Double>, polar: (List<Double>) -> Double): List<Double> =
    (0 until knots.size - degree - 1).map { polar(knots.subList(it + 1, it + 1 + degree)) }

/** The polar forms of t, t² and t³. */
private val mean = { k: List<Double> -> k.average() }
private val pairs = { k: List<Double> ->
    k.indices.sumOf { a -> (a + 1 until k.size).sumOf { b -> k[a] * k[b] } } /
        (k.size * (k.size - 1) / 2)
}
private val product = { k: List<Double> -> k.reduce(Double::times) }

/** The integral of the i-th basis function of [degree] over [knots]: its knots' reach over its order. */
private fun basisIntegral(degree: Int, knots: List<Double>, i: Int): Double = (knots[i + degree + 1] - knots[i]) / (degree + 1)

/** Three-point Gauss–Legendre: exact for a polynomial of degree five. */
private fun gauss3(from: Double, to: Double, f: (Double) -> Double): Double {
    val (middle, half) = (from + to) / 2 to (to - from) / 2
    val reach = half * sqrt(0.6)
    return half * (5.0 * f(middle - reach) + 8.0 * f(middle) + 5.0 * f(middle + reach)) / 9.0
}

/** As many steps of the three-point rule over each stretch of a round hole's angle: the rule's error falls with their sixth power. */
private const val ROUND_STEPS = 200

private val HEIGHTS = listOf(
    listOf(2.0, 2.4, 2.2, 2.0),
    listOf(2.3, 3.5, 3.1, 2.1),
    listOf(2.6, 3.0, 4.2, 2.5),
    listOf(2.2, 3.8, 2.9, 2.7),
    listOf(2.5, 3.2, 3.6, 2.4),
    listOf(2.1, 2.6, 2.3, 2.2),
)

class BSplineTest {
    private val chord = 0.01

    @Test
    fun aRationalQuadraticIsACircle() {
        val circle = BSplineCurve(2, TURN, SQUARE.map { (x, y) -> Vec3(3.0 * x, 3.0 * y, 1.0) }, TURN_WEIGHTS)
        (0..80).map { it * 0.05 }.forEach { t ->
            val p = circle.point(t)
            val radial = Vec3(p.x, p.y, 0.0)
            assertNear(3.0, radial.length, 1e-14, "radius at $t")
            assertNear(1.0, p.z, 1e-14, "height at $t")
            val velocity = circle.derivative(t)
            assertNear(0.0, (velocity dot radial) / velocity.length, 1e-13, "tangent at $t")
            assertTrue((radial cross velocity).z > 0.0, "it turns anticlockwise at $t")
            val bend = (velocity cross circle.secondDerivative(t)).length / (velocity.length * velocity.length * velocity.length)
            assertNear(1.0 / 3.0, bend, 1e-12, "curvature at $t")
        }
        // The parameter is not the angle, yet each point's parameter is found.
        listOf(0.3, 1.0, 2.2, 3.9, 5.5).forEach { angle ->
            val p = Vec3(3.0 * cos(angle), 3.0 * sin(angle), 1.0)
            assertNear(p, circle.point(circle.parameter(p)), 1e-12, "the point at $angle")
            assertNear(
                p,
                circle.point(circle.parameter(p * 1.5 - Vec3(0.0, 0.0, 2.0))),
                1e-9,
                "the point nearest one off the circle at $angle",
            )
        }
    }

    @Test
    fun aCubicOverThreePiecesIsItsPolynomial() {
        val points = control(3, CUBIC, mean).zip(control(3, CUBIC, pairs)).zip(control(3, CUBIC, product)) { (x, y), z -> Vec3(x, y, z) }
        val curve = BSplineCurve(3, CUBIC, points)
        (0..30).map { it * 0.1 }.forEach { t ->
            assertNear(Vec3(t, t * t, t * t * t), curve.point(t), 1e-13, "point at $t")
            assertNear(Vec3(1.0, 2 * t, 3 * t * t), curve.derivative(t), 1e-12, "derivative at $t")
            assertNear(Vec3(0.0, 2.0, 6 * t), curve.secondDerivative(t), 1e-11, "second derivative at $t")
        }
        assertEquals(listOf(0.0, 3.0), listOf(curve.from, curve.to))
        assertTrue(curve.extremes(Vec3(1.0, -3.0, 0.0)).single().let { abs(it - 1.0 / 6.0) < 1e-9 }, "t - 3t² turns at a sixth")
    }

    /**
     * A search for a corner that runs away asks a surface its distance from a point at infinity: a B-spline answers as
     * every other surface does, with no number, where it stopped the move it was asked in (regression case 388).
     */
    @Test
    fun aPatchIsNoDistanceFromAPointThatIsNowhere() {
        val (u1, u2) = control(3, CUBIC, mean) to control(3, CUBIC, pairs)
        val (v1, v2) = control(2, QUADRATIC, mean) to control(2, QUADRATIC, product)
        val patch =
            BSplineSurface(3, 2, CUBIC, QUADRATIC, u1.indices.map { i -> v1.indices.map { j -> Vec3(u1[i], v1[j], u2[i] * v2[j]) } })
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { nowhere ->
            assertTrue(patch.signedDistance(Vec3(1.0, nowhere, 0.5)).isNaN(), "from a point at $nowhere")
            assertTrue(
                Plane(Frame.WORLD).signedDistance(Vec3(1.0, 0.5, nowhere)).let {
                    it.isNaN() || it.isInfinite()
                },
                "a plane's, from $nowhere",
            )
        }
        assertNear(0.0, patch.signedDistance(Vec3(1.0, 1.0, 1.0)), what = "from a point of it")
    }

    /**
     * A flat patch whose v runs five times as fast before a knot written three times as after it, as a surface carried
     * on past its side is written, its lines along u and along v leaning close: a point a little before the knot is
     * found where it lies under it, not at the knot. A search starting on the knot steps by the slopes of the piece
     * after it, back five times too far, and with the lines leaning close every share of that step leads further off.
     */
    @Test
    fun aPointBeforeAKnotWhereAPatchChangesSpeedIsFoundUnderIt() {
        val (alongU, alongV) = Vec3.X to Vec3(cos(LEAN), sin(LEAN), 0.0)
        val ys = listOf(0.0, FAST / 3, 2 * FAST / 3, FAST, FAST + 1.0 / 3, FAST + 2.0 / 3, FAST + 1.0)
        val patch = BSplineSurface(
            3,
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0),
            (0..3).map { i -> ys.map { y -> alongU * (WIDTH * i / 3) + alongV * y } },
        )
        val normal = (alongU cross alongV).normalized()
        // Half way along u, a tenth back along v from the knot, a little across.
        for (across in listOf(0.2, 0.3, 0.4)) {
            val under = alongU * (WIDTH / 2 + across) + alongV * (FAST - 0.1)
            val p = under + normal * 0.01
            val uv = patch.parameters(p)
            assertTrue(patch.point(uv).distanceTo(under) <= 1e-9, "the point under $p, found ${patch.point(uv)} at $uv")
            assertNear(0.01, patch.signedDistance(p), 1e-9, "height of $p")
        }
    }

    @Test
    fun aPatchIsItsPolynomial() {
        // (u, v, u² v²), cubic along u and quadratic along v.
        val (u1, u2) = control(3, CUBIC, mean) to control(3, CUBIC, pairs)
        val (v1, v2) = control(2, QUADRATIC, mean) to control(2, QUADRATIC, product)
        val patch =
            BSplineSurface(3, 2, CUBIC, QUADRATIC, u1.indices.map { i -> v1.indices.map { j -> Vec3(u1[i], v1[j], u2[i] * v2[j]) } })
        assertEquals(null, patch.periodU)
        for (u in listOf(0.0, 0.4, 1.0, 1.7, 2.5, 3.0)) {
            for (v in listOf(0.0, 0.6, 1.0, 1.3, 2.0)) {
                val uv = Vec2(u, v)
                val p = Vec3(u, v, u * u * v * v)
                assertNear(p, patch.point(uv), 1e-13, "point at $uv")
                val (du, dv) = patch.derivatives(uv)
                assertNear(Vec3(1.0, 0.0, 2 * u * v * v), du, 1e-12, "du at $uv")
                assertNear(Vec3(0.0, 1.0, 2 * u * u * v), dv, 1e-12, "dv at $uv")
                val normal = Vec3(-2 * u * v * v, -2 * u * u * v, 1.0).normalized()
                assertNear(normal, patch.normal(uv), 1e-12, "normal at $uv")
            }
        }
        for (uv in listOf(Vec2(0.4, 0.6), Vec2(1.7, 1.3), Vec2(2.5, 0.2), Vec2(1.0, 1.0))) {
            val p = patch.point(uv)
            val above = p + patch.normal(uv) * 0.05
            assertNear(p, patch.point(patch.parameters(above)), 1e-9, "the point under one above $uv")
            assertNear(0.05, patch.signedDistance(above), 1e-9, "height above $uv")
        }
    }

    @Test
    fun wrongKnotsAreRefused() {
        assertFailsWith<Exception> { BSplineCurve(3, QUADRATIC, List(4) { Vec3(it.toDouble(), 0.0, 0.0) }) }
        assertFailsWith<Exception> { BSplineCurve(2, listOf(0.0, 0.0, 0.0, 2.0, 1.0, 3.0, 3.0), List(4) { Vec3(it.toDouble(), 0.0, 0.0) }) }
        assertFailsWith<Exception> { BSplineCurve(2, QUADRATIC, List(4) { Vec3(it.toDouble(), 0.0, 0.0) }, listOf(1.0, 1.0, -1.0, 1.0)) }
    }

    @Test
    fun aBlockWithABulgedTopHasItsKnotsVolume() {
        val heights = HEIGHTS
        val body = bulgedBlock(4.0, 3.0, heights)
        val properties = checkedProperties(body)
        val exact = heights.indices.sumOf { i ->
            heights[i].indices.sumOf { j ->
                heights[i][j] * (4.0 / 3.0) * basisIntegral(3, CUBIC, i) * (3.0 / 2.0) *
                    basisIntegral(2, QUADRATIC, j)
            }
        }
        assertNear(exact, properties.volume, 1e-10, "volume")

        val top = checkNotNull(body.faceNamed(FaceName("top")))
        val surface = top.surface as BSplineSurface
        assertEquals(Containment.INSIDE, top.locate(surface.point(Vec2(1.3, 0.7)), Tolerance.DEFAULT))
        assertEquals(Containment.BOUNDARY, top.locate(surface.point(Vec2(1.3, 0.0)), Tolerance.DEFAULT))
        assertEquals(Containment.BOUNDARY, top.locate(Vec3(4.0, 3.0, heights[5][3]), Tolerance.DEFAULT))

        assertFaithful(body, properties)
    }

    @Test
    fun aBarrelClosedInUHasItsProfilesVolume() {
        val profile =
            BSplineCurve(2, QUADRATIC, listOf(Vec3(10.0, 0.0, 0.0), Vec3(15.0, 0.0, 5.0), Vec3(15.0, 0.0, 15.0), Vec3(10.0, 0.0, 20.0)))
        val body = barrel(profile)
        val side = checkNotNull(body.faceNamed(FaceName("side")))
        val surface = side.surface as BSplineSurface
        assertEquals(4.0, surface.periodU)
        (0..40).map { Vec2(it * 0.37 - 3.0, (it % 9) * 0.25) }.forEach { uv ->
            val p = surface.point(uv)
            assertNear(profile.point(uv.y).x, hypot(p.x, p.y), 1e-13, "radius at $uv")
            assertNear(p, surface.point(Vec2(uv.x + 4.0, uv.y)), 1e-13, "it repeats at $uv")
            assertNear(surface.normal(Vec2(0.0, uv.y)).x, Vec3(p.x, p.y, 0.0).normalized() dot surface.normal(uv), 1e-12, "normal at $uv")
        }

        val properties = checkedProperties(body)
        val exact =
            PI *
                listOf(0.0, 1.0, 2.0).zipWithNext { a, b ->
                    gauss3(a, b) { v -> profile.point(v).x.let { it * it } * profile.derivative(v).z }
                }.sum()
        assertNear(exact, properties.volume, 1e-10, "volume")

        assertEquals(Containment.INSIDE, side.locate(surface.point(Vec2(2.7, 1.1)), Tolerance.DEFAULT))
        assertEquals(Containment.INSIDE, side.locate(surface.point(Vec2(0.01, 1.9)), Tolerance.DEFAULT))
        assertEquals(Containment.BOUNDARY, side.locate(profile.point(0.8), Tolerance.DEFAULT))

        assertFaithful(body, properties)
    }

    /** A notch part of the way up a barrel, across its seam: the side keeps its two rings, the notch a hole between them over the seam. */
    @Test
    fun aNotchAcrossTheSeamOfABarrelSplitsItsVolume() {
        val profile =
            BSplineCurve(2, QUADRATIC, listOf(Vec3(10.0, 0.0, 0.0), Vec3(15.0, 0.0, 5.0), Vec3(15.0, 0.0, 15.0), Vec3(10.0, 0.0, 20.0)))
        val body = barrel(profile)
        // The seam runs up the profile, at y = 0 on the side of x above 0.
        val cutter = box(10.0, 8.0, 6.0, Vec3(9.0, -4.0, 7.0))
        val shared = valid(Booleans.intersect(body, cutter).orThrow())
        val notched = Booleans.subtract(body, cutter).orThrow()
        val rest = valid(notched)
        assertNear(MassProperties.of(body).volume, shared.volume + rest.volume, 1e-7, "the notch and the rest")
        assertTrue(shared.volume > 100.0, "the notch holds ${shared.volume}")
        assertTrue(
            notched.faces.any {
                it.surface is BSplineSurface && it.loops.size == 3
            },
            "the side keeps its rings and the notch's hole",
        )
        assertFaithful(notched, rest)
    }

    @Test
    fun booleansThatLeaveTheBSplineFaceWholeKeepIt() {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val whole = MassProperties.of(block).volume
        val pocketed = Booleans.subtract(block, box(1.0, 1.0, 1.5, Vec3(1.0, 1.0, -0.5))).orThrow()
        assertNear(whole - 1.0, checkedProperties(pocketed).volume, 1e-9, "pocketed volume")
        assertTrue(pocketed.faces.any { it.surface is BSplineSurface }, "the top is kept")
        val joined = Booleans.union(block, box(2.0, 1.0, 1.0, Vec3(3.0, 1.0, 0.5))).orThrow()
        assertNear(whole + 1.0, checkedProperties(joined).volume, 1e-9, "joined volume")
    }

    /**
     * The bulged top with u and v swapped, so it has fewer pieces along u than along v and is integrated across u: the
     * same solid, of the same volume (report 335).
     */
    @Test
    fun aTopOfFewerPiecesAlongUHasTheSameVolume() {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val top = block.faces.single { it.name == FaceName("top") }
        val surface = top.surface as BSplineSurface
        val swapped = BSplineSurface(
            surface.degreeV,
            surface.degreeU,
            surface.knotsV,
            surface.knotsU,
            surface.net.first().indices.map { j -> surface.net.map { it[j] } },
        )
        val turned = Body(block.faces.map { if (it === top) Face(swapped, !top.forward, top.loops, top.name) else it })
        assertNear(MassProperties.of(block).volume, checkedProperties(turned).volume, 1e-10, "volume")
        assertNear(MassProperties.of(block).area, MassProperties.of(turned).area, 1e-10, "area")
        assertNear(MassProperties.of(block).centroid, MassProperties.of(turned).centroid, 1e-10, "centroid")
    }

    @Test
    fun aSquareHoleThroughTheBulgedTopTakesItsKnotsVolume() {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val top = checkNotNull(block.faceNamed(FaceName("top"))).surface
        val holed = Booleans.subtract(block, box(1.0, 1.0, 9.0, Vec3(1.0, 1.0, -0.5))).orThrow()
        // Over x and y from 1 to 2 the top's height is a polynomial between its knots, which lie at x = 4/3 and y = 3/2.
        val under = listOf(0.75, 1.0, 1.5).zipWithNext { u0, u1 ->
            listOf(2.0 / 3.0, 1.0, 4.0 / 3.0).zipWithNext { v0, v1 ->
                gauss3(u0, u1) { u -> gauss3(v0, v1) { v -> top.point(Vec2(u, v)).z } } * (4.0 / 3.0) * (3.0 / 2.0)
            }.sum()
        }.sum()
        val properties = checkedProperties(holed)
        assertNear(MassProperties.of(block).volume - under, properties.volume, 1e-7, "holed volume")
        assertEquals(
            2,
            holed.faces.count {
                it.surface is BSplineSurface && it.loops.size == 2
            } + 1,
            "the top keeps one face with the hole in it",
        )
        assertFaithful(holed, properties)
    }

    @Test
    fun aRoundHoleThroughTheBulgedTopSplitsItsVolume() {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val drill = cylinder(0.5, 9.0, Frame(Vec3(1.5, 1.5, -0.5), Vec3.X, Vec3.Y))
        val holed = checkedProperties(Booleans.subtract(block, drill).orThrow())
        val plug = checkedProperties(Booleans.intersect(block, drill).orThrow())
        assertNear(MassProperties.of(block).volume, holed.volume + plug.volume, 1e-7, "the hole and its plug")
        // The plug stands under the top over the disc. Along x = 1.5 + sin(a) / 2 the height is a polynomial of a's sine and
        // cosine between the top's knots, at x = 4/3 and y = 3/2: many small steps of the rule in a take it to its last digits.
        val top = checkNotNull(block.faceNamed(FaceName("top"))).surface
        val under = listOf(-PI / 2, asin(-1.0 / 3.0), PI / 2).zipWithNext { from, to ->
            (0 until ROUND_STEPS).sumOf { step ->
                gauss3(from + (to - from) * step / ROUND_STEPS, from + (to - from) * (step + 1) / ROUND_STEPS) { a ->
                    val (x, reach) = 1.5 + sin(a) / 2 to cos(a) / 2
                    val column = listOf(1.5 - reach, 1.5, 1.5 + reach).zipWithNext { y0, y1 ->
                        gauss3(y0, y1) { y -> top.point(Vec2(x * 3.0 / 4.0, y * 2.0 / 3.0)).z }
                    }.sum()
                    column * reach
                }
            }
        }.sum()
        assertNear(under, plug.volume, 1e-9, "the plug's volume")
    }

    @Test
    fun twoBulgedTopsCrossEachOther() {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val other = block.transformed(Transform.translation(Vec3(1.0, 0.7, 0.3)))
        val whole = MassProperties.of(block).volume
        val shared = checkedProperties(Booleans.intersect(block, other).orThrow())
        val rest = valid(Booleans.subtract(block, other).orThrow())
        val both = valid(Booleans.union(block, other).orThrow())
        assertNear(whole, shared.volume + rest.volume, 1e-7, "the shared part and the rest")
        assertNear(2 * whole, both.volume + shared.volume, 1e-7, "both and the shared part")
    }

    @Test
    fun aConeCrossesTheBulgedTop() =
        assertSplitsTheBlock(Profile.polygon(listOf(Vec2(0.0, -0.5), Vec2(0.9, -0.5), Vec2(0.4, 5.0), Vec2(0.0, 5.0))))

    @Test
    fun aSphereCrossesTheBulgedTop() = assertSplitsTheBlock(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, 2.2),
                listOf(Segment.ArcTo(Vec2(0.0, 3.8), Vec2(0.0, 3.0), true), Segment.LineTo(Vec2(0.0, 2.2))),
            ),
        ),
    )

    @Test
    fun aTorusCrossesTheBulgedTop() = assertSplitsTheBlock(Profile.circle(0.3, Vec2(0.8, 2.9)))

    /**
     * [profile] turned about the upright line through the middle of the bulged block shares part of it, and the two parts
     * make the whole.
     */
    private fun assertSplitsTheBlock(profile: Profile) {
        val block = bulgedBlock(4.0, 3.0, HEIGHTS)
        val upright = Frame(Vec3(2.0, 1.5, 0.0), Vec3.X, Vec3.Z)
        val tool = Solids.revolve(profile, upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "tool").orThrow()
        val shared = checkedProperties(Booleans.intersect(block, tool).orThrow())
        val rest = valid(Booleans.subtract(block, tool).orThrow())
        assertNear(MassProperties.of(block).volume, shared.volume + rest.volume, 1e-7, "the shared part and the rest")
        assertTrue(shared.volume > 1.0, "the shared part holds ${shared.volume}")
    }

    /** The properties of a solid that passes the check; its reflection, which costs as much again, is left to its fellows. */
    private fun valid(body: Body): MassProperties {
        assertEquals(emptyList(), BodyCheck.findings(body), "the check of the solid")
        return MassProperties.of(body)
    }

    /**
     * The mesh closes, holds the solid's volume and area nearly, and no triangle of a B-spline face strays from it by more
     * than twice the chord: the mesher measures at each centre along the normal there, this by the nearest point.
     */
    private fun assertFaithful(body: Body, exact: MassProperties) {
        val mesh = Tessellator(chord).mesh(body).orThrow()
        mesh.edges.forEach { polyline ->
            mesh.faces.filter { polyline.edge in it.face.edges }.forEach { owner ->
                polyline.points.forEach { point ->
                    assertTrue(owner.positions.any { it.distanceTo(point) < 1e-9 }, "${owner.face.name} lacks an edge point $point")
                }
            }
        }
        val triangles = mesh.triangles()
        val area = triangles.sumOf { (a, b, c) -> ((b - a) cross (c - a)).length / 2 }
        val volume = triangles.sumOf { (a, b, c) -> (a dot (b cross c)) / 6 }
        assertTrue(abs(area - exact.area) / exact.area < 2e-3, "area $area against ${exact.area}")
        assertTrue(abs(volume - exact.volume) / exact.volume < 2e-3, "volume $volume against ${exact.volume}")
        mesh.faces.filter { it.face.surface is BSplineSurface }.forEach { face ->
            face.positions.forEach { assertTrue(abs(face.face.surface.signedDistance(it)) < 1e-9, "a mesh point is off ${face.face.name}") }
            (face.triangles.indices step 3).forEach { t ->
                val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
                val stray = abs(face.face.surface.signedDistance((a + b + c) / 3.0))
                assertTrue(stray <= 2 * chord, "a triangle strays $stray from ${face.face.name}")
            }
        }
    }

    private fun BodyMesh.triangles(): List<Triple<Vec3, Vec3, Vec3>> = faces.flatMap { face ->
        (face.triangles.indices step 3).map { t ->
            Triple(
                face.positions[face.triangles[t]],
                face.positions[face.triangles[t + 1]],
                face.positions[
                    face.triangles[
                        t +
                            2,
                    ],
                ],
            )
        }
    }
}

private fun face(name: String, surface: Surface, vararg coedges: Coedge) =
    Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

/**
 * A block [x] by [y] standing on the xy plane under a B-spline top, cubic along x and quadratic along y, of the
 * [heights] of its control points; its top's four edges are B-spline curves.
 */
internal fun bulgedBlock(x: Double, y: Double, heights: List<List<Double>>): Body {
    val (xs, ys) = control(3, CUBIC, mean).map { it * x / 3.0 } to control(2, QUADRATIC, mean).map { it * y / 2.0 }
    val net = xs.indices.map { i -> ys.indices.map { j -> Vec3(xs[i], ys[j], heights[i][j]) } }
    val top = BSplineSurface(3, 2, CUBIC, QUADRATIC, net)
    val low = listOf(Vec3.ZERO, Vec3(x, 0.0, 0.0), Vec3(x, y, 0.0), Vec3(0.0, y, 0.0)).map(::Vertex)
    val high = listOf(net.first().first(), net.last().first(), net.last().last(), net.first().last()).map(::Vertex)
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    val (lowSouth, lowEast, lowNorth, lowWest) = listOf(
        line(low[0], low[1]),
        line(low[1], low[2]),
        line(low[3], low[2]),
        line(low[0], low[3]),
    )
    val posts = low.zip(high, line)
    val south = Edge(BSplineCurve(3, CUBIC, net.map { it.first() }), 0.0, 3.0, high[0], high[1])
    val north = Edge(BSplineCurve(3, CUBIC, net.map { it.last() }), 0.0, 3.0, high[3], high[2])
    val west = Edge(BSplineCurve(2, QUADRATIC, net.first()), 0.0, 2.0, high[0], high[3])
    val east = Edge(BSplineCurve(2, QUADRATIC, net.last()), 0.0, 2.0, high[1], high[2])
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    return Body(
        listOf(
            face("top", top, on(south), on(east), back(north), back(west)),
            face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), on(lowWest), on(lowNorth), back(lowEast), back(lowSouth)),
            face("south", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), on(lowSouth), on(posts[1]), back(south), back(posts[0])),
            face("east", Plane(Frame(low[1].position, Vec3.Y, Vec3.Z)), on(lowEast), on(posts[2]), back(east), back(posts[1])),
            face("north", Plane(Frame(low[3].position, Vec3.Z, Vec3.X)), back(lowNorth), on(posts[3]), on(north), back(posts[2])),
            face("west", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), back(lowWest), on(posts[0]), on(west), back(posts[3])),
        ),
    )
}

/**
 * [profile], drawn in the xz plane, turned once about z: its side one face on a rational B-spline surface closed in u,
 * bounded as a file writes it, by the two circles and a seam along the profile used both ways.
 */
internal fun barrel(profile: BSplineCurve): Body {
    val net = SQUARE.map { (x, y) -> profile.points.map { Vec3(it.x * x, it.x * y, it.z) } }
    val side = BSplineSurface(2, profile.degree, TURN, profile.knots, net, TURN_WEIGHTS.map { w -> List(profile.points.size) { w } })
    val (foot, head) = Vertex(profile.point(profile.from)) to Vertex(profile.point(profile.to))
    val ring = { at: Vertex -> Edge(Circle(Frame(Vec3(0.0, 0.0, at.position.z), Vec3.X, Vec3.Y), at.position.x), 0.0, 2 * PI, at, at) }
    val (low, high) = ring(foot) to ring(head)
    val seam = Edge(profile, profile.from, profile.to, foot, head)
    return Body(
        listOf(
            face("side", side, Coedge(low, true), Coedge(seam, true), Coedge(high, false), Coedge(seam, false)),
            face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), Coedge(low, false)),
            face("top", Plane(Frame(Vec3(0.0, 0.0, head.position.z), Vec3.X, Vec3.Y)), Coedge(high, true)),
        ),
    )
}
