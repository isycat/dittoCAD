package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

class StudOpeningTest {
    private val wall = 0.5
    private val base = box(10.0, 10.0, 6.0)
    private val foot = Vec3(5.0, 5.0, 6.0)
    private val hollowed = 10.0 * 10.0 * 6.0 - 9.0 * 9.0 * 5.0

    /** [base] with a stud leaning by [lean], of [radius] at its [foot], narrowing by [slope] to its cap at [height]. */
    private fun studded(radius: Double, slope: Double, lean: Double, height: Double): Body {
        val up = Vec3(sin(lean), 0.0, cos(lean))
        val root = -1.0
        val section = listOf(
            Vec2(0.0, root),
            Vec2(radius - slope * root, root),
            Vec2(radius - slope * height, height),
            Vec2(0.0, height),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stud = Solids.revolve(Profile.polygon(section), Frame(foot, Vec3.Y, up), axis, 2 * PI, "stud").orThrow()
        return Booleans.union(base, stud).orThrow()
    }

    private fun Body.openedThroughStud(): Body {
        val side = faces.single { it.surface is Cone || it.surface is Cylinder }
        val cap = faces.single { it.surface is Plane && it.edges.all { edge -> edge.isClosed } && it.loops.size == 1 }
        val made = Shells.shell(this, wall, setOf(side.name), "shell").orThrow()
        assertEquals(1, made.shells.size)
        assertEquals(Containment.OUTSIDE, made.locate(cap.bounds.center - cap.normalAt(cap.bounds.center) * (wall / 2), Tolerance.DEFAULT))
        assertEquals(Containment.OUTSIDE, made.locate(foot - Vec3.Z * (wall / 2), Tolerance.DEFAULT))
        return made
    }

    @Test
    fun aRoundStudGoesWithItsSideAndLeavesItsHole() {
        val radius = 0.9
        val made = studded(radius, 0.0, 0.0, 1.2).openedThroughStud()
        assertNear(hollowed - PI * radius * radius * wall, checkedProperties(made).volume)
    }

    @Test
    fun aLeaningTaperedStudLeavesAHoleAsDeepAsTheWallIsAlongIt() {
        val radius = 0.9
        val slope = tan(PI / 36)
        val lean = PI / 15
        // A plane leaning by the angle cuts the cone this far along its axis into an ellipse.
        val beneath = { along: Double -> PI * slope * slope * along.pow(3) / (3 * sqrt(1 - (slope * tan(lean)).pow(2)).pow(3)) }
        val apex = radius / slope
        val plug = beneath(apex + wall / cos(lean)) - beneath(apex)
        val made = studded(radius, slope, lean, 1.2).openedThroughStud()
        assertNear(hollowed - plug, checkedProperties(made).volume)
    }
}
