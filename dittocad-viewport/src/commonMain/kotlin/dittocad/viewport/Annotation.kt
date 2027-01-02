package dittocad.viewport

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import dittocad.numbers.Notation
import kotlin.math.round

/** A size the viewport draws on the selection, at the geometry it measures. */
sealed interface Annotation {
    val text: String

    /**
     * The distance from [from] to [to]. With [away] it is drawn beside them, on the side [away] points to, with
     * extension lines back to the geometry; without, it is drawn on them, as a diameter across its circle. [normal],
     * where a face of a part is set off in, is that face's normal out of the part: seen nearly edge-on, where [away]
     * no longer shows, the size is set off to the side [normal] points to, off the part. With a [label], where it was
     * dragged to, its text stands there and its line passes through it.
     */
    data class Span(
        val from: Vec3,
        val to: Vec3,
        val away: Vec3?,
        override val text: String,
        val normal: Vec3? = null,
        val label: Vec3? = null,
    ) : Annotation

    /**
     * An arc's radius: an arrow from its [centre] to the arc at [to]; with a [label], its text there, the arrow towards it.
     * The radius of a whole circle has its circle's axis, [round]: drawn, it runs to the side of the circle square to the
     * view, so it shows its length from wherever the circle is seen.
     */
    data class Radius(
        val centre: Vec3,
        val to: Vec3,
        override val text: String,
        val label: Vec3? = null,
        val round: Vec3? = null,
        val onArc: Boolean = false,
    ) : Annotation

    /**
     * A size with no line to draw, as a face's area, written at [at]; on a face, [along] the face's longest straight
     * edge in a plane whose [normal] it has, so it can be written along the face as it is seen. One [beside] its point,
     * as a vertex's place, is written just above and to the right of it, leaving the point itself in view. One [fixed]
     * stands where it is put, where another would make way for a handle there.
     */
    data class Note(
        val at: Vec3,
        override val text: String,
        val along: Vec3? = null,
        val normal: Vec3? = null,
        val beside: Boolean = false,
        val fixed: Boolean = false,
    ) : Annotation

    /**
     * The angle at [vertex] from the unit direction [from] round to the unit direction [to], drawn as an arc of
     * [radius] between them with an arrow at each end; its text at [label] where it was dragged there. One turning
     * [about] a unit axis goes round it the right-handed way, so it may pass half a turn and be a whole one, where [to]
     * is [from]; one with none goes the shorter way.
     */
    data class Angle(
        val vertex: Vec3,
        val from: Vec3,
        val to: Vec3,
        val radius: Double,
        override val text: String,
        val label: Vec3? = null,
        val about: Vec3? = null,
    ) : Annotation {
        /** How far round it goes, in radians. */
        val turn: Double
            get() = about?.let { axis ->
                kotlin.math.atan2((from cross to) dot axis, from dot to).let { if (it <= 0.0) it + 2 * kotlin.math.PI else it }
            } ?: kotlin.math.acos((from dot to).coerceIn(-1.0, 1.0))

        /** The point [share] of the way round the arc, from [from] to [to]. */
        fun at(share: Double): Vec3 {
            val round = turn * share
            val across = about?.let { it cross from } ?: (to - from * (from dot to)).let { if (it.length == 0.0) it else it.normalized() }
            return vertex + (from * kotlin.math.cos(round) + across * kotlin.math.sin(round)) * radius
        }
    }
}

/**
 * The sizes selecting [key] shows, seen along [view] and written in [notation]: each straight edge's length beside it,
 * each circle's and each arc's radius, a circle's square to the view, a sphere's radius, and a planar face's area in its
 * middle. Each is worked out where the face's solid stands and drawn where [key] is.
 */
fun annotate(key: FaceKey, view: Vec3, tolerance: Tolerance = Tolerance.DEFAULT, notation: Notation = Notation.DEFAULT): List<Annotation> {
    val face = key.face
    val own = key.standingAlong(view)
    val edges = face.edges.mapNotNull { edge -> edgeSize(face, edge, own, tolerance, notation) }
    val surface = when (val shape = face.surface) {
        is Plane -> Annotation.Note(
            middleOf(face),
            notation.area(MassProperties.of(Body(listOf(face))).area),
            longestStraight(face) ?: shape.frame.x,
            shape.frame.z,
        )
        is Sphere -> across(shape.frame.origin, shape.frame.z, shape.radius, own, notation)
        // A cylinder bounded by circles shows its radius on them; one bounded otherwise shows it at an edge.
        is Cylinder -> shape.takeIf { face.edges.none { it.curve is Circle } }
            ?.let { across(face.edges.first().midpoint, it.frame.z, it.radius, own, notation) }
        else -> null
    }
    return (edges + listOfNotNull(surface)).map { it.drawnWith(key) }.distinctSizes(view)
}

/**
 * One of each size: of equal lengths that run the same way, as a block's parallel edges or a hole's two rims, the
 * one nearest the viewer.
 */
private fun List<Annotation>.distinctSizes(view: Vec3): List<Annotation> =
    groupBy { it.text to it.direction()?.let(::canonical) }.flatMap { (key, same) ->
        if (key.second == null) same else listOf(same.minBy { it.middle() dot view })
    }

