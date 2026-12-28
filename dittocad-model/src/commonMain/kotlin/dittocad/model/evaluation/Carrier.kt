package dittocad.model.evaluation

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPointId
import kotlin.math.abs

/*
 * Places named by construction and by other places (Model: links, one link mechanism): where each stands, and the way
 * each faces, as what it is named by stands among a run's bodies and construction geometry.
 */

/** What a place is, as a link reads it: a point; a line through a point along a way; a plane through a point, square to a way. */
internal sealed interface Carrier {
    val at: Vec3

    data class Point(override val at: Vec3) : Carrier

    data class Through(override val at: Vec3, val way: Vec3) : Carrier

    data class Flat(override val at: Vec3, val normal: Vec3) : Carrier
}

/** The way [this] faces, a line's way or a plane's normal; null for a point. */
internal val Carrier.way: Vec3? get() = when (this) {
    is Carrier.Point -> null
    is Carrier.Through -> way
    is Carrier.Flat -> normal
}

/** Where each sketch's points are as it is solved and placed: the point [point] of sketch [sketch], null where it is not there. */
fun interface SketchPoints {
    fun at(sketch: FeatureId, point: SketchPointId): Vec3?

    companion object {
        /** No sketch is read: a place a sketch names is not there. */
        val NONE = SketchPoints { _, _ -> null }

        /** The points of [sketches], each where it solved: a flat one on its sketch's plane, a free one off it at its height. */
        fun of(sketches: Map<FeatureId, SolvedSketch>) = SketchPoints { sketch, point ->
            sketches[sketch]?.let { solved -> solved.geometry.at(point)?.let(solved.frame::toWorld) }
        }
    }
}

/**
 * The way [this] place faces among [bodies], construction geometry [datums] and sketches' [points]; null for a point, or
 * while it is not there.
 */
fun Anchor.facingWay(bodies: Map<BodyId, Body>, datums: Map<FeatureId, DatumGeometry>, points: SketchPoints = SketchPoints.NONE): Vec3? =
    carrier(bodies, datums, points)?.way

/**
 * What [this] place is among [bodies] and construction geometry [datums]: a construction plane, line or point as it
 * stands; a flat face as its plane, a round face, or a round edge's centre, as its axis; a straight edge as its line; the
 * place between two others along the way from the first to the second; where lines and planes meet; the way square to two.
 * Null while what it is named by is not there, or does not meet.
 */
internal fun Anchor.carrier(
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry>,
    points: SketchPoints = SketchPoints.NONE,
): Carrier? = when (this) {
    is Anchor.Construction -> when (val geometry = datums[feature]) {
        is DatumGeometry.Plane -> Carrier.Flat(geometry.frame.origin, geometry.frame.z)
        is DatumGeometry.Line -> Carrier.Through(geometry.origin, geometry.direction)
        is DatumGeometry.Point -> Carrier.Point(geometry.at)
        null -> null
    }
    is Anchor.Sketched -> points.at(sketch, point)?.let(Carrier::Point)
    // Between two places at one spot no way runs: not there, as a link to it then says, rather than stopping all else.
    is Anchor.Between -> ends.mapNotNull {
        it.point(bodies, datums, points)
    }.takeIf { it.size == ends.size && it.size >= 2 }?.takeIf { (a, b) -> (b - a).length > 0.0 }?.let { (a, b) ->
        Carrier.Through(a + (b - a) * share, (b - a).normalized())
    }
    is Anchor.Centroid -> centroidOf(this, bodies)?.let(Carrier::Point)
    is Anchor.Meeting -> meetingOf(places.map { it.carrier(bodies, datums, points) ?: return null })
    is Anchor.Square -> places.take(SQUARE_TO).map { it.carrier(bodies, datums, points) ?: return null }.takeIf { it.size == SQUARE_TO }
        ?.let { (first, second) -> squareTo(first, second) }
    is Anchor.Halfway -> places.take(2).map { it.carrier(bodies, datums, points) ?: return null }.takeIf { it.size == 2 }
        ?.let { (first, second) -> halfway(first, second, opposed) }
    is Anchor.Turned -> about.carrier(bodies, datums, points)?.let { line ->
        from.carrier(bodies, datums, points)?.let { squareAbout(it, line) }
    }
    // A place on a placed volume is read where its solid stands, and only what is found carried out.
    else -> standing(bodies).let { standing ->
        if (standing == null) faceCarrier(this, bodies) else faceCarrier(standing.anchor, standing.solids)?.carried(standing.own)
    }
}

/** The way square to the ways of [first] and [second], through the first; null where either has none or they are parallel. */
private fun squareTo(first: Carrier, second: Carrier): Carrier? {
    val across = (first.way ?: return null) cross (second.way ?: return null)
    return if (across.length <= PARALLEL) null else Carrier.Through(first.at, across.normalized())
}

/**
 * The plane whose every point is as far from the plane [first] as from [second], their ways taken [opposed] or alike,
 * through its point nearest the middle of the two; null where either faces no way, or their ways so taken cancel out.
 */
private fun halfway(first: Carrier, second: Carrier, opposed: Boolean): Carrier? {
    val one = first.way?.normalized() ?: return null
    val other = second.way?.normalized()?.let { if (opposed) -it else it } ?: return null
    val way = one + other
    if (way.length <= PARALLEL) return null
    val middle = (first.at + second.at) * HALF
    val off = ((one dot (first.at - middle)) + (other dot (second.at - middle))) / way.length
    return way.normalized().let { Carrier.Flat(middle + it * off, it) }
}

