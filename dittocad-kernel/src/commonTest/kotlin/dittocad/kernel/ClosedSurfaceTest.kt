package dittocad.kernel

import dittocad.kernel.construct.ClosedSurface
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ClosedSurfaceTest {
    private val major = 5.0
    private val minor = 1.0
    private val by = 0.5
    private val name = FaceName("ring")
    private val face = Face(Torus(Frame.WORLD, major, minor), true, emptyList(), name)
    private val body = Body(listOf(face))
    private val fit = Tolerance.DEFAULT

    @Test
    fun aWholeRingExpandsAndShrinksBack() {
        val after = Shells.moveFace(body, name, by).orThrow()
        val before = checkedProperties(body).volume
        val swept = 2 * PI * PI * major * by * (2 * minor + by)
        assertNear(swept, checkedProperties(after).volume - before)
        val back = Shells.moveFace(after, name, -by).orThrow()
        assertNear(before, checkedProperties(back).volume)
        assertNull(ClosedSurface(body, fit).moved(face, major - minor))
        assertNull(ClosedSurface(body, fit).moved(face, -minor))
    }

    @Test
    fun aWholeBallKeepsItsCentre() {
        val sphere = Face(Sphere(Frame.WORLD, minor), true, emptyList(), name)
        val expanded = Shells.moveFace(Body(listOf(sphere)), name, by).orThrow()
        val radius = minor + by
        assertNear(4 * PI * radius * radius * radius / 3, checkedProperties(expanded).volume)
        assertEquals(Sphere(Frame.WORLD, radius), expanded.faceCalled(name)?.surface)
    }

    @Test
    fun theSweptBoxIncludesAnObstacleAndSkipsRemoteFaces() {
        val origin = Vec3.X * (major + minor + by / 2)
        val nearby = box(by, by, by, origin, "obstacle")
        assertNull(ClosedSurface(Body(body.faces + nearby.faces), fit).moved(face, by))
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (major * it * 2), "far$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val change = ClosedSurface(group, fit) { bounds, margin -> group.facesMeeting(bounds, margin).also { seen += it.size } }
            val made = assertNotNull(change.moved(face, by))
            assertSame(far.last(), made.faceCalled(far.last().name))
            return seen
        }
        assertEquals(1, visits(10))
        assertEquals(1, visits(1000))
    }
}
