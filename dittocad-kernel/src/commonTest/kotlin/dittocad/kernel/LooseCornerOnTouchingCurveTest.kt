package dittocad.kernel

import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.TouchingCorners
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A corner on the curve two faces touch along is held to that curve once both are offset ([TouchingCorners.onCurves]).
 * A file's corner that lay a little off the curve, as a file's writer leaves one, may lie as far off it once both are
 * carried, and no further (the Voron toolhead's corners round face 439, refused at ±0.05 mm without it).
 */
class LooseCornerOnTouchingCurveTest {
    @Test
    fun aFilesCornerOffTheCurveMayLieAsFarOffItOnceOffset() {
        // A flat face z = 0 and a cylinder about y beneath it, touching along the y axis; their edge's far corner lies
        // [LOOSE] off the line, past the resolution, as a file left it.
        val near = Vertex(Vec3.ZERO)
        val far = Vertex(Vec3(LOOSE, 1.0, 0.0))
        val edge = Edge(Line(Vec3.ZERO, Vec3.Y), 0.0, 1.0, near, far)
        val flat = Face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), true, listOf(Loop(listOf(Coedge(edge, true)))), FaceName("flat"))
        val round = Face(
            Cylinder(Frame(Vec3(0.0, 0.0, -RADIUS), Vec3.Z, Vec3.X), RADIUS),
            true,
            listOf(Loop(listOf(Coedge(edge, false)))),
            FaceName("round"),
        )
        val corners = TouchingCorners(
            OffsetMove({ MOVE }, Tolerance.DEFAULT),
            Tolerance.DEFAULT,
            emptyMap(),
            { false },
            mapOf(edge to listOf(flat, round)),
            mapOf(far to listOf(edge)),
        )
        val went = far.position + Vec3.Z * MOVE
        assertTrue(corners.onCurves(far, went), "the corner gone with both faces, as far off their curve as it lay")
        assertFalse(corners.onCurves(far, went + Vec3.X * LOOSE), "the corner twice as far off the curve is no corner of them")
    }

    private companion object {
        const val MOVE = 0.05
        const val RADIUS = 1.0

        /** How far off the faces' curve a file's corner lies: past the model's resolution. */
        const val LOOSE = 4e-7
    }
}
