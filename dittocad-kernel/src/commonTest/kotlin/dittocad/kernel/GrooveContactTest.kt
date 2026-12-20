package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.grooveContacts
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class GrooveContactTest {
    private val axis = Frame.WORLD

    private fun grooved(count: Int): Body {
        val blank = cylinder(5.0, 1.0, axis)
        return (0..2).fold(blank) { body, i ->
            val theta = PI / 2 + i * 2 * PI / count
            val place = Frame(Vec3(5 * cos(theta), 5 * sin(theta), -1.0), axis.x, axis.y)
            val groove = cylinder(0.05, 3.0, place, "slot$i")
            Booleans.subtract(body, groove).orThrow()
        }
    }

    @Test
    fun aFilletMeetsTheWallBeyondTheNextGrooveOnlyWhenItReachesItsFarEdge() {
        for (count in listOf(150, 180)) {
            val body = grooved(count)
            val floor = body.faces.single { it.surface is Cylinder && !it.forward && it.name.value.startsWith("slot0") }
            val wall = body.facesBeside(floor).single { face ->
                face.surface is Cylinder && face.forward && body.facesBeside(face).any { it.name.value.startsWith("slot1") }
            }
            val contact = assertNotNull(grooveContacts(body, floor, Tolerance.DEFAULT)[wall.name])
            assertEquals(count == 180, contact.reaches(0.5))
            assertEquals(false, contact.reaches(0.1))
            assertEquals(false, contact.reaches(2.0))
        }
    }
}
