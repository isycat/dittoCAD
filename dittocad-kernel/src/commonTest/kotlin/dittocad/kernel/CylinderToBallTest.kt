package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.isWhole
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A cylinder as tall as it is wide, both its ends filleted by its own radius: a ball. Each end's fillet is half the
 * ball round its whole rim, and the side between them is gone: the two halves are one whole face of the ball, which
 * answers to both fillets' names. It was refused as a fillet round an arc of its own radius
 * turning half way round or more; a taller cylinder, whose side stays, came out a capsule already.
 */
class CylinderToBallTest {
    @Test
    fun aCylinderAsTallAsItIsWideFilletedAtBothEndsByItsRadiusIsABall() {
        val cylinder = Solids.cylinder(RADIUS, 2 * RADIUS, "c", Frame.WORLD).orThrow()
        val rims = cylinder.edges.filter { it.curve is Circle }
        val ball = Blends.fillet(cylinder, rims, RADIUS, "f").orThrow()
        val properties = checkedProperties(ball)
        assertEquals(4.0 / 3.0 * PI * RADIUS * RADIUS * RADIUS, properties.volume, 1e-9, "the ball's volume")
        assertEquals(4 * PI * RADIUS * RADIUS, properties.area, 1e-9, "the ball's area")
        assertTrue(properties.centroid.distanceTo(Vec3(0.0, 0.0, RADIUS)) < 1e-9, "the ball's centre: ${properties.centroid}")
        val face = ball.faces.single()
        assertTrue(face.surface is Sphere && face.isWhole, "one whole face of the ball: ${face.surface}")
        assertEquals(2, face.origins.count { it.value.startsWith("f[") }, "both fillets' names: ${face.origins}")
    }

    @Test
    fun aTallerCylinderFilletedAtBothEndsByItsRadiusIsACapsule() {
        val cylinder = Solids.cylinder(RADIUS, 4 * RADIUS, "c", Frame.WORLD).orThrow()
        val capsule = Blends.fillet(cylinder, cylinder.edges.filter { it.curve is Circle }, RADIUS, "f").orThrow()
        val volume = PI * RADIUS * RADIUS * 2 * RADIUS + 4.0 / 3.0 * PI * RADIUS * RADIUS * RADIUS
        assertEquals(volume, checkedProperties(capsule).volume, 1e-9, "the capsule's volume")
        assertEquals(2, capsule.faces.count { it.surface is Sphere }, "its two ends: ${capsule.faces.map { it.surface }}")
    }

    private companion object {
        const val RADIUS = 5.0
    }
}