/** The way of [from] taken square to the way of [line], through the line; null where either has none or they are parallel. */
private fun squareAbout(from: Carrier, line: Carrier): Carrier? {
    val axis = line.way?.normalized() ?: return null
    val way = from.way ?: return null
    val square = way - axis * (way dot axis)
    return if (square.length <= PARALLEL) null else Carrier.Through(line.at, square.normalized())
}

/**
 * A place on the faces of volumes, or on a principal plane, as a link reads it: [Anchor.point] alone, with the way its
 * face, edge or plane runs where it has one.
 */
private fun faceCarrier(anchor: Anchor, bodies: Map<BodyId, Body>): Carrier? {
    val at = anchor.point(bodies) ?: return null
    return when (anchor) {
        is Anchor.OnFace -> anchor.face.faces(bodies).firstOrNull()?.let { carrierOn(it, at) }
        // Along the edge where the place is on it, a curved one's tangent there: what stands square to it faces so (CON-05).
        is Anchor.OnEdge -> edgesOf(anchor.faces, bodies).minByOrNull { it.distanceTo(at) }?.let { edge ->
            edge.curve.derivative(edge.start + (edge.end - edge.start) * anchor.along).takeIf { it.length > 0.0 }
                ?.let { Carrier.Through(at, it.normalized()) }
        }
        is Anchor.Centre -> edgesOf(anchor.faces, bodies).mapNotNull { it.curve as? Circle }.minByOrNull { (it.frame.origin - at).length }
            ?.let { Carrier.Through(at, it.frame.z.normalized()) }
        is Anchor.OnPlane -> Carrier.Flat(at, frameOn(anchor.plane, at).z.normalized())
        else -> null
    } ?: Carrier.Point(at)
}

/** [face]'s plane through [at] where it is flat; the axis of a round one. */
private fun carrierOn(face: Face, at: Vec3): Carrier? = if (face.surface is Plane) {
    Carrier.Flat(at, face.normalAt(middleOf(face)).normalized())
} else {
    axisOf(face)?.let { Carrier.Through(it.origin, it.direction.normalized()) }
}

/** The centroid of [centroid]'s faces taken together, by area, each in all its pieces; null where one is not there or they bound none. */
private fun centroidOf(centroid: Anchor.Centroid, bodies: Map<BodyId, Body>): Vec3? = centroidStanding(centroid.of, bodies)

/**
 * Where [carriers] meet: two lines that cross, at their crossing; a line and a plane, where it passes through; three
 * planes, at their corner; two planes, along the line they meet on, through the point of it nearest the first's. Null
 * where they do not meet so.
 */
private fun meetingOf(carriers: List<Carrier>): Carrier? {
    val flats = carriers.filterIsInstance<Carrier.Flat>()
    val lines = carriers.filterIsInstance<Carrier.Through>()
    return when {
        carriers.size == 2 && lines.size == 2 -> crossing(lines[0], lines[1])?.let(Carrier::Point)
        carriers.size == 2 && lines.size == 1 && flats.size == 1 -> passing(lines[0], flats[0])?.let(Carrier::Point)
        carriers.size == 2 && flats.size == 2 -> {
            val way = flats[0].normal cross flats[1].normal
            if (way.length <= PARALLEL) {
                null
            } else {
                planesMeet(flats.map { it.normal to (it.normal dot it.at) } + (way to (way dot flats[0].at)))
                    ?.let { Carrier.Through(it, way.normalized()) }
            }
        }
        carriers.size == CORNER && flats.size == CORNER -> planesMeet(flats.map { it.normal to (it.normal dot it.at) })?.let(Carrier::Point)
        else -> null
    }
}

/** Where lines [a] and [b] cross; null where they are parallel or pass apart. */
private fun crossing(a: Carrier.Through, b: Carrier.Through): Vec3? {
    val across = a.way cross b.way
    if (across.length <= PARALLEL) return null
    val gap = b.at - a.at
    val s = ((gap cross b.way) dot across) / (across dot across)
    val t = ((gap cross a.way) dot across) / (across dot across)
    val (on, other) = (a.at + a.way * s) to (b.at + b.way * t)
    return if ((on - other).length <= ON) (on + other) * HALF else null
}

/** Where [line] passes through [flat]; null where it runs along it. */
private fun passing(line: Carrier.Through, flat: Carrier.Flat): Vec3? {
    val towards = line.way dot flat.normal
    if (abs(towards) <= PARALLEL) return null
    return line.at + line.way * (((flat.at - line.at) dot flat.normal) / towards)
}

/** The point on the three planes, each a normal and its distance from zero along it; null where they meet along a line. */
private fun planesMeet(planes: List<Pair<Vec3, Double>>): Vec3? {
    val (a, b, c) = planes
    val across = a.first dot (b.first cross c.first)
    if (abs(across) < PARALLEL) return null
    return ((b.first cross c.first) * a.second + (c.first cross a.first) * b.second + (a.first cross b.first) * c.second) / across
}

/** The edges the faces [links] find part, each between a face of one and a face of the other. */
internal fun edgesOf(links: List<FaceLink>, bodies: Map<BodyId, Body>): List<Edge> {
    val (first, second) = links.map { link -> link.faces(bodies).flatMap(Face::edges).toSet() }
    return (first intersect second).toList()
}

// A way square to two, from the first two places named; halfway.
private const val SQUARE_TO = 2
private const val HALF = 0.5

// Planes that meet at a point: three.
private const val CORNER = 3

// Two ways whose cross product is shorter than this are taken as parallel.
private const val PARALLEL = 1e-9

// How near two lines pass to cross: the kernel's own resolution.
private val ON = Tolerance.DEFAULT.linear
