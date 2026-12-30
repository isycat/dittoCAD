package dittocad.kernel.construct

import dittocad.kernel.blend.footOf
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.breaksCrossed
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.followed
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.joinedEnds
import dittocad.kernel.geometry.jumpOf
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.remembered
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * Each face moved along its outward normal by [distanceOf] it, onto its surface's offset. Where every face moves as one,
 * an offset or a shell's hollow, a curved face whose radius the move takes to nothing closes up and the faces round it
 * meet ([closing]); a face moved alone does not, since the faces round it stay and would not meet where it was.
 */
internal class OffsetMove(
    private val distances: (Face) -> Double,
    private val tolerance: Tolerance,
    override val closing: Boolean = false,
    override val flips: Boolean = closing,
    override val merges: Boolean = false,
    private val foldCache: FoldCache = FoldCache(),
    private val rim: RimOffsets? = null,
) : SurfaceMove {
    /** Monotonic per-move cache of [BSplineSurface.foldsOffset] keyed by surface identity. */
    internal class FoldCache {
        private class Bounds(
            var maxSafePos: Double = 0.0,
            var minFoldPos: Double = Double.POSITIVE_INFINITY,
            var maxSafeNeg: Double = 0.0,
            var minFoldNeg: Double = Double.NEGATIVE_INFINITY,
        )

        private class Key(val surface: BSplineSurface) {
            override fun equals(other: Any?): Boolean = other is Key && other.surface === surface

            override fun hashCode(): Int = surface.net.size * HASH + surface.knotsU.size
        }

        private val bySurface = LinkedHashMap<Key, Bounds>()

        fun folds(surface: BSplineSurface, along: Double): Boolean {
            if (along == 0.0) return false
            val bounds = bySurface.getOrPut(Key(surface)) { Bounds() }
            return if (along > 0.0) {
                when {
                    along <= bounds.maxSafePos -> false
                    along >= bounds.minFoldPos -> true
                    else -> surface.foldsOffset(along).also { folded ->
                        if (folded) bounds.minFoldPos = along else bounds.maxSafePos = along
                    }
                }
            } else {
                when {
                    along >= bounds.maxSafeNeg -> false
                    along <= bounds.minFoldNeg -> true
                    else -> surface.foldsOffset(along).also { folded ->
                        if (folded) bounds.minFoldNeg = along else bounds.maxSafeNeg = along
                    }
                }
            }
        }
    }
    override fun distanceOf(face: Face): Double = distances(face)

    /**
     * The B-spline edges carried along a face ([carried]), each with the face and how far: a move asks one each time it
     * places a corner at either end of it and again for the edge itself, about a dozen times a move of a file's face
     * whose curved neighbours are carried with it, each a nearest point searched for at every one of hundreds of points.
     */
    private val carriedCurves = LinkedHashMap<Carrying, BSplineCurve?>()

    /**
     * A curve carried along a surface, the way it faces, so far: the same curve and surface, not ones alike, for each
     * holds what its searches last found. Faces made anew for each try of a move stand on the same surfaces.
     */
    private class Carrying(val curve: BSplineCurve, val surface: Surface, val forward: Boolean, val distance: Double) {
        override fun equals(other: Any?): Boolean = other is Carrying && other.curve === curve && other.surface === surface &&
            other.forward == forward && other.distance.equals(distance)

        override fun hashCode(): Int = ((curve.points.size * HASH + surface::class.hashCode()) * HASH + forward.hashCode()) * HASH +
            distance.hashCode()
    }

    /** The radius [face]'s surface has once moved, where it has one that the move takes towards nothing. */
    private fun radiusOf(face: Face): Double? {
        val along = distances(face) * if (face.forward) 1.0 else -1.0
        return when (val surface = face.surface) {
            is Cylinder -> surface.radius + along
            is Sphere -> surface.radius + along
            is Torus -> surface.minor + along
            is Pipe -> surface.radius + along
            else -> null
        }
    }

    /** A curved face closes up where the move takes its radius to nothing or past it. */
    override fun closesUp(face: Face): Boolean = closing && shut(face)

    private fun shut(face: Face): Boolean = radiusOf(face)?.let { it <= tolerance.linear } ?: false

    /** Whether [surface] has an offset of its kind whatever its size: a plane, a cone, a B-spline or a B-spline's offset. */
    private fun offsetsAlong(surface: Surface): Boolean = when (surface) {
        is Plane, is Cone, is BSplineSurface, is OffsetSurface -> true
        else -> false
    }

    /** A face written as a B-spline, or its offset, folds over itself where the move takes it in past the radius it bends at. */
    private fun folds(face: Face, surface: Surface): Boolean {
        val along = distances(face) * if (face.forward) 1.0 else -1.0
        return when (surface) {
            is BSplineSurface -> foldCache.folds(surface, along)
            is OffsetSurface -> foldCache.folds(surface.base, surface.distance + along)
            else -> false
        }
    }

    /**
     * [face]'s surface moved by its distance along its outward normal, which is its natural normal or that turned round.
     * A face moved by nothing keeps its surface, of whatever kind.
     */
    override fun surfaceOf(face: Face): Surface {
        if (distances(face) == 0.0) return face.surface
        val surface = rim?.wall(face) ?: (face.surface as? Ruled)?.let { face.ruledAsSpline(it, tolerance) } ?: face.surface
        if (!offsetsAlong(surface) && radiusOf(face) == null) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "offsetting a ${surface::class.simpleName} face (a chamfer across a curved edge) is not built yet",
                faces = listOf(face.name),
            )
        }
        if (shut(face) || folds(face, surface)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                FOLDS,
                faces = listOf(face.name),
            )
        }
        return surface.offset(distances(face) * if (face.forward) 1.0 else -1.0)
    }

    /**
     * A corner of a ruled face and one beside it that it runs smoothly into along a ruling, as an eased chamfer's band
     * and the flat chamfer it eases from: the ruling moves along their shared normal, and the corner lies where the
     * third face's offset crosses it. The ruled face moves onto an offset drawn over a B-spline's parameters, along
     * which steps towards the corner crawl and stop beside it. Null where no two of [faces] meet so at [p].
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        if (faces.size != CORNER) return null
        val ruled = faces.firstOrNull { it.surface is Ruled } ?: return null
        val surface = ruled.surface as Ruled
        val uv = surface.parameters(p)
        val normal = ruled.normalAt(p)
        val distance = distances(ruled)
        // Half a ruling in from the corner, the ruling still lies on the face beside it.
        val inward = surface.point(Vec2(uv.x, if (uv.y < HALF) uv.y + HALF else uv.y - HALF))
        val beside = faces.firstOrNull { other ->
            other !== ruled && other.normalAt(p).distanceTo(normal) <= SMOOTH_NORMALS &&
                abs(distances(other) - distance) <= tolerance.linear && abs(other.surface.signedDistance(inward)) <= tolerance.linear
        } ?: return null
        val third = faces.single { it !== ruled && it !== beside }
        val carried = p + normal * distance
        return crossingOn(Line(carried, (inward - p).normalized()), surfaceOf(third), carried, CROSSING_STEPS)
    }

    /**
     * A smooth edge's curve moved [distance] along the faces' shared [normal]: a line along it, a circle along its axis
     * and out from it. Its span is found again between its moved corners, which the faces at its ends may have moved along it.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (abs(distances(a) - distances(b)) > tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                SMOOTH_DIFFERENT,
                listOf(edge.midpoint),
            )
        }
        return carriedAlong(edge, a, b, distances(a))
    }

    /**
     * [edge], along which [a] and [b] meet smoothly, moved [distance] along [a]'s outward normal. A line goes along the
     * normal and a circle along its axis and out from it, as a cylinder's or a cone's normal holds along them; on a
     * file's B-spline face, whose normal may turn along a line or a circle it is written to, only where it holds so to
     * their ends, and else the curve is carried point by point as a B-spline's is. An ellipse along a cylinder, as a
     * smaller fillet leaves over the edge where two fillets meet, goes out from the cylinder's axis with it.
     */
    fun carriedAlong(edge: Edge, a: Face, b: Face, distance: Double): Curve {
        val normal = a.normalAtMiddleOf(edge)
        // Faces that stay keep the curve they touch along; beside a flat face the shared normal is the plane's all along.
        val flat = a.surface is Plane || b.surface is Plane
        val holds = { moved: Curve -> flat || a.surface !is BSplineSurface || follows(moved, edge, a, distance) }
        val moved = if (distance == 0.0) {
            edge.curve
        } else {
            when (val curve = edge.curve) {
                is Line -> Line(curve.origin + normal * distance, curve.direction).takeIf(holds)
                is Circle -> {
                    // Where the normal was taken: it turns with the circle, by the same share along and out all round.
                    val radial = (edge.midpoint - curve.frame.origin).normalized()
                    val (axial, outward) = (normal dot curve.frame.z) to (normal dot radial)
                    // On a file's B-spline face it is carried point by point instead, below.
                    val turns = (normal - curve.frame.z * axial - radial * outward).length > SMOOTH_NORMALS
                    if (turns && a.surface !is BSplineSurface) {
                        fail(
                            FailureKind.UNSUPPORTED_GEOMETRY,
                            "offsetting a smooth edge that turns off its circle's plane is not built yet",
                        )
                    }
                    Circle(
                        curve.frame.copy(origin = curve.frame.origin + curve.frame.z * (axial * distance)),
                        curve.radius + outward * distance,
                    ).takeIf { !turns && holds(it) }
                }
                else -> when {
                    flat -> curve.transformed(Transform.translation(normal * distance))
                    curve is BSplineCurve -> carried(curve, a, distance)
                    else -> carriedOut(curve, listOf(a, b), distance)
                }
            } ?: edge.curve.takeIf { it !is BSplineCurve && a.surface is BSplineSurface }
                ?.let { carried(it.asCubic(edge.start, edge.end, tolerance.linear * AS_CUBIC), a, distance) }
                ?: fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "offsetting a smooth edge along a ${edge.curve::class.simpleName} is not built yet",
                    listOf(edge.midpoint),
                )
        }
        return moved
    }

    /** [curve] along a cylinder among [faces] moved [distance] out: each point goes straight out from the axis, and an ellipse stays one. */
    private fun carriedOut(curve: Curve, faces: List<Face>, distance: Double): Curve? = faces.firstOrNull { it.surface is Cylinder }
        ?.let { footOf(curve, it.surface.offset(if (it.forward) distance else -distance), tolerance) as? Ellipse }

    /** Whether [moved], [edge]'s curve carried [distance] along [a]'s normal, passes where its ends' points went. */
    private fun follows(moved: Curve, edge: Edge, a: Face, distance: Double): Boolean =
        followsAt(moved, edge, a, distance, edge.start) && followsAt(moved, edge, a, distance, edge.end)

    private fun followsAt(moved: Curve, edge: Edge, a: Face, distance: Double, t: Double): Boolean {
        val p = edge.curve.point(t)
        val went = p + a.normalAt(p) * distance
        return moved.point(moved.parameter(went)).distanceTo(went) <= tolerance.linear
    }

    /**
     * A file's B-spline [curve] along [face] carried [distance] along the face's outward normal, each point as far as
     * that goes there, within the tolerance; null where its control points cannot follow so.
     */
    private fun carried(curve: BSplineCurve, face: Face, distance: Double): BSplineCurve? =
        carriedCurves.remembered(Carrying(curve, face.surface, face.forward, distance).also { MoveWork.edgesAsked++ }) {
            MoveWork.edgesCarried++
            followedOn(curve, face, distance)
        }

    private fun followedOn(curve: BSplineCurve, face: Face, distance: Double): BSplineCurve? {
        // Where a run-on's points jump, as past where the face's surface bends back on itself: no run-on that far follows.
        var jump: Double? = null
        val barred = { piece: BSplineCurve -> jump?.let { it in piece.from..piece.to } == true }
        return curve.carriedRunOn(distance, tolerance) { piece ->
            if (barred(piece)) return@carriedRunOn null
            // A run-on leaves the face as the curve, drawn on past its end, bends off the surface run on past the rim:
            // its points go onto the face's offset, as far off it as the curve's end lay off the face.
            val end = when {
                piece.to <= curve.from -> curve.from
                piece.from >= curve.to -> curve.to
                else -> null
            }
            val offAtEnd = end?.let { face.surface.signedDistance(curve.point(it)) }
            val asked = LinkedHashMap<Double, Vec3>()
            val goes = { t: Double ->
                asked.getOrPut(t) {
                    val p = piece.point(t)
                    val along = face.normalAt(p) * distance
                    if (offAtEnd == null) {
                        along
                    } else {
                        along - face.surface.gradient(p).normalized() * (face.surface.signedDistance(p) - offAtEnd)
                    }
                }
            }
            val spline = face.surface as? BSplineSurface
            if (end != null && spline != null) jump = jumpOf(piece.from, piece.to, tolerance.linear, goes)
            if (barred(piece)) return@carriedRunOn null
            // Where the edge crosses a join of the face's pieces at which its curvature jumps, its offset turns.
            val kinks = spline?.breaksCrossed(piece, piece.from, piece.to, KINK_SAMPLES).orEmpty()
            piece.followed(goes, tolerance.linear, kinks = kinks)
        }
    }

    /**
     * The seam between two pieces of one surface moved alike, as the halves a file writes a hole's wall in, carried with
     * them: where the two touch all along, a corner on the seam is placed by the seam and the face that crosses it.
     */
    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? {
        val at = edge.midpoint
        val alike = a !== b && abs(distances(a) - distances(b)) <= tolerance.linear && (a.normalAt(at) dot b.normalAt(at)) > 0.0
        return when {
            a === b && abs(distances(a)) <= tolerance.linear -> seamCurveOf(edge, a)
            alike && a.surface.coincidesWith(b.surface, tolerance, at) -> tried { smooth(edge, a, b, at, at) }
            else -> rim?.seam(edge, a, b, this) ?: coaxialCircle(edge, a, b)
        }
    }

    /** The full surface boundary iso-curve along a fixed B-spline face's own seam where [edge] lies on it. */
    private fun seamCurveOf(edge: Edge, face: Face): Curve? {
        val bs = face.surface as? BSplineSurface ?: return null
        val vIso = seamIso(bs.degreeV, bs.knotsV, bs.net.first(), bs.weights?.first())
        if (vIso != null && liesOnSeam(vIso, edge)) return vIso
        val uIso = seamIso(bs.degreeU, bs.knotsU, bs.net.map { it.first() }, bs.weights?.map { it.first() })
        return uIso?.takeIf { liesOnSeam(it, edge) }
    }

    private fun liesOnSeam(iso: BSplineCurve, edge: Edge): Boolean =
        onIso(iso, edge.startVertex.position) && onIso(iso, edge.midpoint) && onIso(iso, edge.endVertex.position)

    private fun onIso(iso: BSplineCurve, pt: Vec3): Boolean = iso.point(iso.parameter(pt)).distanceTo(pt) <= tolerance.linear

    private fun seamIso(degree: Int, knots: List<Double>, points: List<Vec3>, weights: List<Double>?): BSplineCurve? =
        if (points.any { it.distanceTo(points.first()) > tolerance.linear }) BSplineCurve(degree, knots, points, weights) else null

    /** The coaxial circle where a moved flat face meets a fixed axially symmetric B-spline face along [edge]. */
    private fun coaxialCircle(edge: Edge, a: Face, b: Face): Circle? {
        val circle = edge.curve as? Circle ?: return null
        val (planeFace, bsFace) = when {
            a.surface is Plane && b.surface is BSplineSurface -> a to b
            b.surface is Plane && a.surface is BSplineSurface -> b to a
            else -> return null
        }
        val dist = distances(planeFace)
        val plane = planeFace.surface as Plane
        val bs = bsFace.surface as BSplineSurface
        val normal = planeFace.normalAt(plane.frame.origin)
        val axial = abs(dist) > tolerance.linear &&
            abs(distances(bsFace)) <= tolerance.linear &&
            (circle.frame.z cross normal).length <= tolerance.angular
        val radial = (edge.midpoint - circle.frame.origin).let { it - normal * (it dot normal) }.takeIf {
            axial && it.length > tolerance.linear
        }?.normalized()
        val newOrigin = circle.frame.origin + normal * dist
        return radial?.let { refinedRadius(bs, newOrigin, it, circle.radius) }?.let { radius ->
            Circle(circle.frame.copy(origin = newOrigin), radius).takeIf { moved ->
                (0..EDGE_SAMPLES).all { k ->
                    val t = edge.start + (edge.end - edge.start) * k / EDGE_SAMPLES
                    abs(bs.signedDistance(moved.point(t))) <= tolerance.linear
                }
            }
        }
    }

    private fun refinedRadius(bs: BSplineSurface, origin: Vec3, radial: Vec3, start: Double): Double? {
        var r = start
        repeat(CROSSING_STEPS) {
            val pt = origin + radial * r
            val sd = bs.signedDistance(pt)
            if (abs(sd) <= tolerance.linear * FITTED) return r.takeIf { it > tolerance.linear }
            val grad = bs.gradient(pt)
            val slope = if (grad.length > tolerance.linear) (grad / grad.length) dot radial else 0.0
            if (abs(slope) <= tolerance.angular) return null
            r -= sd / slope
        }
        return r.takeIf { it > tolerance.linear && abs(bs.signedDistance(origin + radial * it)) <= tolerance.linear }
    }

    internal companion object {
        /** Points along an edge an offset is gauged at. */
        const val EDGE_SAMPLES = 8
        const val REACH = 0.1

        const val FITTED = 0.01
        const val ACROSS = 1.0
        const val CORNER = 3
        const val HALF = 0.5
        const val HASH = 31
        const val CROSSING_STEPS = 12
        const val FOLDS = "a move of one face that closes a curved face up or folds it over itself, " +
            "as one moved in by its radius or more, is not built yet"
        const val SMOOTH_DIFFERENT = "faces that meet smoothly moved by different distances are not built yet"
    }
}

