package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Collapse
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WholeFaceCollapseTest {
    private fun rounded(): Body {
        val ring = cylinder(RADIUS, HEIGHT)
        val top = ring.edges.maxBy { it.midpoint.z }
        return Blends.fillet(ring, listOf(top), ROUND, "rim").orThrow()
    }

    private fun ball(at: Vec3, index: Int) = Face(Sphere(Frame(at, Vec3.X, Vec3.Y), BALL), true, emptyList(), FaceName("ball $index"))

    @Test
    fun closingTheRimKeepsTheWholeChannelAndItsBalls() {
        val ring = rounded()
        val rim = ring.faces.single { it.surface is Torus }
        val centre = Vec3.Z * (HEIGHT / 2.0)
        val channel = Face(Torus(Frame(centre, Vec3.X, Vec3.Y), TRACK, BALL), false, emptyList(), FaceName("race"))
        val balls = List(BALLS) { index ->
            val angle = 2.0 * PI * index / BALLS
            ball(centre + Vec3(TRACK * cos(angle), TRACK * sin(angle), 0.0), index)
        }
        val bearing = Body(ring.faces + channel + balls)
        val moved = Shells.moveFace(bearing, rim.name, ROUND).orThrow()
        assertNull(moved.faceNamed(rim.name))
        assertSame(channel, moved.faceNamed(channel.name))
        balls.forEach { assertSame(it, moved.faceNamed(it.name)) }
        assertEquals(emptyList(), BodyCheck.findings(moved))
        val raceVolume = 2.0 * PI * TRACK * PI * BALL * BALL
        val ballVolume = 4.0 * PI * BALL * BALL * BALL / 3.0
        assertNear(PI * RADIUS * RADIUS * HEIGHT - raceVolume + BALLS * ballVolume, moved.properties.volume)
    }

    @Test
    fun unrelatedWholeFacesAreNeverRemadeOrAskedForRails() {
        val ring = rounded()
        val rim = ring.faces.single { it.surface is Torus }
        fun rails(count: Int): Int {
            val balls = List(count) { index -> ball(Vec3.X * (RADIUS + (index + 1) * HEIGHT), index) }
            val body = Body(ring.faces + balls)
            var asked = 0
            val closed = Collapse(body, setOf(rim), Tolerance.DEFAULT.linear) { _, _ ->
                asked++
                null
            }.result()
            assertEquals(0, balls.count { closed.faceNamed(it.name) !== it })
            assertTrue(asked > 0)
            return asked
        }
        assertEquals(rails(10), rails(1_000))
    }

    private companion object {
        const val RADIUS = 12.0
        const val HEIGHT = 6.0
        const val ROUND = 0.5
        const val TRACK = 9.0
        const val BALL = 1.5
        const val BALLS = 10
    }
}
