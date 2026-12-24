package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SplineRunsOnWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face drafted beside a round wall a file writes as a B-spline: the wall runs on as the cylinder it follows, so the
 * draft is the one the same part gives with the wall a cylinder. Past its border a spline is only its slope carried
 * straight on, and where the border is slanted across the wall that leaves the wall: a corner slid along it lies off it.
 */
class DraftBesideASplineWallTest {
    /** A segment of a disc of [RADIUS], cut off flat at x = [CHORD], [HEIGHT] high. */
    private fun segment(): Body {
        val half = sqrt(RADIUS * RADIUS - CHORD * CHORD)
        val path = ProfileLoop.Path(
            Vec2(CHORD, -half),
            listOf(Segment.ArcTo(Vec2(CHORD, half), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(CHORD, -half))),
        )
        return Solids.extrude(Profile(path), Frame.WORLD, HEIGHT, "segment").orThrow()
    }

    /**
     * [body] with its round wall a B-spline as a file writes it: on the wall, its sides upright, but its top border
     * slanted, rising by [SLANT] of the way in from the flat face, whose corners it passes through. Past such a border
     * the spline carried straight on leaves the wall.
     */
    private fun filed(body: Body): Body = Body(
        body.faces.map { face ->
            if (face.surface !is Cylinder) return@map face
            val sweep = acos(CHORD / RADIUS)
            val upright = Ruled(Circle(Frame.WORLD, RADIUS), Circle(Frame(Vec3(0.0, 0.0, HEIGHT), Vec3.X, Vec3.Y), RADIUS))
                .asSpline(-sweep, sweep, SMOOTH)
            val net = upright.net.map { (low, high) -> listOf(low, high + Vec3.Z * (SLANT * (high.x - CHORD))) }
            val surface = BSplineSurface(upright.degreeU, upright.degreeV, upright.knotsU, upright.knotsV, net)
            val middle = face.edges.first().midpoint
            Face(surface, (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
        },
    )

    /** [body] with its top drafted about a plane square to x, [FAR] away, so the top rises well past the wall's border. */
    private fun drafted(body: Body): Body {
        val top = body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.z - HEIGHT) < SMOOTH } }
        return Shells.draft(body, setOf(top.name), ANGLE, Frame(Vec3(FAR, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
    }

    @Test
    fun theWallRunsOnAsTheCylinderItFollows() {
        val filed = filed(segment())
        val made = drafted(filed)
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(filed), Tolerance.DEFAULT.over(filed)), "sound")
        val exact = MassProperties.of(drafted(segment())).volume
        assertNear(exact, MassProperties.of(made).volume, NEAR, "the volume the part with a cylinder for its wall gives:")
        assertEquals(filed.faces.size, made.faces.size, "no face added")
    }

    @Test
    fun theWallIsLookedForOnceByTheDraftAndOnceByItsCheck() {
        val filed = filed(segment())
        val before = SplineRunsOnWork.fits
        drafted(filed)
        assertEquals(2, SplineRunsOnWork.fits - before, "fits of the one spline wall")
    }

    @Test
    fun noWallIsLookedForWhereTheDraftIsMadeWithoutIt() {
        val whole = segment()
        val before = SplineRunsOnWork.fits
        drafted(whole)
        assertEquals(0, SplineRunsOnWork.fits - before, "fits beside no spline")
    }

    private companion object {
        const val RADIUS = 10.0
        const val CHORD = 6.0
        const val HEIGHT = 8.0
        const val ANGLE = 3 * PI / 180
        const val FAR = 126.0
        const val SLANT = 1.0
        const val SMOOTH = 1e-7
        const val NEAR = 1e-4
    }
}
