package dittocad.model.document

import dittocad.code.Frontend
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.model.evaluation.Ahead
import dittocad.model.evaluation.Builds
import dittocad.model.evaluation.appending
import dittocad.model.evaluation.buildsWorkedOut
import dittocad.model.evaluation.changedFrom
import dittocad.model.evaluation.edited
import dittocad.model.evaluation.lengthWritten
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.setting
import dittocad.model.evaluation.sketchIn
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.jvm.JvmInline

/** A feature's identity: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class FeatureId(val value: String) : Comparable<FeatureId> {
    /** The number in the id, so F10 sorts after F9. */
    private val ordinal: Int get() = ordinalIn(value, value.length)

    override fun compareTo(other: FeatureId): Int =
        ordinal.compareTo(other.ordinal).let { if (it != 0) it else value.compareTo(other.value) }

    override fun toString(): String = value
}

/** Where the id of the element that made the volume named [value] ends: at its first separator, or with it. */
private fun creatorEnd(value: String): Int = value.indexOf('/').let { if (it < 0) value.length else it }

/**
 * The number [id] carries after its first letter and before [end], as [String.toIntOrNull] reads it, or the largest
 * there is where it carries none: read in place where it is plain digits, which ids made here always are.
 */
private fun ordinalIn(id: String, end: Int): Int {
    var number = 0
    for (index in 1 until end) {
        val digit = id[index] - '0'
        if (digit !in 0..9 || index > MOST_DIGITS) return id.substring(1, end).toIntOrNull() ?: Int.MAX_VALUE
        number = number * TEN + digit
    }
    return if (end > 1) number else Int.MAX_VALUE
}

private const val MOST_DIGITS = 9
private const val TEN = 10

/** How many places on the model a construction plane through them is fixed by. */
const val PLANE_PLACES = 3

/** The first part [id], found by [Document.partsById]; null where there is none. */
fun Document.partFound(id: PartId): Part? = partsById[id]

/** A part's identity in its document: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class PartId(val value: String) : Comparable<PartId> {
    /** The number in the id, so P10 sorts after P9. */
    internal val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: PartId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

/** An element's identity: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class ElementId(val value: String) : Comparable<ElementId> {
    /** The number in the id, so E10 sorts after E9. */
    private val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: ElementId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

/**
 * A part of the part: the features and elements whose element or [parent] it is. Its features act on its own bodies
 * only, those it and its elements make; the features around it act on those bodies as on any other. The part itself is
 * the element with no id, so [parent] null means the part. [priority] orders it among the features and elements beside
 * it, as a feature's does: lower first, where dependencies leave a choice. Everything made in it stands where its
 * [location] and [rotation] put it in what holds it ([Locating]): moving it moves all of it as it is. Where [joined],
 * its Combine children, the volumes it makes are one solid wherever they meet, as an add makes them (owner,
 * 2026-11-16); otherwise each stays a volume of its own, as an imported file's solids and an assembly's do. An element
 * with a [link] is an instance of another: it holds nothing of its own, and stands for all its source holds, placed
 * again. Where [locked] (regression case 487), nothing in it, however deep, nor where it stands, can be changed until it
 * is unlocked ([Part.lockedChanged]). Its [operation] is what it does with the one volume all it makes adds up to, as a
 * volume's is (owner, 2026-11-25): a new volume of its own, as it always was where it does not say, or a cut, an add or
 * an intersection of the volumes it meets in what holds it, targets inferred and overridable. Format 138.
 */
@Serializable
data class Element(
    val id: ElementId,
    val name: String,
    val parent: ElementId? = null,
    val priority: Int = 0,
    override val location: List<String> = AT_ORIGIN,
    override val rotation: List<String> = UNTURNED,
    override val origin: List<String> = AT_ORIGIN,
    val joined: Boolean = true,
    val link: ElementLink? = null,
    val locked: Boolean = false,
    val operation: Operation = Operation.NewBody,
) : Located {
    override fun located(location: List<String>, rotation: List<String>, origin: List<String>): Element =
        copy(location = location, rotation = rotation, origin = origin)
}

/**
 * What makes an element an instance of element [source] (owner, 2026-11-16): it stands for everything the source holds,
 * its elements and features, however deep, each volume the same as the source makes it, standing where the instance's
 * own location and rotation put it. It follows every edit of the source, and an edit made on it is made on the source,
 * but for where it stands, which is its own (owner, 2026-11-18). Unlinked, it holds a copy of its own.
 */
@Serializable
data class ElementLink(val source: ElementId)

/**
 * Where a thing stands in what holds it (owner, 2026-11-18): its
 * [location], X, Y and Z, is where its own [origin] stands; its [rotation], A, B and C, turns it about X, then Y, then Z
 * through that origin. Move, drag, snap, point to point and the rotate rings set location and rotation only; the origin
 * changes only by Set origin, which never moves what it holds.
 */
interface Located {
    val location: List<String>
    val rotation: List<String>
    val origin: List<String>

    /** The same thing standing at [location], turned by [rotation], its own origin at [origin]. */
    fun located(location: List<String> = this.location, rotation: List<String> = this.rotation, origin: List<String> = this.origin): Located
}

/**
 * Whether this stands where it was made, its handle at the middle of what it holds: never moved, nor given an origin of
 * its own. A grown feature does not: its origin is where it grows about, so its handle stands there.
 */
val Located.standsAsMade: Boolean
    get() = origin.all(::isNothing) && location.all(::isNothing) && rotation.all(::isNothing) &&
        (this !is Feature || scale.trim() == UNSCALED)

/** Three angles of nothing: a rotation that turns nothing. */
val UNTURNED = listOf("0 deg", "0 deg", "0 deg")

/** Three lengths of nothing: where what holds a thing has its own origin. */
val AT_ORIGIN = listOf("0 mm", "0 mm", "0 mm")

/** A body's identity: the feature that made it, and for a program, the name it declared the body under. */
@Serializable
@JvmInline
value class BodyId(val value: String) : Comparable<BodyId> {
    val creator: FeatureId get() = FeatureId(value.substringBefore('/'))

    // As its creator's id, then its own: read off the two in place, since volumes are put in order at every step.
    override fun compareTo(other: BodyId): Int {
        val end = creatorEnd(value)
        val otherEnd = creatorEnd(other.value)
        val byNumber = ordinalIn(value, end).compareTo(ordinalIn(other.value, otherEnd))
        if (byNumber != 0) return byNumber
        val byCreator = if (end == value.length && otherEnd == other.value.length) 0 else creator.value.compareTo(other.creator.value)
        return if (byCreator != 0) byCreator else value.compareTo(other.value)
    }

    override fun toString(): String = value

    companion object {
        fun of(feature: FeatureId, declared: String? = null): BodyId = BodyId(declared?.let { "${feature.value}/$it" } ?: feature.value)
    }
}

/**
 * A parameter of a part or of its document, written as an expression of units and other parameters: `40 mm`,
 * `width / 2`. A document's parameters can be read by every part's expressions; a part's own only by its own. It is
 * locked unless [drivable]: locked, only an edit of the parameter itself changes it; drivable, dragging a size it gives,
 * or a sketch being solved, may change it too. An attribute of the parameter (Model: attributes).
 */
@Serializable
data class Parameter(
    val name: String,
    val expression: String,
    val drivable: Boolean = false,
    /** The least it is given to be, typed as any value is; with [max] too, its value is dragged between them (owner, 2026-11-30). */
    val min: String? = null,
    /** The most it is given to be, typed as any value is. */
    val max: String? = null,
)

/** The named construction planes an extrusion can be drawn on. */
@Serializable
enum class SketchPlane { XY, XZ, YZ }

/** A closed profile with dimensions as expressions. */
@Serializable
sealed interface ProfileDefinition {
    /** An outline drawn by its own sizes at the extrusion's origin and on its plane: a rectangle, a circle or a polygon. */
    sealed interface Drawn : ProfileDefinition

    /** A rectangle with one corner at the sketch origin. */
    @Serializable
    @SerialName("rectangle")
    data class Rectangle(val width: String, val height: String) : Drawn

    /** A circle centred on the sketch origin. */
    @Serializable
    @SerialName("circle")
    data class Circle(val radius: String) : Drawn

    /**
     * A regular polygon of [sides] centred on the sketch origin, its corners on a circle of [radius], the first turned
     * [angle] from the plane's first axis towards its second. Regular while [walls] is empty, by its Regular
     * constraint (owner, 2026-11-30); that removed, [walls] holds how far each wall stands out past where the regular
     * polygon's does, one a side, the first between the first two corners.
     */
    @Serializable
    @SerialName("polygon")
    data class Polygon(val radius: String, val sides: String, val angle: String = "0 deg", val walls: List<String> = emptyList()) :
        Drawn {
        /** Whether it is held regular, its Regular constraint there. */
        val regular: Boolean get() = walls.isEmpty()
    }

    /**
     * The regions a sketch feature's closed loops bound, on the sketch's own plane: the extrusion's plane and origin do
     * not apply. Only those [regions] names, by the corners or the circle that bound them, or all of them when null.
     */
    @Serializable
    @SerialName("sketched")
    data class Sketched(val sketch: FeatureId, val regions: List<String>? = null) : ProfileDefinition

    /**
     * The region of the flat face [link] finds, found again each evaluation, swept along the face's outward normal: an
     * extrusion from a picked face that follows the face as edits move it, and waits while it is not there.
     */
    @Serializable
    @SerialName("face")
    data class Face(val link: FaceLink) : ProfileDefinition

    /**
     * The regions a linked face had when its extrusion was unlinked, frozen there: each region's loops, its outside
     * first, in millimetres in the plane through [origin] whose x axis is [x] and whose normal, which the extrusion runs
     * along, is [normal].
     */
    @Serializable
    @SerialName("frozen")
    data class Frozen(
        val origin: List<Double>,
        val x: List<Double>,
        val normal: List<Double>,
        val regions: List<List<FrozenLoop>>,
        val from: Link? = null,
    ) : ProfileDefinition
}

