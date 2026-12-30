package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A file's loose fit, as the meeting of faces is coarsened to: 4.5 microns. */
private val LOOSE = Tolerance(linear = 0.0045)

/** The hole's radius. */
private const val RADIUS = 25.0

/** A tilt at which the section's ellipse is 2 microns wider than the hole: within the loose fit, far over a micron. */
private val TILT = acos(RADIUS / (RADIUS + 0.002))

/**
 * A plane that cuts a cylinder at a slight slant meets it in an ellipse. Where the ellipse's axes differ by less than a
 * loose file fit it is still no circle: a circle in its place leaves the cut's edges off their faces by microns, a gap a
 * part may not have, and a later draft beside it finds the offsets of the faces round its corners missing each other.
 */
class LooseFitSectionTest {
    private val axis = Vec3(0.0, sin(TILT), cos(TILT))
    private val hole = Frame(Vec3(30.0, 30.0, -5.0), Vec3.X, Vec3(0.0, cos(TILT), -sin(TILT)))

    @Test
    fun aSlantedSectionWithinTheFitStaysOnBothSurfaces() {
        val plane = Plane(Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y))
        val cylinder = Cylinder(hole, RADIUS)
        val curves = (intersect(plane, cylinder, LOOSE) as SurfaceIntersection.Curves).curves
        assertEquals(1, curves.size)
        val off = (0 until 64).maxOf { i ->
            val p = curves[0].point(2.0 * PI * i / 64)
            maxOf(abs(plane.signedDistance(p)), abs(((p - hole.origin) cross axis).length - RADIUS))
        }
        assertTrue(off <= 1e-9, "the section parts from its surfaces by $off mm")
    }

    @Test
    fun aSlantedHoleAtTheFitLeavesNoGap() {
        val made = Booleans.subtract(box(60.0, 60.0, 10.0), cylinder(RADIUS, 20.0, hole, "hole"), LOOSE).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made, Tolerance.DEFAULT))
    }

    @Test
    fun aSideDraftedBesideTheSlantedHoleAtTheFit() {
        val holed = Booleans.subtract(box(60.0, 60.0, 10.0), cylinder(RADIUS, 20.0, hole, "hole"), LOOSE).orThrow()
        val drafted = Shells.draft(holed, setOf(FaceName("box.side0")), PI / 36, Frame.WORLD, LOOSE).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(drafted, Tolerance.DEFAULT))
    }
}
