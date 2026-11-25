package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs

/** Solids a flat face sweeps of itself: what pressing or pulling the face adds to its body or takes from it. */
object Prisms {
    /**
     * The prism [face] sweeps along its outward normal by [distance]: outside its body for a positive distance, into it
     * for a negative one. Its faces are named after [name], its end away from the face `<name>.top` when pulled and
     * `<name>.bottom` when pushed. The face must be flat; its edges may be any curves in its plane.
     */
    fun of(face: Face, distance: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        val (frame, profile) = outlineOf(face, tolerance)
        swept(frame, profile, distance, name, tolerance)
    }

    /**
     * The flat [face]'s region as a profile in its own plane: the frame of the face's axes, its normal pointing out of the
     * body, and the face's largest loop outside, the others its holes: lines and circular arcs as such, any other curve
     * as a B-spline in the plane, exactly where a B-spline writes it so (an ellipse, a B-spline), else within [tolerance].
     */
    fun outline(face: Face, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Pair<Frame, Profile>> =
        outcomeOf { outlineOf(face, tolerance) }

    /** The prism [profile], drawn in [frame], sweeps along the frame's normal by [distance], either way. */
    fun of(frame: Frame, profile: Profile, distance: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { swept(frame, profile, distance, name, tolerance) }

    private fun outlineOf(face: Face, tolerance: Tolerance): Pair<Frame, Profile> {
        val plane = face.surface as? Plane ?: fail(
            FailureKind.INVALID_INPUT,
            "only a flat face can be pressed, pulled or extruded from, and ${face.name} is curved",
            faces = listOf(face.name),
        )
        // The face's own axes, the normal pointing out of the body.
        val frame = if (face.forward) plane.frame else Frame(plane.frame.origin, plane.frame.x, -plane.frame.y)
        return frame to profileOf(face, frame, tolerance)
    }

    private fun swept(frame: Frame, profile: Profile, distance: Double, name: String, tolerance: Tolerance): Body {
        val start = if (distance >= 0.0) frame else frame.copy(origin = frame.origin + frame.z * distance)
        return when (val made = Solids.extrude(profile, start, abs(distance), name, tolerance)) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> throw FailureException(made.failure)
        }
    }

    /** The region [face] bounds, drawn in [frame], the face's plane: its largest loop outside, the others its holes. */
    internal fun profileOf(face: Face, frame: Frame, tolerance: Tolerance): Profile {
        val loops = face.loops.map { loopOf(it, frame, tolerance) }
        val outer = loops.maxBy { abs(areaOf(it)) }
        return Profile(outer, loops.filterNot { it === outer })
    }

    private fun areaOf(loop: ProfileLoop): Double = when (loop) {
        is ProfileLoop.Path -> loop.signedArea()
        is ProfileLoop.Round -> loop.radius * loop.radius
    }

    private fun loopOf(loop: Loop, frame: Frame, tolerance: Tolerance): ProfileLoop {
        fun flat(p: Vec3) = frame.toLocal(p).let { Vec2(it.x, it.y) }
        val circle = loop.coedges.singleOrNull()?.takeIf { it.edge.isClosed }?.let { it to (it.edge.curve as? Circle) }
        if (circle != null) {
            val (use, curve) = circle
            if (curve != null) return ProfileLoop.Round(flat(curve.frame.origin), curve.radius, turnsLeft(use, curve, frame))
        }
        return ProfileLoop.Path(
            flat(loop.coedges.first().startVertex.position),
            loop.coedges.map {
                segmentOf(it, frame, tolerance, ::flat)
            },
        )
    }

    private fun segmentOf(use: Coedge, frame: Frame, tolerance: Tolerance, flat: (Vec3) -> Vec2): Segment =
        when (val curve = use.edge.curve) {
            is Line -> Segment.LineTo(flat(use.endVertex.position))
            is Circle -> Segment.ArcTo(flat(use.endVertex.position), flat(curve.frame.origin), turnsLeft(use, curve, frame))
            else -> Segment.CurveTo(flat(use.endVertex.position), inPlane(use, frame, tolerance))
        }

    /**
     * The edge [use] runs along, the way it runs, as a B-spline drawn in [frame]: from its start in the plane's own
     * coordinates, its height off the plane nothing, as the face lies in the plane.
     */
    private fun inPlane(use: Coedge, frame: Frame, tolerance: Tolerance): BSplineCurve {
        val edge = use.edge
        val spline = edge.curve.asSpline(edge.start, edge.end, tolerance.linear).let { if (use.forward) it else it.reversed() }
        return spline.copy(points = spline.points.map { frame.toLocal(it).copy(z = 0.0) })
    }

    /** Whether [use] of an arc of [circle] turns counterclockwise seen from [frame]'s normal. */
    private fun turnsLeft(use: Coedge, circle: Circle, frame: Frame): Boolean = (circle.frame.z dot frame.z > 0.0) == use.forward
}