/** Which way a size runs, if it has a line: along a length, or from a centre out to its arc. */
private fun Annotation.direction(): Vec3? = when (this) {
    is Annotation.Span -> to - from
    is Annotation.Radius -> to - centre
    is Annotation.Note, is Annotation.Angle -> null
}

private fun Annotation.middle(): Vec3 = when (this) {
    is Annotation.Span -> (from + to) / 2.0
    is Annotation.Radius -> to
    is Annotation.Note -> at
    is Annotation.Angle -> at(HALF_WAY)
}

/** A direction as a key that is the same both ways along it: unit length, rounded, the first non-zero part positive. */
private fun canonical(direction: Vec3): List<Long> {
    val unit = direction.normalized()
    val parts = listOf(unit.x, unit.y, unit.z).map { round(it * KEY_SCALE).toLong() }
    val sign = if ((parts.firstOrNull { it != 0L } ?: 0L) < 0) -1 else 1
    return parts.map { it * sign }
}

/** The clearance between two bodies' nearest points, measured on their display meshes and labelled as such. */
fun clearance(distance: Double, from: Vec3, to: Vec3, meshTolerance: Double, notation: Notation = Notation.DEFAULT): Annotation =
    Annotation.Span(from, to, away = null, "${notation.length(distance)} ± ${notation.length(meshTolerance)}")

private fun edgeSize(face: Face, edge: Edge, view: Vec3, tolerance: Tolerance, notation: Notation): Annotation? {
    val (start, end) = edge.startVertex.position to edge.endVertex.position
    return when (val curve = edge.curve) {
        is Line -> Annotation.Span(
            start,
            end,
            outward(face, edge, tolerance),
            notation.length(start.distanceTo(end)),
            normal = face.normalAt(edge.midpoint).takeIf { face.surface is Plane },
        )
        is Circle -> if (edge.isClosed) {
            across(curve.frame.origin, curve.frame.z, curve.radius, view, notation)
        } else {
            Annotation.Radius(curve.frame.origin, edge.midpoint, "R ${notation.length(curve.radius)}")
        }
        else -> null
    }
}

/**
 * A round thing's radius from [centre], square to [axis] and drawn square to the view where it can be: a circle, a
 * cylinder and a sphere are sized by their radius, as an arc is and as their features are made, never by a diameter
 * (report 485).
 */
private fun across(centre: Vec3, axis: Vec3, radius: Double, view: Vec3, notation: Notation): Annotation {
    val sideways = (axis cross view).takeIf { it.length > SIDEWAYS_MIN } ?: axis.anyPerpendicular()
    return Annotation.Radius(centre, centre + sideways.normalized() * radius, "R ${notation.length(radius)}")
}

/** The direction from [edge] away from [face]: across the face's plane, or off a curved face along its normal. */
private fun outward(face: Face, edge: Edge, tolerance: Tolerance): Vec3 {
    val middle = edge.midpoint
    val normal = face.normalAt(middle)
    if (face.surface !is Plane) return normal
    val across = ((edge.endVertex.position - edge.startVertex.position) cross normal).normalized()
    val step = edge.startVertex.position.distanceTo(edge.endVertex.position) * PROBE
    return if (face.locate(middle - across * step, tolerance) == Containment.OUTSIDE) -across else across
}

/** The middle of [face]'s outer boundary, where a fact about the whole face is written. */
private fun middleOf(face: Face): Vec3 {
    val points = face.loops.first().coedges.map { it.edge.midpoint }
    return points.reduce(Vec3::plus) / points.size.toDouble()
}

private const val SIDEWAYS_MIN = 1e-9
private const val PROBE = 1e-3
private const val KEY_SCALE = 1e6

/** The direction of [face]'s longest straight edge, or null where it has none. */
private fun longestStraight(face: Face): Vec3? = face.edges.filter { it.curve is Line }
    .maxByOrNull { it.startVertex.position.distanceTo(it.endVertex.position) }
    ?.let { (it.endVertex.position - it.startVertex.position).normalized() }

// The middle of an arc, as a share of the way round it.
private const val HALF_WAY = 0.5

/**
 * This size, worked out where a placed volume stands, drawn where [placement] carries the volume ([SceneBody.placement]):
 * its points and directions carried, its text as it is; itself where [placement] is null.
 */
fun Annotation.placedBy(placement: Transform?): Annotation {
    val move = placement ?: return this
    return when (this) {
        is Annotation.Span -> copy(
            from = move.point(from),
            to = move.point(to),
            away = away?.let(move::direction),
            normal = normal?.let(move::direction),
            label = label?.let(move::point),
        )
        is Annotation.Radius -> copy(
            centre = move.point(centre),
            to = move.point(to),
            label = label?.let(move::point),
            round = round?.let(move::direction),
        )
        is Annotation.Note -> copy(at = move.point(at), along = along?.let(move::direction), normal = normal?.let(move::direction))
        is Annotation.Angle -> copy(
            vertex = move.point(vertex),
            from = move.direction(from),
            to = move.direction(to),
            label = label?.let(move::point),
            about = about?.let(move::direction),
        )
    }
}
