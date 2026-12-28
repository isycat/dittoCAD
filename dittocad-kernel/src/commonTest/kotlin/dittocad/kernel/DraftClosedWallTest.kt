package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.discRims
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DraftClosedWallTest {
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val height = 4.0
    private val caps = box(50.0, 50.0, height, Vec3(-25.0, -25.0, 0.0), "caps")
    private val lean = 0.28
    private val c = cos(lean)
    private val s = sin(lean)

    private fun bar(rate: Double): Body {
        val ends = listOf(Vec2(0.0, -10.0), Vec2(8.0 - 10 * rate, -10.0), Vec2(8.0 + 10 * rate, 10.0), Vec2(0.0, 10.0))
        val frame = Frame(Vec3.ZERO, Vec3(c, 0.0, -s), Vec3(s, 0.0, c))
        val stock = Solids.revolve(Profile.polygon(ends), frame, axis, TWO_PI, "bar").orThrow()
        return Booleans.intersect(stock, caps).orThrow()
    }

    private fun draft(body: Body, z: Double, slope: Double): Body {
        val wall = body.faces.single { it.surface !is Plane }
        val neutral = Frame.WORLD.copy(origin = Vec3.Z * z)
        return Shells.draft(body, setOf(wall.name), atan(slope), neutral).orThrow()
    }

    private fun integral(at: (Double) -> Double): Double {
        fun sum(n: Int) = (0 until n).sumOf { at((it + 0.5) * TWO_PI / n) } * (TWO_PI / n)
        return generateSequence(4) { it * 2 }.map(::sum).zipWithNext()
            .first { (a, b) -> abs(a - b) <= Tolerance.DEFAULT.linear }.second
    }

    // A convex section inset by d loses perimeter times d less the area of a disc of radius d.
    private fun volume(area: Double, perimeter: Double, z: Double, slope: Double): Double {
        val a = -z * slope
        val b = (height - z) * slope
        return height * (area - perimeter * (a + b) / 2 + PI * (a * a + a * b + b * b) / 3)
    }

    @Test
    fun aDistantEllipseStaysWholeOnBothLeaningWalls() {
        for ((rate, z) in listOf(0.0 to -40.0, 0.2 to -20.0)) {
            val slope = 0.02
            val d = c * c - rate * rate * s * s
            val r = 8.0 + rate * z / c
            val a = r * c / d
            val b = r * c / sqrt(d)
            val perimeter = integral { hypot(a * sin(it), b * cos(it)) }
            val expected = volume(PI * a * b, perimeter, z, slope)
            val made = draft(bar(rate), z, slope)
            assertEquals(emptyList(), BodyCheck.findings(made))
            assertEquals(expected, made.properties.volume, made.properties.area * Tolerance.DEFAULT.linear)
        }
    }

    @Test
    fun theTorusSectionThroughOneSideOfTheBendKeepsItsSlope() {
        val profile = Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 2.0))
        val turn = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, -Vec3.Y), axis, PI / 6, "bend").orThrow()
        val stock = Booleans.intersect(turn, caps).orThrow()
        for (z in listOf(0.0, 2.0)) {
            fun x(t: Double) = (10 + 2 * cos(t)).let { sqrt(it * it - z * z) }
            val area = integral { x(it) * 2 * cos(it) }
            val perimeter = integral { hypot((10 + 2 * cos(it)) * 2 * sin(it) / x(it), 2 * cos(it)) }
            val made = draft(stock, z, 0.1)
            assertEquals(emptyList(), BodyCheck.findings(made))
            assertEquals(volume(area, perimeter, z, 0.1), made.properties.volume, made.properties.area * Tolerance.DEFAULT.linear)
        }
    }

    @Test
    fun onlyTheTwoDiscsAreReadAtTheRims() {
        val stock = bar(0.0)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (50.0 + it * 2.0), "box$it").faces }
            val before = discRims.count
            val made = draft(Body(stock.faces + others), -40.0, 0.02)
            assertEquals(stock.faces.size + others.size, made.faces.size)
            discRims.count - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
