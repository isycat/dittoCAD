package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The patch of a rim's fillet round an inside corner, its foot cut away by a bore round its axis, offset by itself. */
class AxisStepsTest {
    /** A step whose inside corner is rounded, its top rim filleted, the corner [bored] round the same axis. */
    private fun body(bored: Double?): Body {
        val outline = listOf(Vec2(-WIDE, -WIDE), Vec2(WIDE, -WIDE), Vec2(WIDE, 0.0), Vec2(0.0, 0.0), Vec2(0.0, WIDE), Vec2(-WIDE, WIDE))
        val sharp = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HIGH, "step").orThrow()
        val upright = sharp.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, HIGH / 2)) < 1e-9 }
        val round = Blends.fillet(sharp, listOf(upright), CORNER, "corner").orThrow()
        val rim = round.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).map { it.position }.all { abs(it.z - HIGH) < 1e-9 && it.x > -1e-9 && it.y > -1e-9 }
        }
        val filleted = Blends.fillet(round, rim, RADIUS, "rim").orThrow()
        if (bored == null) return filleted
        val bore = Solids.extrude(Profile.circle(bored), Frame(Vec3(CORNER, CORNER, -1.0), Vec3.X, Vec3.Y), HIGH + 2, "bore").orThrow()
        return Booleans.subtract(filleted, bore).orThrow()
    }

    private fun Body.patch(): Face = faces.single { it.surface is Torus }

    /** The volume the patch sweeps in an offset by [by], each normal ending on the axis where it comes to it. */
    private fun swept(by: Double, bored: Double): Double {
        val reach = RADIUS + by
        val foot = asin((MAJOR - bored) / RADIUS)
        val free = if (reach > MAJOR) minOf(foot, asin(MAJOR / reach)) else foot
        val upTo = { radius: Double, angle: Double ->
            MAJOR * radius * radius / 2 * angle - radius * radius * radius / 3 * (1 - cos(angle))
        }
        val stopped = MAJOR * MAJOR * MAJOR / 6 * (1 / tan(free) - 1 / tan(foot))
        return PI / 2 * (upTo(reach, free) + stopped - upTo(RADIUS, foot))
    }

    private fun grows(by: Double, bored: Double? = BORE) {
        val body = body(bored)
        val made = FaceOffsets.offset(body, body.patch().name, by).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty(), "offset by $by")
        assertEquals(body.faces.size + 4, made.faces.size)
        assertEquals(RADIUS + by, (made.patch().surface as Torus).minor, 1e-9)
        val now = made.faces.associateBy { it.name }
        body.faces.filter { it.name != body.patch().name }.forEach { assertEquals(it.surface, now.getValue(it.name).surface) }
        assertEquals(swept(by, bored ?: CORNER), made.properties.volume - body.properties.volume, 1e-6, "offset by $by")
    }

    @Test
    fun aPatchGrowsWiderThanItsAxisIsFarWhileItStaysOffIt() = grows(SHORT)

    /** Every normal along its foot ends on the axis, in the one point the face offset ends in. */
    @Test
    fun aPatchGrownJustToItsAxisEndsInAPointThere() = grows(MAJOR * RADIUS / (MAJOR - BORE) - RADIUS)

    @Test
    fun aPatchGrownPastItsAxisEndsThere() = grows(FAR)

    /** No face touches the whole fillet at a corner alone, to run on over the gap it would leave. */
    @Test
    fun aWholeFilletGrownPastItsAxisEndsThere() = grows(FAR, bored = null)

    private companion object {
        const val WIDE = 5.0
        const val HIGH = 3.0
        const val CORNER = 0.3
        const val RADIUS = 0.3
        const val MAJOR = CORNER + RADIUS
        const val BORE = 0.375
        const val SHORT = 0.4
        const val FAR = 0.6
    }
}
