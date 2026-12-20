package dittocad.kernel

import dittocad.kernel.blend.ConeRoot
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConeRootTest {
    private val radius = 0.5
    private val shaft = 3.0
    private val tolerance = Tolerance.DEFAULT
    private val zero = Vec2(0.0, 0.0)
    private val left = point(shaft, -0.02)
    private val right = point(shaft, 0.02)
    private val tip = point(3.5, -PI / 20)

    private fun point(r: Double, angle: Double) = Vec2(cos(angle + PI / 4), sin(angle + PI / 4)) * r

    private fun groove(length: Double): Body {
        val rim = ProfileLoop.Path(
            zero,
            listOf(
                Segment.LineTo(tip),
                Segment.LineTo(left),
                Segment.ArcTo(right, zero, true),
                Segment.LineTo(point(3.5, PI / 20)),
                Segment.LineTo(zero),
            ),
        )
        val profile = Profile.polygon(
            listOf(zero, Vec2(shaft, 0.0), Vec2(4.0, 1.0), Vec2(4.0, length - 1.0), Vec2(shaft, length), Vec2(0.0, length)),
        )
        val blank = Solids.extrude(Profile(rim), Frame.WORLD, length, "gear").orThrow()
        val axis = Axis2(zero, Vec2(0.0, 1.0))
        val keep = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "ends").orThrow()
        return Booleans.intersect(blank, keep).orThrow()
    }

    private fun selected(body: Body, location: Vec2, length: Double) = body.edges.single {
        it.midpoint.distanceTo(Vec3(location.x, location.y, length / 2)) <= tolerance.linear
    }

    private fun segment(a: Vec2, b: Vec2): Double {
        val turn = atan2(a cross b, a dot b)
        return (a dot a) * (turn - sin(turn))
    }

    private fun area(): Double {
        val out = (tip - left) * (1.0 / tip.distanceTo(left))
        val normal = Vec2(-out.y, out.x)
        val height = (right - left) dot normal
        val reach = ((right - left) dot out) + sqrt(height * (2 * radius - height))
        val contact = left + out * reach
        val centre = contact + normal * radius
        val arc = segment(contact - centre, right - centre)
        return abs(((contact - left) cross (right - left)) + arc + segment(right, left)) / 2
    }

    private fun volume(length: Double): Double {
        val original = groove(length)
        val before = checkedProperties(original).volume
        val edge = selected(original, left, length)
        val stop = selected(original, right, length)
        val made = assertNotNull(ConeRoot(original, edge, radius, tolerance).made("round"))
        val band = made.facesOn(stop).single { it.surface is Cylinder }
        val contact = band.edges.single { it !== stop && it.curve is Line }
        val flat = made.facesOn(contact).single { it !== band }
        assertNear(1.0, flat.normalAt(contact.midpoint) dot band.normalAt(contact.midpoint))
        assertNear(radius, (band.surface as Cylinder).radius)
        val cuts = band.edges.filter { it.curve !is Line }
        assertEquals(2, cuts.size)
        for (arc in cuts) {
            val cap = made.facesOn(arc).single { it !== band }
            assertTrue(cap.surface is Cone)
            assertNear(0.0, cap.surface.signedDistance(arc.midpoint))
        }
        val change = checkedProperties(made).volume - before
        assertTrue(change > 0.0 && change < area() * length)
        return change
    }

    @Test
    fun onlyTheStraightPartGrowsWhenTheEndsMoveApart() {
        val short = volume(3.0)
        val long = volume(5.0)
        assertNear(2.0 * area(), long - short)
    }

    @Test
    fun moreVolumesDoNotIncreaseTheClearanceChecks() {
        val original = groove(3.0)
        val edge = selected(original, left, 3.0)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(original.faces + others)
            var seen = 0
            val change = ConeRoot(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
