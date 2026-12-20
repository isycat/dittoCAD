package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROUND = 1.65
private const val BALL = 0.5

/** How far the spine's plane leans off square to the round's axis: a traced centre path's rounding. */
private const val TILT = 6e-8

private const val FROM = 0.1
private const val TO = 6.0
private const val SAMPLES = 2000

class ContactEdgeBoxWorkTest {
    private val leaning = Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3(0.0, cos(TILT), sin(TILT)))
    private val contact = ContactCurve(Circle(leaning, ROUND + BALL), Cylinder(Frame.WORLD, ROUND))

    @Test
    fun tiltedHeightsStayInTheBoxAcrossTheParameterSeam() {
        val tilt = 0.5
        val frame = Frame(Vec3(9.0, 4.5, 1.0), Vec3.X, Vec3(0.0, cos(tilt), sin(tilt)))
        val curve = ContactCurve(Circle(frame, 2.0), Cylinder(Frame.WORLD, 1.0))
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        for (from in listOf(-7.2, 0.1, 3.8)) {
            val to = from + 5.9
            val stops = curve.outermost(axes, from, to)
            val box = Aabb.of((listOf(from, to) + stops).map(curve::point))
            assertNear(1.0 + 2.0 * sin(tilt), box.max.z)
            assertNear(1.0 - 2.0 * sin(tilt), box.min.z)
        }
    }

    @Test
    fun anOffsetEllipseTurnsBackOnTheCylinderAtItsTwoRadialTangents() {
        val tilt = PI / 3
        val major = 2.0
        val minor = 1.0
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        for (distance in listOf(10.0, 1000.0)) {
            val frame = Frame(Vec3.X * distance, Vec3.X, Vec3(0.0, cos(tilt), sin(tilt)))
            val path = Ellipse(frame, major, minor)
            val curve = ContactCurve(path, Cylinder(Frame.WORLD, ROUND))
            val before = ContactWork.rates
            val stops = curve.outermost(axes, -PI, PI)
            val box = Aabb.of((listOf(-PI, PI) + stops).map(curve::point))
            val half = minor * cos(tilt)
            val side = sqrt((distance - major) * (distance + major))
            val length = sqrt(side * side + half * half)
            assertNear(ROUND * side / length, box.min.x)
            assertNear(ROUND, box.max.x)
            assertNear(-ROUND * half / length, box.min.y)
            assertNear(ROUND * half / length, box.max.y)
            assertNear(-minor * sin(tilt), box.min.z)
            assertNear(minor * sin(tilt), box.max.z)
            assertEquals(0L, ContactWork.rates - before)
        }
    }

    @Test
    fun aPlaneProjectsTheMeasuringAxisBackOntoTheSpine() {
        val wall = Plane(Frame.fromZ(Vec3.ZERO, (Vec3.X + Vec3.Z).normalized()))
        val path = Circle(Frame.WORLD, ROUND)
        val curve = ContactCurve(path, wall)
        val before = ContactWork.rates
        val stops = curve.outermost(listOf(Vec3.X, Vec3.Y, Vec3.Z), PI / 2, PI * 2)
        val box = Aabb.of((listOf(PI / 2, PI * 2) + stops).map(curve::point))
        assertNear(-ROUND / 2, box.min.x)
        assertNear(ROUND / 2, box.max.z)
        assertNear(-ROUND, box.min.y)
        assertEquals(0L, ContactWork.rates - before)
    }

    @Test
    fun anEdgeAllButSquareToAnAxisIsBoxedFromFewTangents() {
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val before = ContactWork.rates
        val box = Aabb.of(listOf(contact.point(FROM), contact.point(TO)) + contact.outermost(axes, FROM, TO).map(contact::point))
        val asked = ContactWork.rates - before
        assertEquals(0L, asked)
        val reach = Tolerance.DEFAULT.linear
        (0..SAMPLES).map { contact.point(FROM + (TO - FROM) * it / SAMPLES) }.forEach { p ->
            assertTrue(box.contains(p, reach), "$p lies outside the box $box")
        }
    }
}
