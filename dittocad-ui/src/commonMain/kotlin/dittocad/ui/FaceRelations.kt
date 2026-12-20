// It works out sizes where the first pick's solid stands and draws them where the pick is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.SketchFeature
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Nearest
import dittocad.viewport.Scene
import dittocad.viewport.drawnAt
import dittocad.viewport.nearestOf
import dittocad.viewport.standingAt
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin

/** How two picked faces' surfaces stand to each other, where they stand in one of these ways. */
enum class Arrangement(private val wordSaid: () -> String) {
    COPLANAR({ Language.spoken.coplanar() }),
    PARALLEL({ Language.spoken.parallel() }),
    PERPENDICULAR({ Language.spoken.perpendicular() }),
    COAXIAL({ Language.spoken.coaxial() }),
    CONCENTRIC({ Language.spoken.concentric() }),
    ;

    /** The words, in the language spoken now. */
    val word: String get() = wordSaid()
}

/** What a relation between picked faces measures, most telling first: the order they are listed and drawn in. */
enum class RelationKind(private val labelSaid: () -> String) {
    ARRANGEMENT({ Language.spoken.relation() }),
    MIN_DISTANCE({ Language.spoken.minDistance() }),
    ANGLE({ Language.spoken.angle() }),
    BETWEEN_PLANES({ Language.spoken.betweenPlanes() }),
    BETWEEN_AXES({ Language.spoken.betweenAxes() }),
    AXIS_TO_PLANE({ Language.spoken.axisToPlane() }),
    BETWEEN_CENTRES({ Language.spoken.betweenCentres() }),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()
}

/**
 * One thing that relates picked faces: its value written out, and, where it is drawn on the model, how; where moving one
 * of the faces sets it, that face's [move].
 */
data class Relation(val kind: RelationKind, val text: String, val drawn: Annotation? = null, val move: SpanMove? = null)

/**
 * A distance one face's move along its normal sets: moving [face] out by a length at [at] makes the distance that
 * length times [rate] longer, a flat face's move or a round face's growth along the distance's own line.
 */
data class SpanMove(val face: FaceKey, val at: Vec3, val rate: Double)

/** Whether [spanMove] can move [face]: a plane's, a cylinder's or a sphere's. */
internal fun movesBySpan(face: FaceKey): Boolean = face.face.surface.let { it is Plane || it is Cylinder || it is Sphere }

/**
 * The move of [face] at [at], the end of a distance that runs from [from] to it, where the face's normal there runs
 * along the distance and moving the face moves that end along it: a plane's, a cylinder's or a sphere's.
 */
internal fun spanMove(face: FaceKey, from: Vec3, at: Vec3): SpanMove? = spanMove(face, from, at, face.face::normalAt) { it }

/**
 * [spanMove] with [from] and [at] where [face]'s key is drawn, its normal read there: the move's end kept where the face's
 * solid stands, where the face is moved.
 */
private fun drawnSpanMove(face: FaceKey, from: Vec3, at: Vec3): SpanMove? = spanMove(face, from, at, face::normalAt, face::standingAt)

private fun spanMove(face: FaceKey, from: Vec3, at: Vec3, normalAt: (Vec3) -> Vec3, inPart: (Vec3) -> Vec3): SpanMove? {
    if (!movesBySpan(face)) return null
    val along = (at - from).takeIf { it.length > Tolerance.DEFAULT.linear }?.normalized() ?: return null
    val rate = normalAt(at) dot along
    return SpanMove(face, inPart(at), rate).takeIf { abs(abs(rate) - 1.0) <= Tolerance.DEFAULT.angular }
}

/**
 * What relates faces [a] and [b], most telling first, written in [notation]: how their surfaces stand (parallel,
 * coaxial and so on); the least distance between the faces themselves, from [nearest]; the angle between their planes
 * or axes; and the distance between their planes, axes or centres, where those are parallel or apart. A distance the
 * least distance already gives is left out, and so is the least distance where one of those gives it. Each face is read
 * where its key is drawn.
 */
