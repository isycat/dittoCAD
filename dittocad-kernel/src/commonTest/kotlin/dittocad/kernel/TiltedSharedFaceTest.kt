package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A tool face that lies on a face of the body but is tilted by about 1.6e-8 rad, as a file's faces fitted apart are:
 * within the linear tolerance of it everywhere both faces reach, further than the angular tolerance (1e-10) from
 * parallel, so the two infinite surfaces cross far outside both faces (here 30 mm before the body's start). Such a pair
 * is one surface where the faces are, and the body is cut where the tool's face ends. Each case runs untilted
 * (control), tilted one way and tilted the other. Faces that really cross or part inside the faces still meet in their
 * section.
 */
class TiltedSharedFaceTest {
    private val tilt = 1.5593899045832594e-8

    /** A cylinder with a flat chord cut at y = 0, kept for y >= 0. The flat spans x 0..6, z 0..10, creases at both ends. */
    private val body: Body = Booleans.intersect(
        cylinder(5.0, 10.0, Frame(Vec3(3.0, 4.0, 0.0), Vec3.X, Vec3.Y), "round"),
        box(20.0, 10.0, 12.0, Vec3(-8.0, 0.0, -1.0), "half"),
    ).orThrow()

    /** A frame whose y = 0 plane (and z axis) are tilted by [t] about a line along x at z = [line], passing y = 0 there. */
    private fun tilted(x: Double, z: Double, t: Double, line: Double = -30.0) =
        Frame(Vec3(x, -t * (z - line), z), Vec3.X, Vec3(0.0, 1.0, t))

    private fun wall(x0: Double, x1: Double, z0: Double, z1: Double, t: Double, line: Double = -30.0): Body =
        Solids.box(Vec3(x1 - x0, 2.0, z1 - z0), "tool", tilted(x0, z0, t, line)).orThrow()

    /** The volume of [made], once it is found sound at the [tolerance] it was made at. */
    private fun volume(made: Body, tolerance: Tolerance): Double {
        assertEquals(emptyList(), BodyCheck.findings(made, tolerance))
        return MassProperties.of(made).volume
    }

    private fun subtracted(tool: Body, shells: Int, tolerance: Tolerance): Pair<Body, Double> {
        val made = Booleans.subtract(body, tool, tolerance).orThrow()
        val removed = volume(body, tolerance) - volume(made, tolerance)
        assertEquals(shells, made.shells.size, "removed $removed")
        return made to removed
    }

    // The wall covers the flat's whole width and ends 0.45 mm before the flat's end, so its end edge runs from crease to crease.
    // Tilted about a line 30 mm off, its face parts from the flat by up to 0.62 microns: within a file's fit of a micron.
    private fun endsInsideTheFlat(t: Double, shells: Int = 1, tolerance: Tolerance = FIT) =
        assertNear(6.0 * 9.1 * 2.0, subtracted(wall(0.0, 6.0, 0.45, 9.55, t), shells, tolerance).second, 1e-6)

    // The wall covers the flat's whole length too, at the model's resolution: tilted, it dips into the flat, or passes half
    // a micron over it and leaves a skin that thick joined to the body along both creases.
    private fun coversTheFlat(t: Double) = assertNear(120.0, subtracted(wall(0.0, 6.0, -1.0, 11.0, t), 1, Tolerance.DEFAULT).second, 1e-6)

    private fun cylinderOnCylinder(t: Double, line: Double = -30.0, tolerance: Tolerance = Tolerance.DEFAULT) {
        val round = cylinder(5.0, 10.0, Frame.WORLD, "round")
        val tool = cylinder(5.0, 6.0, tilted(0.0, -1.0, t, line), "tool")
        val made = Booleans.subtract(round, tool, tolerance).orThrow()
        assertEquals(1, made.shells.size)
        assertNear(125.0 * PI, volume(round, tolerance) - volume(made, tolerance), 1e-6)
    }

    // Tilted further about a line across the middle of the flat, the wall's face crosses the flat there, parting from it
    // by microns at its ends: the flat is cut along the crossing, and the wedge under the wall stays.
    private fun crossesTheFlat(t: Double) {
        val (made, removed) = subtracted(wall(0.0, 6.0, 0.45, 9.55, t, CROSSING), 1, Tolerance.DEFAULT)
        assertNear(6.0 * 9.1 * 2.0, removed, 1e-6)
        assertTrue(made.edges.any { it.midpoint.distanceTo(Vec3(3.0, 0.0, CROSSING)) < 1e-6 }, "no edge where the wall crosses the flat")
    }

    // A tool cylinder of the body's radius a micron aside: the walls cross at a shallow angle along two lines, and the
    // body keeps the sliver between them.
    private fun cylinderCrossing(aside: Double) {
        val round = cylinder(5.0, 10.0, Frame.WORLD, "round")
        val made = Booleans.subtract(round, cylinder(5.0, 6.0, Frame(Vec3(aside, 0.0, -1.0), Vec3.X, Vec3.Y), "tool")).orThrow()
        assertEquals(1, made.shells.size)
        val lens = 2.0 * 25.0 * acos(abs(aside) / 10.0) - abs(aside) / 2.0 * sqrt(100.0 - aside * aside)
        assertNear(5.0 * lens, checkedProperties(round).volume - checkedProperties(made).volume, 1e-9)
        assertEquals(2, made.edges.count { abs(it.midpoint.x - aside / 2.0) < abs(aside) / 4.0 }, "no edges where the walls cross")
    }

    @Test fun endsInsideTheFlatUntilted() = endsInsideTheFlat(0.0)

    @Test fun endsInsideTheFlatTiltedOneWay() = endsInsideTheFlat(tilt)

    @Test fun endsInsideTheFlatTiltedTheOther() = endsInsideTheFlat(-tilt)

    // At the model's own resolution the same wall is no flush face: tilted one way it dips into the flat and opens it, the
    // other way it stays half a micron clear of it and leaves a sealed hollow under a skin.
    @Test fun dipsIntoTheFlatAtTheModelsResolution() = endsInsideTheFlat(tilt, 1, Tolerance.DEFAULT)

    @Test fun staysClearOfTheFlatAtTheModelsResolution() = endsInsideTheFlat(-tilt, 2, Tolerance.DEFAULT)

    @Test fun coversTheFlatUntilted() = coversTheFlat(0.0)

    @Test fun coversTheFlatTiltedOneWay() = coversTheFlat(tilt)

    @Test fun coversTheFlatTiltedTheOther() = coversTheFlat(-tilt)

    @Test fun cylinderOnCylinderUntilted() = cylinderOnCylinder(0.0)

    @Test fun cylinderOnCylinderTiltedOneWay() = cylinderOnCylinder(tilt)

    @Test fun cylinderOnCylinderTiltedTheOther() = cylinderOnCylinder(-tilt)

    @Test fun cylinderOnCylinderAtAFilesFitTiltedOneWay() = cylinderOnCylinder(tilt, tolerance = FIT)

    @Test fun cylinderOnCylinderAtAFilesFitTiltedTheOther() = cylinderOnCylinder(-tilt, tolerance = FIT)

    @Test fun cylinderMeetingAtItsOwnStartTiltedOneWay() = cylinderOnCylinder(tilt, -1.0)

    @Test fun cylinderMeetingAtItsOwnStartTiltedTheOther() = cylinderOnCylinder(-tilt, -1.0)

    @Test fun crossesTheFlatOneWay() = crossesTheFlat(SHALLOW)

    @Test fun crossesTheFlatTheOther() = crossesTheFlat(-SHALLOW)

    @Test fun cylinderCrossingOneWay() = cylinderCrossing(ASIDE)

    @Test fun cylinderCrossingTheOther() = cylinderCrossing(-ASIDE)

    private companion object {
        const val CROSSING = 5.0
        const val SHALLOW = 1e-6
        val FIT = Tolerance(linear = 1e-6)
        const val ASIDE = 1e-6
    }
}
