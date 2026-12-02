package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Finding a body's chamfers reads each face once, however long the strip of smooth faces it lies in: a prism of [sides]
 * sides rounded at every upright edge is one strip of twice as many faces round it, and twice the sides is about twice
 * the work, not four times, as it was when every face of a strip read the whole strip again (opening a file read every
 * solid's chamfers so). Nor is a strip walked from a face that is no stretch of a chamfer: no strip with it is one.
 */
class ChamferStripWorkTest {
    private fun rounded(sides: Int): Body {
        val corners = (0 until sides).map { Vec2(30.0 * cos(it * 2 * PI / sides), 30.0 * sin(it * 2 * PI / sides)) }
        val prism = Solids.extrude(Profile.polygon(corners), Frame.WORLD, 10.0, "F1").orThrow()
        val upright = prism.edges.filter { edge ->
            val way = edge.endVertex.position - edge.startVertex.position
            abs(way.z) > 1.0 && abs(way.x) + abs(way.y) < 1e-9
        }
        return Blends.fillet(prism, upright, 2.0, "F2").orThrow()
    }

    private fun work(sides: Int): Int {
        val work = WedgeWork()
        val body = rounded(sides)
        val found = Chamfers.of(body, work = work)
        assertTrue(found.isEmpty(), "a rounded prism has no chamfer")
        // A face that is no stretch of a chamfer is not walked along its strip: each face costs a few looked at, not the strip's.
        assertTrue(work.faces <= LOOKED_AT * body.faces.size, "${work.faces} faces looked at for ${body.faces.size} faces")
        return work.faces
    }

    @Test
    fun twiceTheSidesIsAboutTwiceTheWork() {
        val few = work(SIDES)
        val many = work(2 * SIDES)
        assertTrue(few > 0, "the faces are read")
        assertTrue(many < 3 * few, "twice the sides, $many faces looked at against $few: no more than twice and a little")
    }

    private companion object {
        const val SIDES = 12
        const val LOOKED_AT = 6
    }
}
