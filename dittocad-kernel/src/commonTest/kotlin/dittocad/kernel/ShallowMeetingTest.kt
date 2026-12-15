package dittocad.kernel

import dittocad.kernel.blend.meetingNear
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A blend's contact meeting the edge its face runs on smoothly along, at a shallow angle, is found where they meet: going
 * to the nearest point of each in turn closes in by the same small share each time, and 64 such steps from 5 mm away
 * stopped 0.2 mm short of it here (the buggy's Spoiler_3 fillet between faces 106 and 223 was refused so at face 74).
 */
class ShallowMeetingTest {
    @Test
    fun aContactMeetingItsEdgeAtAShallowAngleIsFoundWhereTheyMeet() {
        val angle = 0.05
        val contact = Line(Vec3.ZERO, Vec3(cos(angle), sin(angle), 0.0))
        val edge = Line(Vec3.ZERO, Vec3(1.0, 0.0, 0.0))
        val found = meetingNear(contact, edge, Vec3(5.0, 0.5, 0.0), Tolerance.DEFAULT)
        assertTrue(found.length <= Tolerance.DEFAULT.linear, "met at $found, not where the two lines cross")
    }
}