/**
 * What a feature reads from other geometry and follows as that changes: a sketch's regions, a face, a construction
 * plane. Unlinking freezes what it read where it was, naming the link it came from, so the link can be put back.
 */
@Serializable
sealed interface Link {
    /** Sketch [sketch]'s regions, those [regions] names or all, and for a revolve the [axis] it turns about. */
    @Serializable
    @SerialName("sketch")
    data class Sketch(val sketch: FeatureId, val regions: List<String>? = null, val axis: RevolveAxis? = null) : Link

    /** The faces [face] finds. */
    @Serializable
    @SerialName("face")
    data class Face(val face: FaceLink) : Link

    /** The construction plane [plane]. */
    @Serializable
    @SerialName("plane")
    data class Plane(val plane: FeatureId) : Link
}

/**
 * A plane frozen as numbers in millimetres: through [origin], with x axis [x] and normal [normal], in the coordinates of
 * the element it stands in, so it goes where that element goes; [from] is the link it was read through, when it was one.
 */
@Serializable
data class FixedPlane(val origin: List<Double>, val x: List<Double>, val normal: List<Double>, val from: Link? = null)

/**
 * A lasting link to a face by how it was made: [made] is the name the face took from the feature face that made it,
 * `F3.side0` for face side0 of feature F3 (a cutter's wall, say), and [body] the body it lies on. It names no face of
 * one evaluation: each evaluation finds the faces of [body] made so, and none while an edit has made the face vanish,
 * so the link waits, unchanged, and holds again when an edit brings the face back.
 */
@Serializable
data class FaceLink(val body: BodyId, val made: String)

/** A closed loop of a frozen outline, in millimetres in its plane. */
@Serializable
sealed interface FrozenLoop {
    /** From [start] along [segments], back to [start]. */
    @Serializable
    @SerialName("path")
    data class Path(val start: List<Double>, val segments: List<FrozenSegment>) : FrozenLoop

    /** A whole circle about [centre], turning counterclockwise seen along the normal where [counterclockwise]. */
    @Serializable
    @SerialName("round")
    data class Round(val centre: List<Double>, val radius: Double, val counterclockwise: Boolean) : FrozenLoop
}

/** One piece of a frozen loop, from where the one before it ends to [to]. */
@Serializable
sealed interface FrozenSegment {
    val to: List<Double>

    @Serializable
    @SerialName("line")
    data class Line(override val to: List<Double>) : FrozenSegment

    /** An arc about [centre], counterclockwise seen along the normal where [counterclockwise]. */
    @Serializable
    @SerialName("arc")
    data class Arc(override val to: List<Double>, val centre: List<Double>, val counterclockwise: Boolean) : FrozenSegment

    /**
     * Along a B-spline of [degree] over [knots], drawn towards its control [points] in the plane, rational with [weights]
     * where it has them: an equation curve's edge, frozen as the spline that bounded it.
     */
    @Serializable
    @SerialName("curve")
    data class Curve(
        override val to: List<Double>,
        val degree: Int,
        val knots: List<Double>,
        val points: List<List<Double>>,
        val weights: List<Double>? = null,
    ) : FrozenSegment
}

/** Whether target bodies are found from the geometry or only those listed are used. */
@Serializable
enum class TargetMode { INFERRED, LISTED }

/**
 * Which bodies an operation acts on. Inferred: every body its volume overlaps when it applies, plus [include], minus
 * [exclude]. Listed: exactly [include]. Overrides are kept with the feature, so they survive every recomputation.
 */
@Serializable
data class TargetScope(
    val mode: TargetMode = TargetMode.INFERRED,
    val include: List<BodyId> = emptyList(),
    val exclude: List<BodyId> = emptyList(),
)

/** What a feature does with the volume it makes: an extrusion's swept volume, or the bodies a script declares. */
@Serializable
sealed interface Operation {
    /** The bodies it acts on; null for a new body, which acts on none. */
    val targets: TargetScope?

    /** The same operation acting on [scope]; a new body acts on none, so it stays as it is. */
    fun withTargets(scope: TargetScope): Operation

    /** Whether it can leave a volume in pieces that do not touch: a cut or an intersection, never what adds. */
    val splits: Boolean get() = this is Cut || this is Intersect

    @Serializable
    @SerialName("new-body")
    data object NewBody : Operation {
        override val targets: TargetScope? get() = null

        override fun withTargets(scope: TargetScope) = this
    }

    /** Removes the volume from its targets; the volume itself stays part of the feature. */
    @Serializable
    @SerialName("cut")
    data class Cut(override val targets: TargetScope = TargetScope()) : Operation {
        override fun withTargets(scope: TargetScope) = copy(targets = scope)
    }

    /** Adds the volume to its targets, merging them into the first; meeting none, it is a volume of its own. */
    @Serializable
    @SerialName("add")
    data class Add(override val targets: TargetScope = TargetScope()) : Operation {
        override fun withTargets(scope: TargetScope) = copy(targets = scope)
    }

    /**
     * Keeps of each target only the volume it shares with the feature's volume: a target sharing none is left empty. The
     * volume itself stays part of the feature.
     */
    @Serializable
    @SerialName("intersect")
    data class Intersect(override val targets: TargetScope = TargetScope()) : Operation {
        override fun withTargets(scope: TargetScope) = copy(targets = scope)
    }
}

/** The part's principal axes. */
@Serializable
enum class Axis { X, Y, Z }

/** Construction geometry without bounds, for sketches to be drawn on and features to run up to. */
@Serializable
sealed interface Datum {
    /** A point it passes through, as expressions for x, y and z. */
    val origin: List<String>

    /** Whether this is a plane of any kind, not a line or a point. */
    val isPlane: Boolean get() =
        this !is Line && this !is Point && this !is OnAxis && this !is FixedLine && this !is Between && this !is Centroid &&
            !(this is Through && !planar) && !(this is AtAngle && line)

    /** Whether it stays where it was placed, in the part's own numbers, wherever the element it is in stands. */
    val fixed: Boolean get() = this is Fixed || this is FixedLine || this is AtAngle

    /** The face it lies on or along, found by its link, so it is placed among the features once the face is there. */
    val lyingOn: FaceLink? get() = null

    /** Every face it is found by: where it lies on one, that one. */
    val linksRead: List<FaceLink> get() = listOfNotNull(lyingOn)

