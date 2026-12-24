package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BoreEnds
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class FlangeShoulderTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val wide = 3.3
    private val narrow = 2.0
    private val flange = 5.0
    private val left = -6.0
    private val right = 9.0
    private val shoulder = -2 * wall
    private val section = Profile.polygon(
        listOf(
            Vec2(0.0, left),
            Vec2(wide, left),
            Vec2(wide, shoulder),
            Vec2(flange, shoulder),
            Vec2(flange, 0.0),
            Vec2(narrow, 0.0),
            Vec2(narrow, right),
            Vec2(0.0, right),
        ),
    )
    private val frame = Frame(Vec3.ZERO, Vec3.Y, Vec3.X)
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val pin = Solids.revolve(section, frame, axis, TWO_PI, "pin").orThrow()

    @Test
    fun theCavityStepsWhereTheTwoFlangeWallsMeet() {
        checkShoulder(Shells.shell(pin, wall, emptySet(), "shell").orThrow())
    }

    @Test
    fun subtractingTheWallsKeepsBothShoulders() {
        checkShoulder(assertNotNull(DeMorganShell.hollow(pin, wall, emptySet(), "shell", fit)))
    }

    @Test
    fun aReversedRimCutsOnlyTheRingOutsideTheShaft() {
        val outline = listOf(
            Vec2(0.0, 0.0),
            Vec2(1.0, 0.0),
            Vec2(1.0, 3.0),
            Vec2(2.0, 4.0),
            Vec2(2.0, 3.5),
            Vec2(4.0, 3.5),
            Vec2(4.0, 6.0),
            Vec2(0.0, 6.0),
        )
        val part = Solids.revolve(Profile.polygon(outline), frame, axis, TWO_PI, "undercut").orThrow()
        val rim = part.faces.single { it.surface is Cylinder && !it.forward }
        val tool = assertNotNull(BoreEnds(emptySet(), fit, part::facesOn).bottom(rim, rim.surface as Cylinder, wall))
        assertEquals(Containment.OUTSIDE, tool.locate(Vec3(3.75, 0.0, 0.0), fit))
        assertEquals(Containment.INSIDE, tool.locate(Vec3(3.75, 2.25, 0.0), fit))
        assertNear(PI * (2.5 * 2.5 - 2.0 * 2.0) * 0.5, checkedProperties(tool).volume)
    }

    private fun checkShoulder(made: Body) {
        val step = shoulder + wall
        val large = wide - wall
        val small = narrow - wall
        val between = (large + narrow) / 2
        fun at(x: Double, radius: Double, expected: Containment) {
            val point = Vec3(x, 0.0, radius)
            assertEquals(expected, made.locate(point, fit), "at $point")
        }
        at(-0.75, 3.4, Containment.INSIDE)
        at(step - wall / 2, between, Containment.OUTSIDE)
        at(step, between, Containment.BOUNDARY)
        at(step + wall / 2, between, Containment.INSIDE)
        for ((x, radius) in listOf((left + shoulder) / 2 to large, right / 2 to small)) {
            at(x, radius - wall / 2, Containment.OUTSIDE)
            at(x, radius, Containment.BOUNDARY)
            at(x, radius + wall / 2, Containment.INSIDE)
        }
        assertEquals(2, made.shells.size)
        val hollow = PI * (large * large * (step - left - wall) + small * small * (right - wall - step))
        assertNear(hollow, checkedProperties(pin).volume - checkedProperties(made).volume)
    }
}