/** How far past its ends, in the distance moved, an edge carried along a face is run on ([OffsetMove.carriedAlong]). */
internal const val CARRIED_RUN_ON = 8.0

/**
 * This curve carried by [follow], a move of [distance], and run on past each end, its run-on carried too: its corners
 * may slide past its ends, along it, where a face beside crosses it at a slant. Each run-on is carried apart, as the
 * face's surface there is known only so far, and joined on where the curve ends; where it does not follow so far, as
 * past where the face's own surface runs on, it is run on less. A closed curve has no ends and is carried whole, as is
 * a rational one, which is joined to nothing. Null where the curve itself cannot be carried.
 */
internal fun BSplineCurve.carriedRunOn(distance: Double, tolerance: Tolerance, follow: (BSplineCurve) -> BSplineCurve?): BSplineCurve? {
    val along = follow(this) ?: return null
    if (weights != null || closes(tolerance)) return along
    val runOn = { end: Double, way: Double ->
        derivative(end).length.takeIf { it > 0.0 }?.let { speed ->
            generateSequence(abs(distance) * CARRIED_RUN_ON) { it / 2 }.take(RUN_ON_TRIES).firstNotNullOfOrNull { reach ->
                val past = end + way * reach / speed
                follow(extendedTo(past).let { if (way < 0.0) it.between(past, end) else it.between(end, past) })
            }
        }
    }
    return joinedEnds(runOn(from, -1.0), along, runOn(to, 1.0))
}

