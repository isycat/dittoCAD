package dittocad.kernel

import dittocad.kernel.blend.CylindricalStrip
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CylindricalStripTest {
    private val tolerance = Tolerance.DEFAULT
    private val teeth = 18
    private val pitch = 2 * PI / teeth
    private val bore = 3.0
    private val tooth = 0.375
    private val length = 2.0
    private val radius = 0.5
    private val delta = 2 * asin(tooth / (2 * bore))
    private val stop = pitch - delta
    private val zero = Vec2(0.0, 0.0)

    private fun radial(angle: Double) = Vec2(cos(angle), sin(angle))

    private fun on(angle: Double) = radial(angle) * bore

    private fun wheel(): Body {
        val rim = Profile.circle(bore + 1.0).outer
        val path = (0 until teeth).flatMap { i ->
            val start = i * pitch
            val end = if (i == teeth - 1) on(-delta) else on(start + stop)
            listOf(Segment.ArcTo(on(start + delta), on(start), false), Segment.ArcTo(end, zero, true))
        }
        val slot = ProfileLoop.Path(on(-delta), path)
        return Solids.extrude(Profile(rim, listOf(slot)), Frame.WORLD, length, "wheel").orThrow()
    }

    private fun rail(model: Body, angle: Double): Edge {
        val at = on(angle)
        return model.edges.single { it.midpoint.distanceTo(Vec3(at.x, at.y, length / 2)) <= tolerance.linear }
    }

    private fun twiceArea(origin: Vec2, from: Vec2, to: Vec2): Double {
        val u = from - origin
        val v = to - origin
        return (origin cross (to - from)) + (u dot u) * atan2(u cross v, u dot v)
    }

    private fun added(): Double {
        val away = tooth + radius
        val chord = 2 * bore * sin(stop / 2)
        val turn = acos((away * away + chord * chord - radius * radius) / (2 * away * chord))
        val direction = radial((PI + stop) / 2 + turn)
        val foot = on(0.0) + direction * tooth
        val centre = on(0.0) + direction * away
        val before = twiceArea(on(0.0), foot, on(delta)) + twiceArea(zero, on(delta), on(stop))
        return length * (before - twiceArea(centre, foot, on(stop))) / 2
    }

    @Test
    fun whenTheBoreArcIsGoneTheRoundKeepsItsFarEdgeAndTouchesTheTooth() {
        val wheel = wheel()
        val before = checkedProperties(wheel).volume
        for (side in listOf(1.0, -1.0)) {
            val edge = rail(wheel, side * delta)
            val fixed = rail(wheel, side * stop)
            val made = assertNotNull(CylindricalStrip(wheel, edge, radius, tolerance).made("round"))
            assertNear(added(), checkedProperties(made).volume - before)
            val band = made.facesOn(fixed).single { abs((it.surface as Cylinder).radius - radius) < tolerance.linear }
            val contact = band.edges.single { it.curve is Line && it !== fixed }
            val wall = made.facesOn(contact).single { it !== band }
            assertNear(1.0, band.normalAt(contact.midpoint) dot wall.normalAt(contact.midpoint))
        }
    }

    @Test
    fun aSmallerFilletKeepsTheBoreArc() {
        val wheel = wheel()
        assertNull(CylindricalStrip(wheel, rail(wheel, delta), radius / 4, tolerance).made("round"))
    }

    @Test
    fun unrelatedVolumesDoNotIncreaseTheClearanceChecks() {
        val wheel = wheel()
        val edge = rail(wheel, delta)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(wheel.faces + others)
            var seen = 0
            val strip = CylindricalStrip(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(strip.made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