fun relationsOf(a: FaceKey, b: FaceKey, nearest: Nearest?, notation: Notation): List<Relation> {
    val surfaces = surfacesOf(DrawnFace(a), DrawnFace(b), notation)
    val apart = surfaces.firstOrNull { it.kind in DISTANCES }?.drawn as? Annotation.Span
    val least = nearest?.let { found ->
        val text = if (found.exact) {
            notation.length(
                found.distance,
            )
        } else {
            "${notation.length(found.distance)} ± ${notation.length(Session.CHORD_TOLERANCE)}"
        }
        Relation(
            RelationKind.MIN_DISTANCE,
            text,
            Annotation.Span(found.from, found.to, null, text).takeIf {
                found.distance >
                    Tolerance.DEFAULT.linear
            },
            // The face picked last moves, where moving it sets the distance; else the first.
            (drawnSpanMove(b, found.from, found.to) ?: drawnSpanMove(a, found.to, found.from)).takeIf { found.exact },
        )
    }
    // Parallel planes facing each other: the least distance is the distance between them, drawn once.
    val repeated =
        least != null && apart != null && nearest.exact &&
            abs(nearest.distance - apart.from.distanceTo(apart.to)) <= Tolerance.DEFAULT.linear
    return (surfaces + listOfNotNull(least.takeIf { !repeated })).sortedBy { it.kind.ordinal }
}

/** The relations [relationsOf] gives for two picked faces, measured on [scene]'s display meshes and exact geometry. */
fun relationsOf(scene: Scene, faces: List<FaceKey>, notation: Notation): List<Relation> {
    val (a, b) = faces.takeIf { it.size == 2 } ?: return emptyList()
    val (one, other) = scene.asDrawn(a) to scene.asDrawn(b)
    return relationsOf(one, other, LastNearest.of(scene, one, other), notation)
}

/**
 * The least distance last found, for the inspector and the viewport to share as the view redraws: one entry, for the
 * pair of faces on the scene last asked about, replaced by the next. Read and written on the interface thread alone.
 */
private object LastNearest {
    private var last: Pair<Triple<Scene, FaceKey, FaceKey>, Nearest?>? = null

    fun of(scene: Scene, a: FaceKey, b: FaceKey): Nearest? {
        val key = Triple(scene, a, b)
        last?.takeIf { it.first == key }?.let { return it.second }
        val found = scene.meshOf(a)?.let { one ->
            scene.meshOf(b)?.let { other ->
                nearestOf(a, one, b, other, Session.CHORD_TOLERANCE)
            }
        }
        last = key to found
        return found
    }
}

/**
 * How many relations stand on the model at once: the most telling, so that what relates two faces reads at a glance
 * (regression case 372).
 */
const val DRAWN_RELATIONS = 2

/**
 * A picked face where its key is drawn: its plane's, axis's or centre's surface, moved on the spot, and its middle; its
 * volume read through it, never copied.
 */
private class DrawnFace(val key: FaceKey) {
    /** Its surface where drawn, where it is a plane or turns about an axis or a centre; else its own. */
    val surface: Surface = key.analytic ?: key.face.surface

    val middle: Vec3 get() = key.drawnAt(faceMiddle(key))
}

/** What the surfaces of [a] and [b] say of each other, from their planes, axes and centres alone, where they are drawn. */
private fun surfacesOf(a: DrawnFace, b: DrawnFace, notation: Notation): List<Relation> {
    val (one, other) = a.surface to b.surface
    val (axis, otherAxis) = axisOf(one) to axisOf(other)
    return when {
        one is Plane && other is Plane -> planes(a, b, one, other, notation)
        axis != null && otherAxis != null -> axes(axis, otherAxis, notation)
        one is Plane && otherAxis != null -> axisAndPlane(otherAxis, a, one, notation)
        other is Plane && axis != null -> axisAndPlane(axis, b, other, notation)
        else -> centresOf(one, other, notation)
    }
}

