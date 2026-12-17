package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.interiorPoints
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A tooth 0.8 mm wide cut from a disc whose top rim is a shallow cone, ten degrees off the top, the cone shifted along
 * its own normal: pushed in, every point of the face goes into the solid, so whatever the faces round it come to meet
 * as, the solid never grows; pulled out it never shrinks. A move that would break that is refused, not built.
 */
class ShiftGoesItsWayTest {
    private fun tooth(): Body {
        val keep = Solids.box(Vec3(RADIUS + 1.0, WIDE, HIGH + 1.0), "keep", Frame(Vec3(0.0, -WIDE / 2.0, -0.5), Vec3.X, Vec3.Y))
        return Booleans.intersect(disc(), keep.orThrow()).orThrow()
    }

    private fun disc(): Body = Solids.revolve(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS, 0.0), Vec2(RADIUS, HIGH - DROP), Vec2(RADIUS - RIM, HIGH), Vec2(0.0, HIGH))),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "disc",
    ).orThrow()

    @Test
    fun aRimShiftedAlongItsNormalChangesTheSolidOnlyTheWayItGoes() {
        val body = tooth()
        val face = body.faces.single { it.surface is Cone }
        val normal = face.normalAt(face.interiorPoints().first())
        val before = body.properties.volume
        BY.forEach { by ->
            val made = Shells.shiftFace(body, face.name, normal * by, Tolerance.DEFAULT)
            if (made is Outcome.Done) {
                val change = made.value.properties.volume - before
                assertTrue(change * by >= 0.0, "shifted $by: the volume changed by $change")
            }
        }
    }

    private companion object {
        const val RADIUS = 10.0
        const val HIGH = 5.0
        const val RIM = 1.0
        const val DROP = 0.176
        const val WIDE = 0.8
        val BY = listOf(-0.05, -0.5, -1.0, 0.05, 0.5, 1.0)
    }
}