    /** The plane [plane] moved to pass through [origin], without bounds. */
    @Serializable
    @SerialName("plane")
    data class Plane(val plane: SketchPlane = SketchPlane.XY, override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : Datum

    /**
     * The line along [axis] through [origin]: without bounds where it [runs] both ways, a ray from [origin] where it runs
     * along the axis or against it.
     */
    @Serializable
    @SerialName("line")
    data class Line(
        val axis: Axis = Axis.Z,
        override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        val runs: Direction = Direction.BOTH,
    ) : Datum

    /** The point at [origin]: for planes, lines and sizes to be placed through and brought to. */
    @Serializable
    @SerialName("point")
    data class Point(override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : Datum

    /**
     * The plane through three points, each as expressions for x, y and z, without bounds: the first is its [origin], the
     * second sets its x axis, and its normal is the one the three turn counterclockwise about.
     */
    @Serializable
    @SerialName("points")
    data class ThroughPoints(val points: List<List<String>>) : Datum {
        override val origin: List<String> get() = points.first()
    }

    /**
     * The plane of the flat face [link] finds, moved to [origin] read in the face's axes: across it, and along its
     * outward normal by the last, so (0, 0, d) is the face's plane moved d out from the body. It follows the face as edits
     * move it, placed among the features after those that made and changed the face, and waits while it is not there.
     */
    @Serializable
    @SerialName("on-face")
    data class OnFace(val link: FaceLink, override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : Datum {
        override val lyingOn: FaceLink get() = link
    }

    /**
     * The axis of the round face [link] finds, a cylinder's or a cone's (a hole's, a boss's), as a line: without bounds
     * where it [runs] both ways, a ray from the axis's origin where it runs along the face's axis or against it. It follows
     * the face as edits move it, placed among the features after those that made and changed the face, as [OnFace] is.
     */
    @Serializable
    @SerialName("on-axis")
    data class OnAxis(val link: FaceLink, val runs: Direction = Direction.BOTH) : Datum {
        override val origin: List<String> get() = listOf("0 mm", "0 mm", "0 mm")
        override val lyingOn: FaceLink get() = link
    }

    /**
     * A line fixed where a round face's axis it was linked to lay: through [point] along the unit [direction], in
     * millimetres in its element's coordinates, running as [runs] says; [from] is the face it was linked to, to link again.
     */
    @Serializable
    @SerialName("fixed-line")
    data class FixedLine(
        val point: List<Double>,
        val direction: List<Double>,
        val runs: Direction = Direction.BOTH,
        val from: FaceLink? = null,
    ) : Datum {
        override val origin: List<String> get() = point.map(::lengthWritten)
    }

    /**
     * The plane through a line fixed where it lay, through [point] along the unit [direction] in millimetres in its
     * element's coordinates, turned by
     * [angle] about it from the plane through it along the unit [from], square to [direction]: at 0 it holds [from], and
     * a positive angle turns it towards [direction] crossed with [from]. [reference] names the plane [from] lies in. As a
     * [line], the line through [point] square to [direction], along [from] at 0 and turned so about it: a line normal to
     * a line at a point (owner, 2026-11-18).
     */
    @Serializable
    @SerialName("at-angle")
    data class AtAngle(
        val point: List<Double>,
        val direction: List<Double>,
        val from: List<Double>,
        val angle: String,
        val reference: String = "",
        val line: Boolean = false,
    ) : Datum {
        override val origin: List<String> get() = point.map(::lengthWritten)
    }

    /**
     * The point midway between [ends], places on the model named by the faces they lie on (regression case 532): two
     * corners, or the middle of an edge; or, [along] given, that portion of the way from the first end to the second, a
     * point part way along a straight edge (regression case 615). It follows them as edits move them, placed among the
     * features after those that made and changed their faces, as [OnFace] is, and waits while one is not there.
     */
    @Serializable
    @SerialName("between")
    data class Between(val ends: List<Anchor>, val along: String? = null) : Datum {
        override val origin: List<String> get() = listOf("0 mm", "0 mm", "0 mm")
        override val lyingOn: FaceLink? get() = linksRead.firstOrNull()
        override val linksRead: List<FaceLink> get() = ends.flatMap { it.faces }.distinct()
    }

    /**
     * The point at the centroid of [faces] taken together, by area, each found by its link in all the pieces later
     * features split it into: it follows them as edits move and reshape them, placed among the features after those that
     * made and changed them, as [Between] is, and waits while one is not there.
     */
    @Serializable
    @SerialName("centroid")
    data class Centroid(val faces: List<FaceLink>) : Datum {
        override val origin: List<String> get() = listOf("0 mm", "0 mm", "0 mm")
        override val lyingOn: FaceLink? get() = faces.firstOrNull()
        override val linksRead: List<FaceLink> get() = faces.distinct()
    }

    /**
     * The line through two [places] on the model, or the plane through three, each named by the faces it lies on, as a
     * snap names it: a line along an edge runs through its two ends, both ways where it [runs] both ways, else a ray from
     * the first along the way to the second or against it; a plane through three corners has the first for its origin,
     * the second setting its x axis and its normal the one the three turn counterclockwise about. It follows them as
     * edits move them, placed among the features after those that made and changed their faces, as [Between] is, and
     * waits while one is not there.
     */
    @Serializable
    @SerialName("through")
    data class Through(val places: List<Anchor>, val runs: Direction = Direction.BOTH) : Datum {
        override val origin: List<String> get() = listOf("0 mm", "0 mm", "0 mm")
        override val lyingOn: FaceLink? get() = linksRead.firstOrNull()
        override val linksRead: List<FaceLink> get() = places.flatMap { it.faces }.distinct()

        /** Whether it is a plane, through three places, rather than a line through two. */
        val planar: Boolean get() = places.size == PLANE_PLACES
    }

    /** A plane fixed where a face it was linked to lay, moved to [origin] read in its axes as [OnFace]'s is. */
    @Serializable
    @SerialName("fixed-plane")
    data class Fixed(val plane: FixedPlane, override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : Datum
}

/** Which way an extrusion without end runs from its profile: along its plane's normal, against it, or both ways. */
@Serializable
enum class Direction { ALONG, AGAINST, BOTH }

/** How far an extrusion runs. */
@Serializable
sealed interface Extent {
    /** As far as its distance; a negative distance runs against the plane's normal. */
    @Serializable
    @SerialName("distance")
    data object Distance : Extent

    /**
     * Without end in [direction], through everything there; only a cut or an intersection can run so, since a body
     * cannot. Bodies are bounded, so it acts on each as its piece reaching past them all does, and keeps that piece as the
     * feature's volume.
     */
    @Serializable
    @SerialName("through-all")
    data class ThroughAll(val direction: Direction = Direction.ALONG) : Extent

    /**
     * Up to the construction plane [plane], whichever side of the profile it lies: where it is parallel to the profile the
     * extrusion ends on it flat, and where it is slanted it ends where the plane cuts it.
     */
    @Serializable
    @SerialName("up-to")
    data class UpTo(val plane: FeatureId) : Extent

    /** Up to the plane of the flat face [link] finds, as up to a construction plane, waiting while the face is not there. */
    @Serializable
    @SerialName("up-to-face")
    data class UpToFace(val link: FaceLink) : Extent

    /** Up to [plane], fixed where a plane or face it was linked to lay, as up to a construction plane. */
    @Serializable
    @SerialName("up-to-fixed")
    data class UpToFixed(val plane: FixedPlane) : Extent
}

/** How a feature is defined. Visual and code-defined features share identities, parameters and evaluation. */
@Serializable
sealed interface FeatureDefinition {
    /** What the feature does with the volume it makes; null for one that makes none. */
    val operation: Operation? get() = null

    /** The bodies the feature acts on: an operation's targets, or a cutting plane's; null for a feature that acts on none. */
    val targets: TargetScope? get() = operation?.targets

    /** The definition with [operation] in place of its own; a sketch, a press-pull or a blend, which take none, stay as they are. */
    fun withOperation(operation: Operation): FeatureDefinition = this

    /**
     * The definition acting on [bodies] alone, as each copy Clone for each interaction makes does: an operation's
     * targets listed, a blend's volumes; null for one that cannot be held to some volumes.
     */
    fun actingOnly(bodies: List<BodyId>): FeatureDefinition? =
        operation?.takeIf { it.targets != null }?.let { withOperation(it.withTargets(TargetScope(TargetMode.LISTED, bodies))) }

    /** The volumes alone it acts on where it is held to some apart from what it reads, as a blend Clone for each made; else null. */
    val heldTo: List<BodyId>? get() = null

    /** The definition acting on [scope]: an operation's targets, or a cutting plane's; one that acts on none stays as it is. */
    fun withTargets(scope: TargetScope): FeatureDefinition = operation?.let { withOperation(it.withTargets(scope)) } ?: this

    /** Parameter names the feature's expressions read; a code feature's source is read by [scripts]. */
    fun namesRead(scripts: Frontend?): Set<String>

    val pathRead: PathReference? get() = null

    /** The sketches the feature sweeps or runs along. */
    val sketchesRead: List<FeatureId> get() = listOfNotNull((pathRead as? PathReference.Curves)?.sketch)

    /** The faces the feature moves where they stand: a press-pull's face, a draft's faces. */
    val facesMoved: List<FaceReference> get() = emptyList()

    /**
     * The faces the feature reads as the features made before it leave them: a blend's edges' faces, a shell's open
     * faces, the faces a draft tilts. It applies after each earlier feature that could change their bodies, unless
     * that one builds on it (owner reports 367, 374), as a feature extruding a linked face does.
     */
    val facesRead: List<FaceReference> get() = pathRead?.facesRead.orEmpty()

    /**
     * The bodies the feature changes whole as the features made before it leave them: those a blend rounds every edge
     * of, those a shell hollows closed all round. It applies after each earlier feature that could change them, as
     * with [facesRead] (regression case 374).
     */
    val bodiesRead: List<BodyId> get() = emptyList()

    /** The faces the feature reads by link, found anew each evaluation: a code feature's bound inputs. */
    val faceLinksRead: List<FaceLink> get() = emptyList()

    /** The body a pattern or a mirror repeats whole, as the other features leave it; null where it repeats a feature's volume. */
    val repeatedBody: BodyId? get() = null

    /** The feature whose volume a pattern or a mirror repeats; null for any other. */
    val repeated: FeatureId? get() = null

    /**
     * The definition with [reference] taken away: itself where it does not read the reference, and null where taking
     * it away leaves the feature nothing to act on, so the feature itself goes (regression case 364).
     */
    fun without(reference: FeatureReference): FeatureDefinition? = this

    /** The references it reads that a user can take away, each as [without] takes it (owner reports 364, 452). */
    val references: List<FeatureReference> get() = emptyList()

    /**
     * The definition reading [to] wherever it read [from], as a face gone with what made it is replaced by one the user
     * picks: itself where it does not read [from].
     */
    fun repointing(from: FaceReference, to: FaceReference): FeatureDefinition = this

    /**
     * The definition found by the link [to] wherever it was found by [from], as a linked face gone with what made it is
     * replaced by one the user picks: a face extruded or run up to, reflected or cut in, or a construction plane or axis
     * placed on. Itself where it holds no such link.
     */
    fun relinking(from: FaceLink, to: FaceLink): FeatureDefinition = this
}

/** This face, or [to] where it is [from]. */
fun FaceReference.repointed(from: FaceReference, to: FaceReference): FaceReference = if (this == from) to else this

/** This link, or [to] where it is [from]. */
fun FaceLink.relinked(from: FaceLink, to: FaceLink): FaceLink = if (this == from) to else this

/** This plane, found by [to] where it is a face's found by [from]. */
fun PlaneReference.relinked(from: FaceLink, to: FaceLink): PlaneReference =
    if (this is PlaneReference.Face && link == from) PlaneReference.Face(to) else this

/** This edge, its faces each [FaceReference.repointed]. */
fun EdgeReference.repointed(from: FaceReference, to: FaceReference): EdgeReference =
    copy(first = first.repointed(from, to), second = second.repointed(from, to))

/** A reference a feature reads that a user can take away, picked on the model (regression case 364). */
sealed interface FeatureReference {
    /** A face, as a shell opens through or a draft tilts. */
    data class Face(val face: FaceReference) : FeatureReference

    /** An edge, as a blend rounds. */
    data class Edge(val edge: EdgeReference) : FeatureReference

    /** A whole body, as a blend or a shell takes every edge or face of. */
    data class Body(val body: BodyId) : FeatureReference
}

/** The parameter names expression [expression] reads. */
internal fun namesIn(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()

/** Which pieces a cutting plane goes on with: those behind it, against its normal, those in front of it, or both. */
@Serializable
enum class Keep {
    @SerialName("behind")
    BEHIND,

    @SerialName("both")
    BOTH,

    @SerialName("in-front")
    IN_FRONT,
}

/**
 * What makes a plane a cutting plane: it splits every volume it crosses, those [targets] picks, by the whole unbounded
 * plane, and each volume split goes on as the pieces it [keep]s, derived from it, after it. Where [separate], each
 * piece that comes apart from the others is a volume of its own, those on one side together in a composite; otherwise
 * each side's pieces stay one volume, to be split later.
 */
@Serializable
data class Cutting(val keep: Keep = Keep.BOTH, val separate: Boolean = true, val targets: TargetScope = TargetScope())

/** A plane a feature reads: the plane a mirror reflects in, a cut by a plane cuts with, or a draft drafts about. */
@Serializable
sealed interface PlaneReference {
    /** The plane through [origin] parallel to [plane]. */
    @Serializable
    @SerialName("principal")
    data class Principal(val plane: SketchPlane = SketchPlane.YZ, val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) :
        PlaneReference

    /** A construction plane, by the feature that makes it. */
    @Serializable
    @SerialName("construction")
    data class Construction(val feature: FeatureId) : PlaneReference

    /** A flat face of a body, by how it was made. */
    @Serializable
    @SerialName("face")
    data class Face(val link: FaceLink) : PlaneReference

    /** A plane fixed where a plane or face it was linked to lay. */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val plane: FixedPlane) : PlaneReference
}

/** How a pattern places its copies, each one more step on from the last. */
@Serializable
sealed interface Placement {
    /**
     * Each a further [spacing] along [axis], against it for a negative spacing; or, where [along] names a line (a
     * straight edge, a construction line, a round face's axis), along that line's direction instead, following it as
     * edits turn it.
     */
    @Serializable
    @SerialName("along")
    data class Along(val axis: Axis = Axis.X, val spacing: String = "10 mm", val along: RotationAxis? = null) : Placement

    /**
     * Round the line along [axis] through [origin], or round the line [about] names where it names one (a round face's
     * axis, a straight edge, a construction line), which it follows as edits move it: spread evenly round a whole turn,
     * or over less from the source to the last copy, [angle] in all.
     */
    @Serializable
    @SerialName("around")
    data class Around(
        val axis: Axis = Axis.Z,
        val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        val angle: String = "360 deg",
        val about: RotationAxis? = null,
    ) : Placement

    /** Copies share a closed path or reach the end of an open one, unless [distance] sets the span. */
    @Serializable
    @SerialName("path")
    data class Path(val path: PathReference, val distance: String? = null, val reversed: Boolean = false, val follows: Boolean = false) :
        Placement {
        constructor(
            sketch: FeatureId,
            curves: List<SketchCurveId>,
            distance: String? = null,
            reversed: Boolean = false,
            follows: Boolean = false,
        ) : this(PathReference.Curves(sketch, curves), distance, reversed, follows)
    }
}

/** What a sweep or pattern runs along: curves of a sketch, or edges of the part, meeting end to end. */
@Serializable
sealed interface PathReference {
    /** The path [curves] of sketch [sketch] make, meeting end to end: lines and arcs, or one circle. */
    @Serializable
    @SerialName("curves")
    data class Curves(val sketch: FeatureId, val curves: List<SketchCurveId>) : PathReference

    /**
     * The path the part's [edges] make, meeting end to end, each by the two faces it lies between: straight and round
     * edges, or one round edge closed on itself. It follows the edges as edits move them.
     */
    @Serializable
    @SerialName("edges")
    data class Edges(val edges: List<EdgeReference>) : PathReference

    val facesRead: List<FaceReference>
        get() = when (this) {
            is Curves -> emptyList()
            is Edges -> edges.flatMap { listOf(it.first, it.second) }.distinct()
        }
}

/** The line a revolve turns its profile about: a straight line of its sketch, or the sketch's own x or y axis. */
@Serializable
sealed interface RevolveAxis {
    /** The sketch's own axis along [direction], through its origin. */
    @Serializable
    @SerialName("sketch-axis")
    data class OfSketch(val direction: SketchDirection) : RevolveAxis

    /** The line [line] of the sketch, as it is solved, taken on without end. */
    @Serializable
    @SerialName("sketch-line")
    data class Line(val line: SketchCurveId) : RevolveAxis

    /** The line through [point] along [direction], in millimetres in the plane of a frozen outline. */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val point: List<Double>, val direction: List<Double>) : RevolveAxis

    /**
     * The line [about] names in the model (a round face's axis, a straight edge, a construction line), which must lie
     * in the sketch's plane; it follows the line as edits move it.
     */
    @Serializable
    @SerialName("about")
    data class About(val about: RotationAxis) : RevolveAxis
}

/** One of a sketch's own axes, in its plane. */
@Serializable
enum class SketchDirection {
    @SerialName("x")
    X,

    @SerialName("y")
    Y,
}

/**
 * An edge of the part by the two faces it lies between, each by the name its feature gave it, as `F1.top` and `F1.side0`.
 * Where the two faces meet along more than one edge, [near] says which: a point in the solid's own coordinates, the
 * edge's middle when it was picked, and the reference names the one edge between the two faces nearest it. Without it,
 * every edge between them.
 */
@Serializable
data class EdgeReference(val first: FaceReference, val second: FaceReference, val near: List<Double>? = null)

/** How a blend shapes an edge: rounded, a fillet, or cut flat, a chamfer. */
@Serializable
enum class BlendShape(val word: String) {
    @SerialName("fillet")
    FILLET("fillet"),

    @SerialName("chamfer")
    CHAMFER("chamfer"),
}

/**
 * A feature, in [element], or the part itself when that is null. [priority] orders it after features of lower priority
 * wherever order matters and dependencies leave a choice; the default 0 suits almost every feature. [sizesAt] says
 * where each of its sizes on the model was dragged to, by the size's name; one not there is shown where it reads best.
 * None of it changes what the feature makes. Where [apart], each volume the feature leaves in pieces that do not touch,
 * as an extrusion of separate regions or a cut through a volume, goes on as one derived volume per piece. [material]
 * is what the volumes it makes look like, and [faceMaterials] what faces do, by their names, chosen by the user over
 * what a file or the view gives them; none of them is kept where none was chosen. The volumes it makes stand where its
 * [location] and [rotation] put them ([Located]), grown [scale] times about its [origin] and, where [mirroredIn] names a
 * plane, first reflected in it, as a mirror unlinked from what it reflected stands; moved whole, with all that was added
 * to them and cut from them. Where [link], it is a linked copy of another feature, made as that is in every value but
 * the volumes it acts on.
 */
@Serializable
data class Feature(
    val id: FeatureId,
    val name: String,
    val definition: FeatureDefinition,
    val priority: Int = 0,
    val suppressed: Boolean = false,
    val element: ElementId? = null,
    val sizesAt: Map<String, SizeAt> = emptyMap(),
    val apart: Boolean = false,
    val material: Material? = null,
    val faceMaterials: Map<String, Material> = emptyMap(),
    override val location: List<String> = AT_ORIGIN,
    override val rotation: List<String> = UNTURNED,
    override val origin: List<String> = AT_ORIGIN,
    val scale: String = UNSCALED,
    val mirroredIn: PlaneReference? = null,
    val link: FeatureLink? = null,
    /**
     * The rotations of faces it makes, attributes of what it makes, each about the axis picked for it, applied as it
     * makes them. Format 123; `faceTurns` before.
     */
    val faceRotations: List<FaceRotation> = emptyList(),
    /** The locations of faces it makes, attributes of what it makes, applied before their rotations. Format 126. */
    val faceLocations: List<FaceLocation> = emptyList(),
    /** Where locked, it, the sketches it is made from and where it stands are kept until it is unlocked. Format 133. */
    val locked: Boolean = false,
) : Located {
    override fun located(location: List<String>, rotation: List<String>, origin: List<String>): Feature =
        copy(location = location, rotation = rotation, origin = origin)

    // What it reads of other features, worked out once a feature: each evaluation asks it of every feature there is.
    internal val built: List<Pair<Builds, Collection<FeatureId>>> by lazy { buildsWorkedOut() }
    internal val dependsOn: Set<FeatureId> by lazy { built.flatMapTo(LinkedHashSet()) { it.second } - id }

    // What it reads of the part's other steps but the faces it uses: what it names, the volumes it names, its source.
    internal val readsApart: List<FeatureId> by lazy { with(Ahead) { (dependsOn + volumesNamed() + sourceRead()).toList() } }

    /** Whether its volumes stand anywhere but where its own numbers make them. */
    val moved: Boolean get() = location != origin || rotation.any { !isNothing(it) } || scale.trim() != UNSCALED || mirroredIn != null

    /** Parameter names where it stands reads: found once a feature. */
    val namesStanding: Set<String> by lazy {
        (
            (location + rotation + origin).flatMap(::namesIn) + namesIn(scale) +
                (mirroredIn as? PlaneReference.Principal)?.origin.orEmpty().flatMap(::namesIn) +
                faceRotations.flatMap { it.namesRead() } + faceLocations.flatMap { it.namesRead() }
            ).toSet()
    }
}

/** No turn at all. */
const val NO_TURN = "0 deg"

/** No growth at all: the scale a volume starts with. */
const val UNSCALED = "1"

/** Whether [written], a length or an angle, is nothing: a zero with or without its unit. */
fun isNothing(written: String): Boolean = written.trim().let {
    it == "0" || it == "0 mm" || it == "0 deg" || it == "0.0 mm" ||
        it == "0.0 deg"
}

/**
 * What makes a feature a linked copy of feature [source] (report 451, edited as one): it is made as the source is, in
 * every value but the volumes it acts on, which are its own, and stands where the source stands, wherever it is listed.
 * An edit of either is made on both. Not a kind: a copy is a feature of its source's kind. Unlinked, it keeps the
 * values it had.
 */
@Serializable
data class FeatureLink(val source: FeatureId)

/**
 * Where a size on the model was dragged to: its text this far from the middle of what it measures, in millimetres along
 * the model's axes, so it moves with what it measures. A place on the screen, never a size, so not exact.
 */
@Serializable
data class SizeAt(val x: Double, val y: Double, val z: Double)

/**
 * A part of a [Document]: its own parameters, its features and the elements they are composed into, evaluated on its
 * own with the document's parameters in scope. The order features evaluate in is derived, never stored. It stands among
 * the document's parts where its place puts it ([Document.places]), each instance where its own does. It is in [assembly], or at the
 * document's own level where that is null. Where [link], it is a linked instance of another part, made as that is made.
 * Where [from], it was imported from another document and stays linked to it ([DocumentLink]). It is listed among the
 * parts and assemblies beside it by [place]: the lower first, and where equal parts before assemblies, each in the order
 * the document holds them.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Part(
    // Written even when they are the first part's, so every part in a file says which it is.
    @EncodeDefault val id: PartId = PartId("P1"),
    @EncodeDefault val name: String = "Part 1",
    val parameters: List<Parameter> = emptyList(),
    val features: List<Feature> = emptyList(),
    val nextFeature: Int = 1,
    val elements: List<Element> = emptyList(),
    val nextElement: Int = 1,
    val assembly: AssemblyId? = null,
    val link: PartLink? = null,
    val from: DocumentLink? = null,
    // Made as its features make it, then reflected in the plane of its own Y and Z axes: a mirror image unlinked.
    val reflected: Boolean = false,
    // Whether where it overlaps other parts is meant, as a press fit or a spring is: no warning says so (report 573).
    val ignoreOverlaps: Boolean = false,
    val place: Int = 0,
    // Where locked, all it holds and where it stands are kept until it is unlocked (owner, 2026-11-20). Format 133.
    val locked: Boolean = false,
    val fileMaterialName: String? = null,
    val fileDensityKgPerM3: Double? = null,
) {
    // Features by id, found once a part however many are looked up: a part of a thousand features is asked per volume
    // and per face.
    // Each feature's place in [features] by its id, the first of an id: carried to the part an edit makes that leaves
    // every feature's id in its place ([inPlace]), so an edit of one feature does not find every feature's place again.
    @Transient private var placesCarried: Map<FeatureId, Int>? = null

    /** Each feature's place in [features] by its id, the first of an id. */
    val featurePlaces: Map<FeatureId, Int> by lazy {
        placesCarried ?: LinkedHashMap<FeatureId, Int>(2 * features.size).also { places ->
            for (place in features.indices.reversed()) places[features[place].id] = place
        }
    }

    fun feature(id: FeatureId): Feature = featureOrNull(id) ?: throw NoSuchElementException("no feature $id")

    /** The feature [id], or null where the part has none. */
    fun featureOrNull(id: FeatureId?): Feature? = id?.let(featurePlaces::get)?.let(features::get)

    // The linked copies of each feature that has any, by its id, in the order of [features]: carried to the part an edit
    // makes that leaves every feature's link as it was, so an edit of one feature does not look through every feature.
    @Transient private var copiesCarried: Map<FeatureId, List<FeatureId>>? = null
    internal val linkedCopies: Map<FeatureId, List<FeatureId>> by lazy {
        copiesCarried ?: LinkedHashMap<FeatureId, MutableList<FeatureId>>().also { copies ->
            for (feature in features) {
                val source = feature.link?.source?.takeIf { it != feature.id } ?: continue
                copies.getOrPut(source) { ArrayList() } += feature.id
            }
        }
    }

    // The places in [features] of the features that move each face ([FeatureDefinition.facesMoved]), by the face, in
    // their order: carried to the part an edit makes that leaves the edited feature moving the faces it did, so asking
    // what moves a face goes through no feature at each step of a drag.
    @Transient private var moversCarried: Map<FaceReference, List<Int>>? = null
    internal val movers: Map<FaceReference, List<Int>> by lazy {
        moversCarried ?: LinkedHashMap<FaceReference, MutableList<Int>>().also { places ->
            features.forEachIndexed { place, feature ->
                feature.definition.facesMoved.forEach { places.getOrPut(it) { ArrayList() } += place }
            }
        }
    }

    // What stands for which element each feature is in: carried to the part an edit makes that leaves every feature in its
    // own, so whether an edit moved any is known without asking each.
    @Transient private var membersCarried: Any? = null
    internal val members: Any by lazy { membersCarried ?: Any() }

    // Shared only while every sketch keeps its id and definition, including through edits of linked copies.
    @Transient private var sketchesCarried: Any? = null
    internal val sketchDefinitions: Any by lazy { sketchesCarried ?: Any() }

    /** The elements by id, found once a part as [feature] finds features; the first of an id. */
    val elementsById: Map<ElementId, Element> by lazy { elements.asReversed().associateBy { it.id } }

    fun element(id: ElementId): Element = elementsById[id] ?: throw NoSuchElementException("no element $id")

    @Transient private var endCarried: LevelEnd? = null

    private fun endOf(level: ElementId?): LevelEnd = endCarried?.takeIf { it.level == level } ?: LevelEnd.of(this, level)

    /** Adds a feature at the end of its level unless a [priority] is given. */
    fun adding(name: String, definition: FeatureDefinition, priority: Int? = null, element: ElementId? = null): Pair<Part, FeatureId> {
        val id = FeatureId("F$nextFeature")
        val end = if (priority == null) endOf(element) else LevelEnd(element, priority, false)
        val feature = Feature(id, name, definition, end.placeFor(definition), element = element)
        return copy(features = features.appending(feature), nextFeature = nextFeature + 1).also { added ->
            if (priority == null) added.endCarried = end.withLast(feature)
        } to id
    }

    /**
     * Adds an empty element with a new id to [parent], or to the part when that is null, at the last place there, its
     * volumes [joined] or kept apart; returns the part and the id.
     */
    fun addingElement(name: String, parent: ElementId? = null, joined: Boolean = true): Pair<Part, ElementId> {
        val id = ElementId("E$nextElement")
        val element = Element(id, name, parent, endOf(parent).priority, joined = joined)
        return copy(elements = elements + element, nextElement = nextElement + 1) to id
    }

    /** [element] and every element inside it, however deep. */
    fun within(element: ElementId): Set<ElementId> = elements.filter { it.parent == element }.flatMap { within(it.id) }.toSet() + element

    /** The elements [element] is inside, the nearest first; empty for an element of the part itself. */
    fun ancestors(element: ElementId): List<ElementId> = generateSequence(element(element).parent) { element(it).parent }.toList()

    /** The part without [element], what it is composed of included. */
    fun removingElement(element: ElementId): Part {
        val gone = within(element)
        return copy(elements = elements.filterNot { it.id in gone }, features = features.filterNot { it.element in gone })
    }

    fun updating(id: FeatureId, change: (Feature) -> Feature): Part =
        changing(id, change).keepingLinked(id, featureOrNull(id)) { part, copy, made -> part.changing(copy, made) }

    /**
     * The part with feature [id] changed by [change], and nothing else: its linked copies as they were. Its place alone
     * is set; where the feature keeps its id, the places of the features are carried, and where it keeps its link too,
     * the linked copies.
     */
    private fun changing(id: FeatureId, change: (Feature) -> Feature): Part {
        val place = featurePlaces[id] ?: return this
        // Where ids repeat, every feature of the id is changed.
        if (featurePlaces.size != features.size) return copy(features = features.map { if (it.id == id) change(it) else it })
        val before = features[place]
        val feature = change(before)
        val next = copy(features = features.setting(place, feature))
        if (feature.id == id) {
            next.placesCarried = featurePlaces
            if (feature.link == before.link) next.copiesCarried = linkedCopies
            if (feature.element == before.element) next.membersCarried = members
            if (sketchIn(feature) === sketchIn(before)) next.sketchesCarried = sketchDefinitions
            if (feature.definition.facesMoved == before.definition.facesMoved) next.moversCarried = movers
        }
        return next
    }

    /** The part with its own parameter [name] set to [expression], added when it has none of that name. */
    fun withParameter(name: String, expression: String): Part = copy(parameters = parameters.setting(name, expression))
}

// A cut tied with a face fillet would run first and give that fillet the new edges of the cut.
internal class LevelEnd(val level: ElementId?, val priority: Int, val roundsFace: Boolean) {
    fun placeFor(definition: FeatureDefinition): Int =
        if (roundsFace && definition.operation is Operation.Cut && priority < Int.MAX_VALUE) priority + 1 else priority

    fun withLast(row: Feature) = LevelEnd(level, row.priority, row.roundsFace || (roundsFace && priority == row.priority))

    companion object {
        /** The last place of [part] at [level], the part's own when null: a row made with its priority is tied with the last there. */
        fun of(part: Part, level: ElementId?): LevelEnd {
            val last = part.features.asSequence().filter {
                it.element == level
            }.maxWithOrNull(compareBy({ it.priority }, { it.roundsFace }))
            val child = part.elements.asSequence().filter { it.parent == level }.maxOfOrNull { it.priority }
            val priority = listOfNotNull(last?.priority, child).maxOrNull() ?: 0
            return LevelEnd(level, priority, last != null && last.priority == priority && last.roundsFace)
        }
    }
}

private val Feature.roundsFace: Boolean
    get() = !suppressed && definition is BlendFeature && definition.shape == BlendShape.FILLET && definition.faces.isNotEmpty()

/**
 * A document: an assembly of [parts], each evaluated on its own, and the [parameters] every part's expressions can read.
 * A part's own parameter of the same name as one of the document's is a collision: inside that part its own value applies,
 * and evaluating the part reports the collision.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Document(
    // Written into every file, so a later build knows which version wrote it.
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    val parameters: List<Parameter> = emptyList(),
    @EncodeDefault val parts: List<Part> = listOf(Part()),
    val nextPart: Int = 2,
    /** The links made by snapping, each keeping a handle on what it was snapped to. */
    val snapLinks: List<SnapLink> = emptyList(),
    /**
     * How many places after the point a length is shown to, in millimetres, and an angle in degrees: never fewer than
     * four, which say a thou (0.0254 mm) exactly (owner reports 317 and 353). A larger unit shows as many more as it
     * needs to say as much.
     */
    val decimals: Int = DECIMALS,
    /**
     * How thick, on average, two parts' overlap must be to be warned of, a length as typed and read exactly: "0 mm",
     * where every overlap is warned of (owner, 2026-11-18).
     */
    val overlapThreshold: String = NO_THRESHOLD,
    /**
     * Whether its parts' overlaps are ignored, every part's, as an assembly's are for those in it: none is looked for,
     * at no cost (owner, 2026-12-01).
     */
    val ignoreOverlaps: Boolean = false,
    /** The joints holding parts to each other. */
    val joints: List<Joint> = emptyList(),
    /** The selection groups kept with each part, to pick again by number (docs/ux-standards.md §7). */
    val groups: List<SavedGroup> = emptyList(),
    /** Where parts are placed, as joints last placed them or a move left them; a part without one stands as it is made. */
    val places: List<PartPlace> = emptyList(),
    /** The drawings of its parts, each made again from its part as it is evaluated. */
    val drawings: List<Drawing> = emptyList(),
    val nextDrawing: Int = 1,
    /** The assemblies its parts are held in, each in the document or in another assembly. */
    val assemblies: List<Assembly> = emptyList(),
    val nextAssembly: Int = 1,
    /** Parts repeated as linked instances of them, each copy placed from its source. */
    val patterns: List<PartPattern> = emptyList(),
    /**
     * The format version the file read was written by, where what it holds is made as it was only once it is evaluated
     * ([dittocad.model.evaluation.Upgrades]); null once that is done, and for a document made here. Never written.
     */
    @Transient val upgradeFrom: Int? = null,
) {
    /**
     * The parts by id, found once a document however many are looked up: an assembly of hundreds asks per part; the first
     * of an id. A document made by editing a part of one that had found them carries them on, that part's changed
     * ([updatingPart]): a map of every part made again cost an edit of one about 64 bytes a part (PERF-28).
     */
    @Transient private val partsByIdMade = lazy { partsCarried ?: parts.asReversed().associateBy { it.id } }

    // The parts by id as carried on from the document this one was made from by editing a part, if it was.
    @Transient internal var partsCarried: Map<PartId, Part>? = null

    val partsById: Map<PartId, Part> by partsByIdMade

    // Carried to the document an edit of a part makes.
    @Transient internal var placesCarried: Map<PartId, Int>? = null

    /** Each part's place in [parts] by its id, the first of an id. */
    val partPlaces: Map<PartId, Int> get() = partPlacesMade.value

    @Transient private val partPlacesMade = lazy {
        placesCarried ?: LinkedHashMap<PartId, Int>(2 * parts.size).also { places ->
            for (place in parts.indices.reversed()) places[parts[place].id] = place
        }
    }

    /**
     * The parameters each level reads, the document's own by null, found once a document: each part asked for its own,
     * going through every part to find it and every assembly it is in, at each evaluation (the RC buggy's 642 parts,
     * each step of a drag, 2026-11-20).
     */
    val parametersByLevel: Map<AssemblyId?, List<Parameter>> by lazy {
        levelsCarried ?: (assemblies.map { it.id } + null).associateWith { parametersIn(it) }
    }

    // Carried to the document [placing] makes, whose parts and assemblies are these.
    @Transient internal var levelsCarried: Map<AssemblyId?, List<Parameter>>? = null

    @Transient internal var holdingCarried: AssemblyHolding? = null

    /**
     * Whether [partsById] has been made, or is carried on to be read as it is: a document made by two edits in a row, as
     * a part added and then filled, carries it through both.
     */
    internal val partsMapped: Boolean get() = partsByIdMade.isInitialized() || partsCarried != null

    fun part(id: PartId): Part = partFound(id) ?: throw NoSuchElementException("no part $id")

    /**
     * Which parts each assembly holds, in it or in an assembly inside it, however deep, in the document's order: found
     * once for every document an edit makes that leaves which parts there are and where they are held as they were.
     */
    internal val holding: AssemblyHolding by lazy { holdingCarried ?: AssemblyHolding.of(parts, assemblies) }

    /** The assemblies by id, found once a document as [partsById] finds parts; the first of an id. */
    val assembliesById: Map<AssemblyId, Assembly> by lazy { assemblies.asReversed().associateBy { it.id } }

    /** The drawings by id, found once a document; the first of an id. */
    val drawingsById: Map<DrawingId, Drawing> by lazy { drawings.asReversed().associateBy { it.id } }

    /** The links made by snapping, by the part and owner of their handle, in their order: found once a document. */
    internal val linksByOwner: Map<Pair<PartId, HandleOwner>, List<SnapLink>> by lazy {
        snapLinks.groupBy { it.handle.part to it.handle.of }
    }

    /**
     * Each part's place by the part, found once a document as [partsById] finds parts; the first of a part. A document
     * made by [placing] parts carries it on, those parts' places changed.
     */
    val placesByPart: Map<PartId, PartPlace> by lazy { placesByPartCarried ?: places.asReversed().associateBy { it.part } }

    // Carried to the document [placing] makes.
    @Transient internal var placesByPartCarried: Map<PartId, PartPlace>? = null

    /**
     * Each part's joints, by their places among [joints], the first of a part first: found once for a list of joints,
     * and carried on to the documents made from this one that keep the list ([carryPartsTo], [updatingPart]).
     */
    val jointsByPart: Map<PartId, List<Int>> get() = jointsByPartMade.value

    @Transient private val jointsByPartMade = lazy {
        jointsCarried?.takeIf { it.first === joints }?.second ?: LinkedHashMap<PartId, MutableList<Int>>().also { of ->
            joints.forEachIndexed { index, joint ->
                listOf(joint.a.part, joint.b.part).distinct().forEach {
                    of.getOrPut(it, ::ArrayList) +=
                        index
                }
            }
        }
    }

    // The joints by part as found for a list of joints, carried from the document this one was made from.
    @Transient internal var jointsCarried: Pair<List<Joint>, Map<PartId, List<Int>>>? = null

    /**
     * The pattern each copy a pattern places is a copy of, the first pattern of a copy: found once for a list of
     * patterns and carried on as [jointsByPart] is.
     */
    val patternOfCopy: Map<PartId, PartPattern> get() = patternOfCopyMade.value

    @Transient private val patternOfCopyMade = lazy {
        patternsCarried?.takeIf { it.first === patterns }?.second ?: LinkedHashMap<PartId, PartPattern>().also { of ->
            patterns.forEach { pattern -> pattern.copies.forEach { of.getOrPut(it.part) { pattern } } }
        }
    }

    // The copies' patterns as found for a list of patterns, carried from the document this one was made from.
    @Transient internal var patternsCarried: Pair<List<PartPattern>, Map<PartId, PartPattern>>? = null

    /** Where the patterns stand and each copy in its pattern ([PatternIndex]): found once for a list of patterns, and carried on. */
    internal val patternIndex: PatternIndex by lazy {
        patternIndexCarried?.takeIf { it.first === patterns }?.second ?: PatternIndex.of(patterns)
    }

    // The patterns' index as carried on to a document whose patterns are a part's taken away's.
    @Transient internal var patternIndexCarried: Pair<List<PartPattern>, PatternIndex>? = null

    /**
     * The parts linked to each part, by the part they are linked to (an instance's source): found once a document, and
     * carried on to a document made from it, only the parts whose ids the parts by id say changed since looked at again
     * ([changedFrom]), never every part.
     */
    val linkedTo: Map<PartId, Set<PartId>> get() = linkedToMade.value

    @Transient private val linkedToMade = lazy {
        linkedToCarried?.let { (byId, linked) -> partsById.changedFrom(byId)?.let { linked.relinked(byId, partsById, it) } }
            ?: LinkedHashMap<PartId, MutableSet<PartId>>().also { of ->
                for (part in parts) part.link?.source?.let { of.getOrPut(it, ::LinkedHashSet) += part.id }
            }
    }

    // The parts by id and the parts linked to each, as found for the document this one was made from.
    @Transient internal var linkedToCarried: Pair<Map<PartId, Part>, Map<PartId, Set<PartId>>>? = null

    /**
     * Where this document's joints are those of another's with the joints of some parts taken out, as taking those parts
     * away takes them ([removingPart]): that list, the parts, and where the joints taken stood in it, said so that what
     * was found of the joints can be carried on without going through them.
     */
    @Transient internal var jointsTaken: JointsTaken? = null

    // Where this document's joints are another list's with more joined after them ([joining]): that list, and these.
    @Transient internal var jointsAddedTo: Pair<List<Joint>, List<Joint>>? = null

    // Whether the parts linked to each were found for this document: carried on only where they were.
    internal val linkedFound: Boolean get() = linkedToMade.isInitialized()

    // Whether the joints by part and the copies' patterns were found for this document: carried on only where they were.
    internal val jointsFound: Boolean get() = jointsByPartMade.isInitialized()
    internal val copiesFound: Boolean get() = patternOfCopyMade.isInitialized()

    // Where each part's place stands in [places], the last of a part; carried to the document [placing] makes.
    @Transient internal var placeIndexCarried: Map<PartId, Int>? = null

    internal val placeIndex: Map<PartId, Int> by lazy {
        placeIndexCarried ?: LinkedHashMap<PartId, Int>(2 * places.size).also { index ->
            for (at in places.indices) index[places[at].part] = at
        }
    }

    fun drawing(id: DrawingId): Drawing = drawingsById[id] ?: throw NoSuchElementException("no drawing $id")

    /** Adds an empty drawing of [part] with a new id; returns the document and the id. */
    fun addingDrawing(name: String, part: PartId): Pair<Document, DrawingId> {
        val id = DrawingId("D$nextDrawing")
        return copy(drawings = drawings + Drawing(id, name, part), nextDrawing = nextDrawing + 1) to id
    }

    /** The document with drawing [id] changed by [change], which keeps its id. */
    fun updatingDrawing(id: DrawingId, change: (Drawing) -> Drawing): Document = copy(
        drawings = drawings.map { drawing ->
            if (drawing.id == id) change(drawing).also { require(it.id == id) { "drawing $id cannot become ${it.id}" } } else drawing
        },
    )

    fun removingDrawing(id: DrawingId): Document = copy(drawings = drawings.filterNot { it.id == id })

    /**
     * Adds an empty part with a new id to [assembly], or to the document's own level; returns the document and the id.
     * The parts by id and their places among the parts found already are carried on, the part put in: an edit that
     * adds a part reads which parts changed from them (change isolation).
     */
    fun addingPart(name: String, assembly: AssemblyId? = null): Pair<Document, PartId> {
        val id = PartId("P$nextPart")
        val part = Part(id, name, assembly = assembly)
        return copy(parts = parts.appending(part), nextPart = nextPart + 1).also { added ->
            if (!partsMapped || id in partsById || partsById.size != parts.size) return@also
            added.partsCarried = partsById.edited(mapOf(id to part))
            if (partPlacesMade.isInitialized()) added.placesCarried = partPlaces.withPlace(id, parts.size)
            added.placesByPartCarried = placesByPart
            added.placeIndexCarried = placeIndex
            carryIndexesTo(added)
        } to id
    }

    /** The document with [id] changed by [change], which keeps its id. */
    fun updatingPart(id: PartId, change: (Part) -> Part): Document {
        val place = partPlaces[id] ?: return copy()
        fun changed(part: Part) = change(part).also { require(it.id == id) { "part $id cannot become ${it.id}" } }
        // Where ids repeat, every part of the id is changed.
        if (partPlaces.size != parts.size) return copy(parts = parts.map { if (it.id == id) changed(it) else it })
        val part = changed(parts[place])
        return copy(parts = parts.setting(place, part)).also { updated ->
            updated.placesCarried = partPlaces
            updated.placesByPartCarried = placesByPart
            updated.placeIndexCarried = placeIndex
            carryIndexesTo(updated)
            if (partsMapped) updated.partsCarried = partsById.edited(mapOf(id to part))
        }
    }

    /**
     * The document without part [id], and without the joints that hold it and where it was placed. Where each part's id
     * is its own, the part, its joints and its place are taken out of the lists where they stand, every other entry
     * shared ([removing]), and what is found by part is carried on, the part taken out, places after it renumbered as
     * they are asked for ([withoutPlace]): an edit that removes a part costs what that part does (change isolation).
     */
    fun removingPart(id: PartId): Document {
        val place = partPlaces[id]
        // Each part's id its own, and each copy in one pattern: then each stands at a place of its own.
        val alone = partPlaces.size == parts.size && placeIndex.size == places.size && (patterns.isEmpty() || patternIndex.alone)
        if (place == null || !alone) return removingPartFound(id)
        val held = jointsByPart[id].orEmpty()
        val at = placeIndex[id]
        val (patternsLeft, index) = patternsWithout(id)
        val removed = copy(
            parts = parts.removing(place),
            joints = held.sortedDescending().fold(joints) { all, joint -> all.removing(joint) },
            places = at?.let { places.removing(it) } ?: places,
            patterns = patternsLeft,
        )
        if (index != null) {
            removed.patternIndexCarried = patternsLeft to index
            removed.patternsCarried = patternsLeft to PatternsByCopy(patternsLeft, index)
        }
        if (partsMapped) removed.partsCarried = partsById.edited(mapOf(id to null))
        removed.placesByPartCarried = placesByPart.edited(mapOf(id to null))
        removed.placesCarried = partPlaces.withoutPlace(id)
        removed.placeIndexCarried = if (at == null) placeIndex else placeIndex.withoutPlace(id)
        carryJointsTo(removed, id, held)
        if (patterns.isEmpty()) removed.patternsCarried = patterns to patternOfCopy
        removed.levelsCarried = parametersByLevel
        if (linkedFound && partsMapped) removed.linkedToCarried = partsById to linkedTo
        return removed
    }

    // Carries to [removed], this document without part [id], the joints by part without its joints, which stood at
    // [held], and that it took them out.
    private fun carryJointsTo(removed: Document, id: PartId, held: List<Int>) {
        val taken = jointsTaken?.takeIf { it.left === joints }
        removed.jointsTaken = if (taken == null) {
            JointsTaken(joints, removed.joints, setOf(id), held.sorted().toIntArray())
        } else {
            JointsTaken(
                taken.from,
                removed.joints,
                taken.parts + id,
                held.fold(taken.at) { all, joint ->
                    all.with(taken.at.numberOf(joint))
                },
            )
        }
        val partners = held.flatMapTo(LinkedHashSet()) { listOf(joints[it].a.part, joints[it].b.part) }
        removed.jointsCarried = removed.joints to jointsByPart.withoutPlaces(id, partners)
    }

    /**
     * The patterns without part [id], found from where they stand ([patternIndex]): a pattern of it gone, its copies
     * left as instances, and it taken out of the pattern it is a copy in; with where they then stand, null where there
     * are none.
     */
    private fun patternsWithout(id: PartId): Pair<List<PartPattern>, PatternIndex?> {
        if (patterns.isEmpty()) return patterns to null
        var left = patterns
        var index = patternIndex
        for (place in index.sourcePlaces(id).sortedDescending()) {
            index = index.withoutPattern(place, left[place].copies.size)
            left = left.removing(place)
        }
        val pattern = index.patternPlace(id)
        val copy = index.copyPlace(id)
        if (pattern != null && copy != null) {
            left = left.setting(pattern, left[pattern].let { it.copy(copies = it.copies.removing(copy)) })
            index = index.withoutCopy(id)
        }
        return left to index
    }

    // [removingPart] where ids repeat, or a copy is in two patterns: every list gone through.
    private fun removingPartFound(id: PartId): Document = copy(
        parts = parts.filterNot { it.id == id },
        joints = joints.filterNot { it.a.part == id || it.b.part == id },
        places = places.filterNot { it.part == id },
        // A pattern of it goes, its copies left as instances; a copy of a pattern leaves it.
        patterns = patterns.filterNot {
            id in it.sources
        }.map { pattern -> pattern.copy(copies = pattern.copies.filterNot { it.part == id }) },
    ).also { removed ->
        if (!partsMapped || partsById.size != parts.size) return@also
        removed.partsCarried = partsById.edited(mapOf(id to null))
        removed.placesByPartCarried = placesByPart.edited(mapOf(id to null))
        if (linkedFound) removed.linkedToCarried = partsById to linkedTo
    }

    /** The document with its parameter [name], which every part can read, set to [expression]; added when it has none. */
    fun withParameter(name: String, expression: String): Document = copy(parameters = parameters.setting(name, expression))

    /** The names [part] gives its own parameters that the document gives one too. */
    fun collisions(part: PartId): Set<String> = part(part).parameters.map { it.name }.toSet() intersect parameters.map { it.name }.toSet()

    companion object {
        const val FORMAT = "dittocad"

        // Version 2 adds elements, a version 1 part being all the part's own features; version 3 adds sketches, version 4
        // sketches on faces; version 5 makes code features Kotlin scripts, and every file names its version; version 6
        // adds intersections, version 7 operations on code features, version 8 extrusions without end, version 9
        // press-pulls, version 10 construction planes and lines, sketches on them and extrusions up to them, and
        // version 11 parts: a document of several, and parameters of its own, an older file being one part, version 12
        // extrusions of some of a sketch's regions, version 13 a sketch's sizes where they were dragged to, and version 14
        // extrusions linked to a face by how it was made, and the outlines they keep when unlinked, version 15 blends:
        // fillets and chamfers on edges named by their faces, version 16 rays, planes through three points and
        // extrusions up to a face, version 17 revolves: a sketch's regions turned about an axis in its plane, version 18
        // lines held on one straight line in a sketch, version 19 angles between a sketch's lines, version 20
        // patterns, version 21 points held mirrored about a sketch's line, version 22 a sketch's curves held offset
        // from others, version 23 mirrors, version 24 patterns along a path, version 25 a sketch's construction curves,
        // which bound no region, version 26 adds, which earlier versions called joins, version 27 sketches within
        // sketches, sketches linked to faces that last, and links that unlink to frozen copies naming them, version 28
        // where each size on a volume was dragged to, version 30 cuts by a plane, version 31 construction points, version
        // 32 an element's priority, version 33 shells and drafts, version 34 patterns and mirrors of whole bodies, version
        // 35 construction planes on a face, version 36 cutting planes, which split the volumes they cross into derived
        // pieces, and press-pulls on one piece alone, version 37 solids imported from STEP files, version 38 where a
        // sketch's measured sizes were dragged to, version 29, landed after them, placements: an origin on parts, elements
        // and code volumes, version 39 features whose volumes go on apart, one per piece, and version 40 sweeps along a
        // path, version 41 scripts' type names: the cubic measure `VolumeMeasure`, what `volume(...)` gives `Volume`,
        // version 42 links made by snapping, version 43 blends of faces and whole volumes, every edge round each, and
        // version 44 imports of one solid each, placed where their file puts them and moved by an origin of their own,
        // version 45 colours a feature gives its volumes and faces, chosen over a file's own, version 48 the portion of
        // its path a sweep is carried along, version 49 one script type for volumes, `Volume`, where `box(...)` and a
        // Boolean gave `Solid`, version 50 the places a document shows its sizes to, version 51 sketch curves held on an
        // edge of the model, which they follow until unlinked, version 52 code features that read faces, version 53
        // equation curves in sketches, drawn by a formula from an anchor, version 54 flat faces turned about an edge,
        // version 55 faces turned about any line, an edge, a round face's axis, a construction line or X, Y or Z, and
        // version 56 faces held to another: parallel, at a distance, or in its plane, version 57 round faces held on an
        // axis, touching or at a size, version 58 joints between parts and where parts are placed, and version 59 stops
        // on how far parts slide or turn, version 60 joints perpendicular, tangent and fixed, and version 61 drawings: views
        // of a part on a sheet, made again from the part each time, with dimensions naming its edges; version 62
        // joint ends at a part's or an element's origin, version 63 stops held at a size between them, version 64 where
        // a drawing's dimension was dragged to, version 65 what a drawing's title block says, and version 67 the sketches a
        // code feature extrudes the regions of, bound to its sketch inputs; version 68 faces deleted from a solid, the gap healed,
        // and version 69 a blend that follows the edges its edges run on into smoothly; version 70 materials: what a feature's
        // volumes and faces look like, a base colour, how metallic and rough, a glow and an opacity, where 45 kept a colour;
        // version 71 an element's Combine children, on unless turned off, every element saved before kept apart as it was; version 72
        // rectangular patterns, a pattern's row repeated in a second direction; and version 73 linked instances, features then.
        // Version 74 volumes moved whole: rotated about a line and carried by three lengths. Version 75 construction lines
        // on a round face's axis, linked to the face, and lines fixed along any direction where one is unlinked. Version 76
        // circular patterns round a line the model gives: a round face's axis, a straight edge or a construction line.
        // Version 77 a sketch point held halfway along a line. Version 78 revolves about a line the model gives, as 76's
        // patterns repeat round one; version 79 spheres; version 80 selection groups kept with the document; version 81
        // moves that scale; version 82 placements, the move element gone; version 84 spheres as solids, the sphere kind
        // gone; version 85 an instance an element linked to its source, where 73's was a feature of its own. Version 83
        // sketch constraints between any two curves: circles or arcs touching, a line touching at its end, concentric,
        // and gaps. Version 86 assemblies
        // holding parts and assemblies, and parts and assemblies linked to their sources. Version 87 pattern copies unlinked
        // into features of their own. Version 89 text written in a sketch, its letters regions to sweep or a note only.
        // Version 90 features linked to their sources (88 was held for them). Version 91 elements locked. Version 92 volumes
        // placed reflected in a plane, as a mirror unlinked stands. Version 93 a turn about a line fixed where it lay.
        // Version 94 a construction point midway between corners, or at an edge's middle, following them. Version 95
        // ball joints. Version 96 parts imported from another document, linked to it. Version 98 sketches drawn in space,
        // held to the model's faces, edges and axes. Version 99 hinge and slider joints, with limits. Version 100 linear
        // and circular patterns in a sketch, their copies linked to what they copy. Version 101 a spline in a sketch,
        // of its own shape, taken from any edge of the model. Version 102 the piece of its edge's or offset's shape a
        // spline trimmed runs along. Version 103 a construction point at the centroid of faces, following them.
        // Version 104 patterns of parts, their copies linked instances placed from their sources. Version 105 patterns of
        // assemblies too, each copy an assembly instance moved by its step. Version 106 a pattern along a line on the model, a
        // straight edge, a construction line or a round face's axis, following it.
        // Version 107 mirrors of parts: a part's linked mirror image. Version 108 mirrors of assemblies, an assembly
        // instance's link reflected. Version 109 a part made reflected, a mirror image unlinked.
        // Version 110 a face move of several faces, each along its own normal by the one distance.
        // Version 111 parts and assemblies in one order at each level, as their rows are dragged. Version 112 a part's
        // overlaps with other parts ignored. Version 113 one location and one rotation for every element and volume, each
        // with an origin of its own, in place of origins, angles and placements; a part's origin folded into where each of
        // its instances is placed. Version 114 a fillet or chamfer that acts on some volumes alone, as Clone for each
        // interaction splits it into a linked copy for each volume. Version 115 a face turn folded into what made the face.
        // Version 116 a construction plane at an angle about a line. Version 117 the Turns of faces made before folded
        // into what made each face as the file is read. Version 118 the document's overlap warning threshold, and an
        // assembly's overlaps ignored. Version 119 a chain of linked edges a fillet or chamfer picked whole, found again on
        // the volume the features before it leave. Version 120 a point part way along an edge or between two points,
        // and a line normal to a line at a point. Version 121 a turn of a face about a line in numbers read in its
        // element's own coordinates, as it is written, so it goes where its element goes. Version 122 a link to the
        // centre of a round edge, which follows the round. Version 123 a face's rotation an attribute, never an element.
        // Version 124 a link standing off its place by a distance; a face in another's plane or at a distance from it a
        // link. Version 125 a parameter drivable or locked, locked where
        // it does not say. Version 126 a face's location an attribute beside its rotation; a face
        // parallel, concentric or tangent to another a link, never an element; no radius or diameter of a face kept apart.
        // Version 127 parameters of an assembly, read by every part in it. Version 128 a feature acting on a composite's
        // joined solid made after the composite. Version 129 a blend's halves a cut
        // divided, each linked to its size or unlinked with its own. Version 130 a material's emissive intensity, its glow
        // that many times its colour, 1 where it does not say. Version 131 a sweep's path either a sketch's curves or the
        // part's edges, said by its kind; one before it was a sketch's curves. Version 133 a volume and a part lockable,
        // as an element is; unlocked where it does not say. Version 134 no blend with a switch for the edges its own run on
        // into smoothly: each such edge named. Version 137 a plane or line frozen in numbers written in the coordinates
        // of the element it stands in, so it goes where that element goes. Version 138 an element acting with its volume
        // as a cut, an add or an intersection of the volumes it meets; a new volume of its own where it does not say.
        // Version 139 a chamfer's two distances, the second blank where it equals the first; a file before it has every
        // chamfer's equal. Version 140 a construction plane, line or point that found its own place on the model a plain
        // one held there by links. Version 141 a plane or line frozen from nothing, through typed points or at a typed
        // angle, a plain one. Neither is converted on open: files in the repository are written in the form itself.
        // Version 142 an extrusion's regular polygon, by its radius, sides and angle. Version 143 a polygon no longer held
        // regular, its walls' lengths. Version 144 a sketch's points flat or free, in one list; its points and lines held to
        // the model by ordinary links; no space block. Version 145 a parameter's optional min and max. Version 146 a
        // document's overlaps ignored. Version 147 files YAML, never JSON (a JSON file is YAML and reads as before), and a
        // project's own file saying so; no new kind. Version 148 a draft's neutral plane the plane of a flat face it names
        // (`neutral`), an attribute of the same element; absent, the principal plane as before. Version 149 a shell's
        // walls going `inward`, `outward` or both, attributes of the same element; absent, inward as before. Version 150
        // an edge reference's `near` point, which of several edges between its two faces it names; absent, all of them.
        // Version 151 a loft, a volume through several profiles: a new kind (docs/decisions.md, 2026-11-30).
        // Version 152 a draft's neutral plane a plane reference (`plane`), as a mirror's and a cut's is: a principal
        // plane through a point, a construction plane or a flat face, followed through a link; no `origin`, no `neutral`.
        // Version 153 a pattern along a path naming the path as a sweep does (`path`): curves of a sketch or edges of a solid.
        // Version 154 keeps the material name and density of an imported part.
        const val VERSION = 154

        /** The overlap warning threshold a document has until it is set: every overlap is warned of. */
        const val NO_THRESHOLD = "0 mm"

        /**
         * The fewest places a length is shown to, in millimetres, and the places a drag or a new dimension writes it to:
         * four, so a thou, 0.0254 mm, and every multiple of one shows exactly and a micrometre with room to spare (owner
         * reports 317 and 353: three made 25.4254 mm read 25.425).
         */
        const val DECIMALS = 4

        /** The most places a length is shown to, in millimetres: the nanometre's, as finely as the kernel's places hold. */
        const val MOST_DECIMALS = 6

        /** A document of [part] alone, without parameters of its own. */
        fun of(part: Part): Document = Document(
            parts = listOf(part),
            nextPart = part.id.ordinal.let {
                if (it ==
                    Int.MAX_VALUE
                ) {
                    2
                } else {
                    it + 1
                }
            },
        )
    }
}

/** These parameters with [name] set to [expression], drivable or locked as it was, added at the end when none has that name. */
internal fun List<Parameter>.setting(name: String, expression: String): List<Parameter> = if (any { it.name == name }) {
    map { if (it.name == name) it.copy(expression = expression) else it }
} else {
    this + Parameter(name, expression)
}

/**
 * These parts linked to each part, found where the parts by id were [was], as they are where they are [now], the parts
 * [changed] between them alone looked at: each linked elsewhere, or no longer, taken from its source's and put in its new one's.
 */
private fun Map<PartId, Set<PartId>>.relinked(
    was: Map<PartId, Part>,
    now: Map<PartId, Part>,
    changed: Set<PartId>,
): Map<PartId, Set<PartId>> {
    val edits = LinkedHashMap<PartId, Set<PartId>>()
    for (id in changed) {
        val (before, after) = was[id]?.link?.source to now[id]?.link?.source
        if (before == after) continue
        before?.let { edits[it] = (edits[it] ?: this[it].orEmpty()) - id }
        after?.let { edits[it] = (edits[it] ?: this[it].orEmpty()) + id }
    }
    return if (edits.isEmpty()) this else edited(edits)
}

/** [left], the joints of [from] less those of [parts], which stood at [at] among them, in order. */
internal class JointsTaken(val from: List<Joint>, val left: List<Joint>, val parts: Set<PartId>, val at: IntArray)

/** The radius [profile] is drawn round, a circle's or a polygon's corners'; null for one drawn otherwise. */
fun radiusOf(profile: ProfileDefinition): String? = when (profile) {
    is ProfileDefinition.Circle -> profile.radius
    is ProfileDefinition.Polygon -> profile.radius
    else -> null
}

/** [profile] drawn round [radius], where it is drawn round one; any other as it is. */
fun withRadius(profile: ProfileDefinition, radius: String): ProfileDefinition = when (profile) {
    is ProfileDefinition.Circle -> profile.copy(radius = radius)
    is ProfileDefinition.Polygon -> profile.copy(radius = radius)
    else -> profile
}