/** Two planes: coplanar, or parallel and the distance between them; else the angle between the faces, square or not. */
private fun planes(a: DrawnFace, b: DrawnFace, one: Plane, other: Plane, notation: Notation): List<Relation> {
    val drawn = planesRelation(one, a.middle, other, b.middle, notation)
    if (drawn is Annotation.Span) {
        val apart = drawn.from.distanceTo(drawn.to)
        return if (apart <= Tolerance.DEFAULT.linear) {
            listOf(Relation(RelationKind.ARRANGEMENT, Arrangement.COPLANAR.word))
        } else {
            listOf(
                Relation(RelationKind.ARRANGEMENT, Arrangement.PARALLEL.word),
                Relation(RelationKind.BETWEEN_PLANES, drawn.text, drawn, drawnSpanMove(b.key, drawn.from, drawn.to)),
            )
        }
    }
    val square = abs(one.frame.z dot other.frame.z) <= Tolerance.DEFAULT.angular
    return listOfNotNull(
        Relation(RelationKind.ARRANGEMENT, Arrangement.PERPENDICULAR.word).takeIf { square },
        drawn?.let { Relation(RelationKind.ANGLE, it.text, it) },
    )
}

/** A surface's axis, where it turns about one: a point on it and its unit direction. */
private data class Axis(val origin: Vec3, val direction: Vec3) {
    fun foot(point: Vec3): Vec3 = origin + direction * ((point - origin) dot direction)
}

private fun axisOf(surface: Surface): Axis? = when (surface) {
    is Cylinder -> Axis(surface.frame.origin, surface.frame.z)
    is Cone -> Axis(surface.frame.origin, surface.frame.z)
    is Torus -> Axis(surface.frame.origin, surface.frame.z)
    else -> null
}

/**
 * Two axes: one line, coaxial; parallel, and the distance between them; else the angle between them, square or not,
 * and where they pass each other without meeting, the least distance between them.
 */
private fun axes(one: Axis, other: Axis, notation: Notation): List<Relation> {
    val across = one.direction cross other.direction
    if (across.length <= Tolerance.DEFAULT.angular) {
        val foot = one.foot(other.origin)
        return if (foot.distanceTo(other.origin) <= Tolerance.DEFAULT.linear) {
            listOf(Relation(RelationKind.ARRANGEMENT, Arrangement.COAXIAL.word))
        } else {
            val text = notation.length(foot.distanceTo(other.origin))
            listOf(
                Relation(RelationKind.ARRANGEMENT, Arrangement.PARALLEL.word),
                Relation(RelationKind.BETWEEN_AXES, text, Annotation.Span(foot, other.origin, null, text)),
            )
        }
    }
    val angle = acos(abs(one.direction dot other.direction).coerceIn(0.0, 1.0))
    val skew = abs((other.origin - one.origin) dot across.normalized())
    return listOfNotNull(
        Relation(RelationKind.ARRANGEMENT, Arrangement.PERPENDICULAR.word).takeIf {
            abs(one.direction dot other.direction) <=
                Tolerance.DEFAULT.angular
        },
        Relation(RelationKind.ANGLE, notation.angle(angle)),
        Relation(RelationKind.BETWEEN_AXES, notation.length(skew)).takeIf { skew > Tolerance.DEFAULT.linear },
    )
}

/** An axis and a plane: parallel, and the distance from the axis to the plane; square to it; or the angle between them. */
private fun axisAndPlane(axis: Axis, face: DrawnFace, plane: Plane, notation: Notation): List<Relation> {
    val along = abs(axis.direction dot plane.frame.z)
    return when {
        along <= Tolerance.DEFAULT.angular -> {
            val apart = plane.signedDistance(axis.origin)
            val text = notation.length(abs(apart))
            listOf(
                Relation(RelationKind.ARRANGEMENT, Arrangement.PARALLEL.word),
                (axis.origin - plane.frame.z * apart).let { foot ->
                    Relation(
                        RelationKind.AXIS_TO_PLANE,
                        text,
                        Annotation.Span(axis.origin, foot, null, text),
                        drawnSpanMove(face.key, axis.origin, foot),
                    )
                },
            )
        }
        (axis.direction cross plane.frame.z).length <= Tolerance.DEFAULT.angular -> listOf(
            Relation(RelationKind.ARRANGEMENT, Arrangement.PERPENDICULAR.word),
        )
        else -> listOf(Relation(RelationKind.ANGLE, notation.angle(asin(along.coerceIn(0.0, 1.0)))))
    }
}

