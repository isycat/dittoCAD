package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WallCover
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Whether walls are said to fill a body: where every point lies within them, never where one lies past them. */
class WallCoverTest {
    private fun fills(body: Body, walls: Double, vararg open: String): Boolean? =
        WallCover(body, walls, open.map(::FaceName).toSet(), Tolerance.DEFAULT).fills

    @Test
    fun wallsThickerThanHalfTheBodyFillIt() {
        val plate = box(40.0, 30.0, 4.0)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(Profile.circle(2.0, Vec2(20.0, 0.0)), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "o").orThrow()
        val drilled = Booleans.subtract(plate, cylinder(5.0, 10.0, Frame(Vec3(20.0, 15.0, -3.0), Vec3.X, Vec3.Y))).orThrow()
        listOf(plate, drilled, cylinder(2.0, 60.0), ring).forEachIndexed { at, body ->
            assertNotEquals(false, fills(body, 2.2), "$at")
            assertNotEquals(true, fills(body, 1.8), "$at")
        }
        assertEquals(true, fills(ring, 2.2))
        assertEquals(false, fills(ring, 1.8))
    }

    @Test
    fun anOpenedFaceHasNoWall() {
        val plate = box(40.0, 30.0, 4.0)
        assertNotEquals(true, fills(plate, 3.8, "box.top"))
        assertNotEquals(false, fills(plate, 4.2, "box.top"))
        assertEquals(false, fills(plate, 9.0, "box.top", "box.bottom"))
    }

    @Test
    fun wallsThatOnlyJustMeetAreNeverSaidToLeaveRoom() {
        listOf(box(40.0, 30.0, 4.0), cylinder(2.0, 60.0)).forEach { assertNotEquals(false, fills(it, 2.0)) }
    }
}