/**
 * How near a line, circle or other curve that is not a B-spline its cubic is drawn to be carried, as a share of the
 * resolution: next to nothing of what the fits of the faces beside it and of the curve carried are each given.
 */
internal const val AS_CUBIC = 1e-2

/** How many points along an edge carried along a face are read for where it crosses a join of the face's pieces. */
private const val KINK_SAMPLES = 48

/** How many times a carried edge's run-on is halved before it is run on not at all. */
private const val RUN_ON_TRIES = 4

/** Whether this curve ends where it starts, as a seam round a bottle's wall: it has no ends to run on past. */
private fun BSplineCurve.closes(tolerance: Tolerance): Boolean = point(from).distanceTo(point(to)) <= tolerance.linear

/**
 * Points of [curve] run on past each of its ends, [count] each way, as far as an edge on it carried [distance] along a
 * face is run on ([CARRIED_RUN_ON]); none where it is no B-spline, which runs on so. Given the face's surface [onto],
 * each point is put back as far off it as the curve's end lay, as the edge carried runs on onto the face's offset
 * ([OffsetMove.carriedAlong]): the curve drawn on past its end bends off the surface run on straight past the rim.
 */
internal fun runOnPoints(curve: Curve, distance: Double, count: Int, onto: Surface? = null): List<Vec3> {
    if (curve !is BSplineCurve || curve.weights != null || curve.closes(Tolerance.DEFAULT)) return emptyList()
    return listOf(curve.from to -1.0, curve.to to 1.0).flatMap { (end, way) ->
        val speed = curve.derivative(end).length
        if (speed <= 0.0) return@flatMap emptyList()
        val past = end + way * abs(distance) * CARRIED_RUN_ON / speed
        val longer = curve.extendedTo(past)
        val offAtEnd = onto?.signedDistance(curve.point(end))
        (1..count).map { longer.point(end + (past - end) * it / count) }.map { p ->
            if (onto == null || offAtEnd == null) p else p - onto.gradient(p).normalized() * (onto.signedDistance(p) - offAtEnd)
        }
    }
}
