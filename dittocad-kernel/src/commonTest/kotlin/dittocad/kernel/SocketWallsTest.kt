package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SocketWalls
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SocketWallsTest {
    private val faceDistance = 0.45
    private val length = 3.0
    private val endRadius = 0.56
    private val bottom = 1.9
    private val slope = sqrt(3.0)
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT
    private val part = shaft()
    private val narrow = (4 * wall + (1 - wall) / 2) / slope
    private val pair = openings(part)

    private fun openings(body: Body) = body.faces.filter { it.surface is Plane && abs(it.normalAt(Vec3.ZERO).x) > cos(PI / 6) }

    private fun turned(name: String, vararg points: Vec2) = Solids.revolve(
        Profile.polygon(points.toList()),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        name,
    ).orThrow()

    private fun shaft(seat: Double = bottom): Body {
        val blank = turned(
            "stock",
            Vec2(0.0, 0.0),
            Vec2(1.0, 1.0 / slope),
            Vec2(1.0, length - (1 - endRadius) / slope),
            Vec2(endRadius, length),
            Vec2(0.0, length),
        )
        val hexagon = List(6) { i ->
            val angle = (2 * i + 1) * PI / 6
            Vec2(cos(angle), sin(angle)) * (faceDistance / cos(PI / 6))
        }
        val tool = Prisms.of(Frame.WORLD, Profile.polygon(hexagon), length * 2, "socket").orThrow()
        val end = length * 2
        val cone = turned("seat", Vec2(0.0, seat), Vec2((end - seat) * slope, end), Vec2(0.0, end))
        return Booleans.subtract(blank, Booleans.intersect(cone, tool).orThrow()).orThrow()
    }

    private fun removed(count: Int, seat: Double = bottom): Double {
        val r = 1 - wall
        val a = faceDistance
        val side = sqrt(r * r - a * a)
        val angle = acos(a / r)
        val area = r * r * angle - a * side
        val moment = (2 * r * r * r * angle - a * (r * side + a * a * acosh(r / a))) / 3
        val core = PI * r * r * (seat - 4 * wall / slope)
        val cap = (length + endRadius / slope - seat) * area - 2 * moment / slope
        return core + count * cap
    }

    @Test
    fun eachOpeningExtendsTheSameCavityToTheShoulder() {
        assertEquals(2, pair.size)
        val volume = checkedProperties(part).volume
        for (ends in listOf(pair.take(1), pair)) {
            val names = ends.map { it.name }.toSet()
            val made = Shells.shell(part, wall, names, "shell").orThrow()
            assertNear(volume - removed(ends.size), checkedProperties(made).volume)
            assertEquals(1, made.shells.size)
            for (face in pair) {
                val point = Vec3.Z * 2.3 - face.normalAt(Vec3.ZERO) * faceDistance
                val expected = if (face in ends) Containment.OUTSIDE else Containment.BOUNDARY
                assertEquals(expected, made.locate(point, fit))
            }
        }
    }

    @Test
    fun aThinGapBetweenParallelTapersStaysOpen() {
        val short = shaft(narrow)
        val face = openings(short).first()
        val made = Shells.shell(short, wall, setOf(face.name), "shell").orThrow()
        assertNear(checkedProperties(short).volume - removed(1, narrow), checkedProperties(made).volume)
        assertEquals(1, made.shells.size)
        val point = Vec3.Z * 2.3 - face.normalAt(Vec3.ZERO) * faceDistance
        assertEquals(Containment.OUTSIDE, made.locate(point, fit))
    }

    @Test
    fun tapersInReverseOrderCannotEncloseTheCore() {
        val crossed = shaft(3 * wall / slope)
        assertNull(SocketWalls(crossed, wall, fit).hollow(setOf(openings(crossed).first().name), "shell"))
    }

    @Test
    fun aClosedCoreIsNotAnOpening() {
        val slots = pair.map { it.name }.toSet()
        assertNull(SocketWalls(part, 1 - faceDistance, fit).hollow(slots, "shell"))
    }

    @Test
    fun onlyTheSocketAndItsShaftAreRead() {
        checkVisits(part)
        checkVisits(shaft(narrow))
    }

    private fun checkVisits(stock: Body) {
        val slots = openings(stock).map { it.name }.toSet()
        val visits = listOf(10, 1000).map { count ->
            val other = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "box$it").faces }
            val body = Body(stock.faces + other)
            var seen = 0
            val result = SocketWalls(body, wall, fit) {
                seen++
                body.facesBeside(it)
            }.hollow(slots, "shell")
            assertNotNull(result)
            seen
        }
        assertEquals(visits.first(), visits.last())
    }
}