/** Two surfaces about centres, as spheres: concentric, or the distance between their centres. */
private fun centresOf(one: Surface, other: Surface, notation: Notation): List<Relation> {
    val (centre, otherCentre) = (centreOf(one) ?: return emptyList()) to (centreOf(other) ?: return emptyList())
    val apart = centre.distanceTo(otherCentre)
    if (apart <= Tolerance.DEFAULT.linear) return listOf(Relation(RelationKind.ARRANGEMENT, Arrangement.CONCENTRIC.word))
    val text = notation.length(apart)
    return listOf(Relation(RelationKind.BETWEEN_CENTRES, text, Annotation.Span(centre, otherCentre, null, text)))
}

private fun centreOf(surface: Surface): Vec3? = when (surface) {
    is Sphere -> surface.frame.origin
    is Torus -> surface.frame.origin
    else -> null
}

private val DISTANCES =
    setOf(RelationKind.BETWEEN_PLANES, RelationKind.BETWEEN_AXES, RelationKind.AXIS_TO_PLANE, RelationKind.BETWEEN_CENTRES)

/**
 * How every one of three or more picked faces stands to the first, where all stand alike: all coplanar, all parallel,
 * all coaxial and so on; null where they differ or stand in none of those ways.
 */
fun sharedArrangement(faces: List<FaceKey>, notation: Notation): Arrangement? {
    val first = faces.firstOrNull()?.let(::DrawnFace) ?: return null
    val each = faces.drop(1).map { other ->
        surfacesOf(first, DrawnFace(other), notation).firstOrNull { it.kind == RelationKind.ARRANGEMENT }?.text
    }
    return each.distinct().singleOrNull()?.let { word -> Arrangement.entries.firstOrNull { it.word == word } }
}

/** A round face's centre and the unit direction of its axis, or a flat round face's normal; a sphere has none. */
data class Round(val centre: Vec3, val axis: Vec3?)

/**
 * Where [face] is round, its centre and axis: a cylinder's or cone's on its axis, level with the middle of its area; a
 * sphere's or torus's own; a flat face bounded by circles of one centre, theirs. Null for any other face.
 */
fun roundOf(face: FaceKey, centroid: (FaceKey) -> Vec3? = { centroidOf(listOf(it)) }): Round? = when (val surface = face.face.surface) {
    is Cylinder, is Cone -> axisOf(surface)?.let { axis -> centroid(face)?.let { Round(axis.foot(it), axis.direction) } }
    is Sphere -> Round(surface.frame.origin, null)
    is Torus -> Round(surface.frame.origin, surface.frame.z)
    is Plane -> face.face.edges.map { it.curve }.takeIf { curves -> curves.isNotEmpty() && curves.all { it is Circle } }
        ?.map {
            (it as Circle).frame.origin
        }?.takeIf { centres -> centres.all { it.distanceTo(centres.first()) <= Tolerance.DEFAULT.linear } }
        ?.let { Round(it.first(), surface.frame.z) }
    else -> null
}

/** The way [face] turns about, where it is round: a cylinder's or cone's axis, or what [roundOf] finds; null for no round face. */
fun roundAxisOf(face: FaceKey): Vec3? = when (val surface = face.face.surface) {
    is Cylinder, is Cone -> axisOf(surface)?.direction
    else -> roundOf(face)?.axis
}

/** Whether [roundOf] finds [face] round, without measuring it for a cylinder's or cone's centre. */
fun isRound(face: FaceKey): Boolean = face.face.surface.let { it is Cylinder || it is Cone } || roundOf(face) != null
