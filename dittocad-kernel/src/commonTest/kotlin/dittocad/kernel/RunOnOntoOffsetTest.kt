package dittocad.kernel

import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An edge carried along a file's B-spline face is run on past its ends, so a corner may slide along it. Where the face
 * bends past an end and the edge, drawn on, runs straight, the run-on leaves the face: carried, it goes onto the face's
 * offset, as the face's points there go, not along the normal as far off the offset as it lay off the face (the Voron
 * toolhead's corner of faces 439, 440 and 471, left 5.4 µm off).
 */
class RunOnOntoOffsetTest {
    @Test
    fun aRunOnPastWhereTheFaceBendsGoesOntoTheOffset() {
        val face = Face(bent(), true, emptyList(), FaceName("bent"))
        val edge = Edge(straight(), 0.0, 1.0, Vertex(Vec3(FROM, 0.0, 0.0)), Vertex(Vec3(TO, 0.0, 0.0)))
        val offset = OffsetMove({ if (it === face) MOVE else 0.0 }, Tolerance.DEFAULT)
        val carried = assertIs<BSplineCurve>(offset.carriedAlong(edge, face, face, MOVE))
        val points = (0..CHECKS).map { carried.point(carried.from + (carried.to - carried.from) * it / CHECKS) }
        val past = points.filter { it.x > BEND }
        assertTrue(past.isNotEmpty(), "the edge is run on past where the face bends")
        val worst = points.maxOf { abs(face.surface.signedDistance(it) - MOVE) }
        assertTrue(worst <= OFF, "every point of the curve carried lies on the face's offset: worst $worst off it")
    }

    /**
     * A face flat at z = 0 for x up to [BEND], bending up past it as (x - [BEND])² to x = 2, y from -1 to 1: a quadratic
     * B-spline whose curvature jumps across its knot line at x = [BEND].
     */
    private fun bent(): BSplineSurface {
        val profile = listOf(Vec3(0.0, 0.0, 0.0), Vec3(HALF, 0.0, 0.0), Vec3(BEND + HALF, 0.0, 0.0), Vec3(2.0, 0.0, 1.0))
        val rows = profile.map { p -> listOf(-1.0, 1.0).map { y -> Vec3(p.x, y, p.z) } }
        return BSplineSurface(2, 1, listOf(0.0, 0.0, 0.0, HALF, 1.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), rows)
    }

    /** A straight cubic along x at y = 0 from [FROM] to [TO], on the flat part of the face. */
    private fun straight(): BSplineCurve =
        BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, (0..3).map { Vec3(FROM + (TO - FROM) * it / 3, 0.0, 0.0) })

    private companion object {
        const val MOVE = 0.05
        const val FROM = 0.6
        const val TO = 0.9
        const val BEND = 1.0
        const val HALF = 0.5
        const val CHECKS = 400

        /** How far off the offset a carried curve may lie: the model's resolution. */
        const val OFF = 1e-6
    }
}
