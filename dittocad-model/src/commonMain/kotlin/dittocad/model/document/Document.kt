package dittocad.model.document

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** A feature's identity: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class FeatureId(val value: String) : Comparable<FeatureId> {
    /** The number in the id, so F10 sorts after F9. */
    private val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: FeatureId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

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
 * only, those it and its elements make; the features around it act on those bodies as on any other. The part itself
 * is the element with no id, so [parent] null means the part. [priority] orders it among the features and elements
 * beside it, as a feature's does: lower first, where dependencies leave a choice. Everything made in it stands at its
 * [origin], three lengths from the origin of what holds it: moving the origin moves all of it as it is.
 */
@Serializable
data class Element(
    val id: ElementId,
    val name: String,
    val parent: ElementId? = null,
    val priority: Int = 0,
    val origin: List<String> = AT_ORIGIN,
)

/** Three lengths of nothing: an origin where what holds it has its own. */
val AT_ORIGIN = listOf("0 mm", "0 mm", "0 mm")

/** A body's identity: the feature that made it, and for a program, the name it declared the body under. */
@Serializable
@JvmInline
value class BodyId(val value: String) : Comparable<BodyId> {
    val creator: FeatureId get() = FeatureId(value.substringBefore('/'))

    override fun compareTo(other: BodyId): Int = compareValuesBy(this, other, { it.creator }, { it.value })

    override fun toString(): String = value

    companion object {
        fun of(feature: FeatureId, declared: String? = null): BodyId = BodyId(declared?.let { "${feature.value}/$it" } ?: feature.value)
    }
}

/**
 * A parameter of a part or of its document, written as an expression of units and other parameters: `40 mm`,
 * `width / 2`. A document's parameters can be read by every part's expressions; a part's own only by its own.
 */
@Serializable
data class Parameter(val name: String, val expression: String)

/** The named construction planes an extrusion can be drawn on. */
@Serializable
enum class SketchPlane { XY, XZ, YZ }

/** A closed profile with dimensions as expressions. */
@Serializable
sealed interface ProfileDefinition {
    /** A rectangle with one corner at the sketch origin. */
    @Serializable
    @SerialName("rectangle")
    data class Rectangle(val width: String, val height: String) : ProfileDefinition

    /** A circle centred on the sketch origin. */
    @Serializable
    @SerialName("circle")
    data class Circle(val radius: String) : ProfileDefinition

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
 * A plane frozen as numbers in millimetres: through [origin], with x axis [x] and normal [normal]; [from] is the link it
 * was read through, when it was one.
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
     * Keeps of each target only the volume it shares with the feature's volume: a target sharing none is used up. The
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
    val isPlane: Boolean get() = this !is Line && this !is Point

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
    data class OnFace(val link: FaceLink, override val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : Datum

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

    /** A profile on a plane, offset to [origin], swept along the plane's normal as far as its [extent]: [distance], or without end. */
    @Serializable
    @SerialName("extrude")
    data class Extrude(
        val profile: ProfileDefinition,
        val distance: String,
        val plane: SketchPlane = SketchPlane.XY,
        val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        override val operation: Operation = Operation.NewBody,
        val extent: Extent = Extent.Distance,
    ) : FeatureDefinition

    /**
     * A Kotlin script whose `param` declarations become parameters and whose `body` declarations become bodies, or, for
     * an [operation] other than a new body, together the volume it cuts, adds to or intersects its targets with. What it
     * makes stands at [origin], the script's own zero, so moving the origin moves what it makes as it is.
     */
    @Serializable
    @SerialName("code")
    data class Code(val source: String, override val operation: Operation = Operation.NewBody, val origin: List<String> = AT_ORIGIN) :
        FeatureDefinition

    /**
     * A face of a body pushed or pulled along its outward normal by [distance], out for a positive distance and in for a
     * negative one: the face itself moves, the faces round it stretching or shrinking to meet it, nothing added and nothing
     * cut, as far as the faces round it allow. [face] names one piece of a
     * face a later feature split, by that piece's own name, or the whole face, by the name all its pieces keep. Where
     * [body] is named, only that body's faces move: an edit of its own on one piece of a split, whose faces share their
     * names with the other pieces'.
     */
    @Serializable
    @SerialName("press-pull")
    data class FaceMove(val face: FaceReference, val distance: String, val body: BodyId? = null) : FeatureDefinition

    /**
     * Copies of the volume feature [source] made or acted with, or of [body] as every other feature leaves it where one
     * is named ([source] made it), [count] in all with the source's own, each moved one more step of [placement] than
     * the last, acting as [operation] says: new bodies, or added to, cut from or intersected with the bodies they meet.
     */
    @Serializable
    @SerialName("pattern")
    data class Pattern(
        val source: FeatureId,
        val placement: Placement,
        val count: String = "2",
        override val operation: Operation = Operation.NewBody,
        val body: BodyId? = null,
    ) : FeatureDefinition

    /**
     * The volume feature [source] made or acted with, or [body] as every other feature leaves it where one is named
     * ([source] made it), reflected in [plane], acting as [operation] says: a new body, or added to, cut from or
     * intersected with the bodies it meets.
     */
    @Serializable
    @SerialName("mirror")
    data class Mirror(
        val source: FeatureId,
        val plane: PlaneReference = PlaneReference.Principal(),
        override val operation: Operation = Operation.NewBody,
        val body: BodyId? = null,
    ) : FeatureDefinition

    /**
     * A sketch's regions turned [angle] about [axis], a line in the sketch's plane: a full turn closes on itself, less
     * leaves the profile as a face at each end. What the turn sweeps is the feature's volume, made, cut, added or
     * intersected as [operation] says.
     */
    @Serializable
    @SerialName("revolve")
    data class Revolve(
        val profile: ProfileDefinition,
        val axis: RevolveAxis = RevolveAxis.OfSketch(SketchDirection.Y),
        val angle: String = "360 deg",
        override val operation: Operation = Operation.NewBody,
    ) : FeatureDefinition

    /**
     * A sketch's regions carried along [path], kept square to it: along each line of the path they move straight, and
     * round each arc they turn about its centre. An open path starts or ends on the regions' plane and a closed one
     * crosses it, square to it there. What they sweep is the feature's volume, made, cut, added or intersected as
     * [operation] says. [portion] is how much of the path's length they are carried along from its start, a number
     * above 0 and at most 1, as typed: 1, the whole of it, unless given.
     */
    @Serializable
    @SerialName("sweep")
    data class Sweep(
        val profile: ProfileDefinition,
        val path: PathReference,
        override val operation: Operation = Operation.NewBody,
        val portion: String = "1",
    ) : FeatureDefinition

    /**
     * The bodies the faces [open] lie on, and the [bodies] named, hollowed to walls [thickness] thick: what lies within
     * that of their outside kept, the rest cut away, and the faces [open] taken off so the hollow opens through them.
     */
    @Serializable
    @SerialName("shell")
    data class Shell(val thickness: String, val open: List<FaceReference> = emptyList(), val bodies: List<BodyId> = emptyList()) :
        FeatureDefinition

    /**
     * The faces [faces] tilted by [angle] for pulling from a mould: each turned about where it crosses the neutral plane,
     * the principal [plane] through [origin], so its body narrows along the plane's normal, or against it where
     * [flipped]. Flat faces and round ones about the pull draft; a hole widens.
     */
    @Serializable
    @SerialName("draft")
    data class Draft(
        val faces: List<FaceReference>,
        val angle: String = "3 deg",
        val plane: SketchPlane = SketchPlane.XY,
        val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        val flipped: Boolean = false,
    ) : FeatureDefinition

    /**
     * Rounds or bevels [edges] of the volumes they lie on, every edge round each of [faces], and every edge of each of
     * [bodies]: a fillet of radius [size], or a chamfer [size] back along each face. Each edge is named by the two faces
     * it lies between, so every piece of it those faces share is blended, however the features after them split it; a
     * face and a volume are kept as themselves, so the edges blended follow them as they change (report 287).
     */
    @Serializable
    @SerialName("blend")
    data class Blend(
        val edges: List<EdgeReference>,
        val size: String,
        val shape: BlendShape = BlendShape.FILLET,
        val faces: List<FaceReference> = emptyList(),
        val bodies: List<BodyId> = emptyList(),
    ) : FeatureDefinition

    /**
     * Cuts its targets with [plane], a plane parallel to the model's, a construction plane or a flat face, which it
     * follows: what lies in front of it, along its normal, is cut away, and what lies behind it kept, or the other way
     * where [flipped]. Its targets are the bodies the side cut away meets, as a cut's are those its volume meets, unless
     * its [operation]'s scope says otherwise.
     */
    @Serializable
    @SerialName("plane-cut")
    data class PlaneCut(val plane: PlaneReference, val flipped: Boolean = false, override val operation: Operation.Cut = Operation.Cut()) :
        FeatureDefinition

    /**
     * Construction geometry without bounds: it makes no body, and is there for sketches and extents to use. A plane that
     * is [cutting] also splits the volumes it crosses into the pieces it leaves on each side.
     */
    @Serializable
    @SerialName("construction")
    data class Construction(val datum: Datum, val cutting: Cutting? = null) : FeatureDefinition

    /** A sketch: it makes no body itself, and the features that sweep its regions do. */
    @Serializable
    @SerialName("sketch")
    data class Sketch(val sketch: SketchDefinition) : FeatureDefinition

    /**
     * The solids of a STEP file, [step] its text as it was read, each a new volume named as the file names it, its faces
     * keeping the file's names under the feature's own. [file] is the name it was read from. A file opened since version
     * 44 is one solid to a feature: [step] that solid alone, as [StepSplit][dittocad.exchange.step.StepSplit] keeps it,
     * [placing] the motion the file's assemblies put it in place by (the rows of its matrix, each with its move), and
     * [origin] where it is moved to from there, three lengths, as a script's volumes are. Such a solid is the feature's
     * own volume, named as the feature is; a feature without [placing] holds a whole file, each solid named as it names it.
     */
    @Serializable
    @SerialName("imported")
    data class Imported(
        val file: String,
        val step: String,
        val placing: List<Double>? = null,
        val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    ) : FeatureDefinition {
        override fun toString(): String =
            "Imported(file=$file, step=${step.length} characters #${step.hashCode()}, placing=$placing, origin=$origin)"
    }
}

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

/** The definition with [operation] in place of its own; a sketch, a press-pull or a blend, which take none, stay as they are. */
fun FeatureDefinition.withOperation(operation: Operation): FeatureDefinition = when (this) {
    is FeatureDefinition.Extrude -> copy(operation = operation)
    is FeatureDefinition.Code -> copy(operation = operation)
    is FeatureDefinition.Revolve -> copy(operation = operation)
    is FeatureDefinition.Sweep -> copy(operation = operation)
    is FeatureDefinition.Pattern -> copy(operation = operation)
    is FeatureDefinition.Mirror -> copy(operation = operation)
    // A cut by a plane only cuts: another operation leaves it as it is.
    is FeatureDefinition.PlaneCut -> (operation as? Operation.Cut)?.let { copy(operation = it) } ?: this
    is FeatureDefinition.Sketch, is FeatureDefinition.FaceMove, is FeatureDefinition.Blend, is FeatureDefinition.Construction,
    is FeatureDefinition.Shell, is FeatureDefinition.Draft, is FeatureDefinition.Imported,
    -> this
}

/** The bodies the feature acts on: an operation's targets, or a cutting plane's; null for a feature that acts on none. */
val FeatureDefinition.targets: TargetScope?
    get() = operation?.targets ?: (this as? FeatureDefinition.Construction)?.cutting?.targets

/** The definition acting on [scope]: an operation's targets, or a cutting plane's; one that acts on none stays as it is. */
fun FeatureDefinition.withTargets(scope: TargetScope): FeatureDefinition = when {
    operation != null -> withOperation(checkNotNull(operation).withTargets(scope))
    this is FeatureDefinition.Construction && cutting != null -> copy(cutting = cutting.copy(targets = scope))
    else -> this
}

/** A plane a feature reads: the plane a mirror reflects in, or a cut by a plane cuts with. */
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

/** The body a pattern or a mirror repeats whole, as the other features leave it; null where it repeats a feature's volume. */
val FeatureDefinition.repeatedBody: BodyId?
    get() = when (this) {
        is FeatureDefinition.Pattern -> body
        is FeatureDefinition.Mirror -> body
        else -> null
    }

/** The feature whose volume a pattern or a mirror repeats; null for any other. */
val FeatureDefinition.repeated: FeatureId?
    get() = when (this) {
        is FeatureDefinition.Pattern -> source
        is FeatureDefinition.Mirror -> source
        else -> null
    }

/** How a pattern places its copies, each one more step on from the last. */
@Serializable
sealed interface Placement {
    /** Each a further [spacing] along [axis], against it for a negative spacing. */
    @Serializable
    @SerialName("along")
    data class Along(val axis: Axis = Axis.X, val spacing: String = "10 mm") : Placement

    /**
     * Round the line along [axis] through [origin]: spread evenly round a whole turn, or over less from the source to the
     * last copy, [angle] in all.
     */
    @Serializable
    @SerialName("around")
    data class Around(val axis: Axis = Axis.Z, val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"), val angle: String = "360 deg") :
        Placement

    /**
     * Along the path [curves] of sketch [sketch] make, meeting end to end, from the free end the first listed has, or
     * from the other end where [reversed]: spread evenly over the whole path, round a closed one sharing it, or over
     * less from the source to the last copy, [distance] along it. Each copy moves as the path's start would to its
     * place; where [follows], it also turns there about the sketch's normal as the path has turned from its start.
     */
    @Serializable
    @SerialName("path")
    data class Path(
        val sketch: FeatureId,
        val curves: List<SketchCurveId>,
        val distance: String? = null,
        val reversed: Boolean = false,
        val follows: Boolean = false,
    ) : Placement
}

/** The path [curves] of sketch [sketch] make, meeting end to end: lines and arcs, or one circle. */
@Serializable
data class PathReference(val sketch: FeatureId, val curves: List<SketchCurveId>)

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
}

/** One of a sketch's own axes, in its plane. */
@Serializable
enum class SketchDirection {
    @SerialName("x")
    X,

    @SerialName("y")
    Y,
}

/** An edge of the part by the two faces it lies between, each by the name its feature gave it, as `F1.top` and `F1.side0`. */
@Serializable
data class EdgeReference(val first: FaceReference, val second: FaceReference)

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
 * as an extrusion of separate regions or a cut through a volume, goes on as one derived volume per piece. [colour] is
 * the colour of the volumes it makes, as `#rrggbb`, and [faceColours] those of faces by their names, chosen by the user
 * over what a file or the view gives them; none of them is kept where none was chosen.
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
    val colour: String? = null,
    val faceColours: Map<String, String> = emptyMap(),
)

/**
 * Where a size on the model was dragged to: its text this far from the middle of what it measures, in millimetres along
 * the model's axes, so it moves with what it measures. A place on the screen, never a size, so not exact.
 */
@Serializable
data class SizeAt(val x: Double, val y: Double, val z: Double)

/**
 * A part of a [Document]: its own parameters, its features and the elements they are composed into, evaluated on its
 * own with the document's parameters in scope. The order features evaluate in is derived, never stored. It stands at
 * its [origin] among the document's parts: everything in it is placed from there.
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
    val origin: List<String> = AT_ORIGIN,
) {
    // Features by id, found once a part however many are looked up: a part of a thousand features is asked per volume
    // and per face.
    private val featuresById: Map<FeatureId, Feature> by lazy { features.asReversed().associateBy { it.id } }

    fun feature(id: FeatureId): Feature = featuresById[id] ?: throw NoSuchElementException("no feature $id")

    /** The feature [id], or null where the part has none. */
    fun featureOrNull(id: FeatureId?): Feature? = id?.let(featuresById::get)

    fun element(id: ElementId): Element = elements.first { it.id == id }

    /** Adds a feature with a new id to [element], or to the part when that is null; returns the part and the id. */
    fun adding(name: String, definition: FeatureDefinition, priority: Int = 0, element: ElementId? = null): Pair<Part, FeatureId> {
        val id = FeatureId("F$nextFeature")
        return copy(features = features + Feature(id, name, definition, priority, element = element), nextFeature = nextFeature + 1) to id
    }

    /** Adds an empty element with a new id to [parent], or to the part when that is null; returns the part and the id. */
    fun addingElement(name: String, parent: ElementId? = null): Pair<Part, ElementId> {
        val id = ElementId("E$nextElement")
        return copy(elements = elements + Element(id, name, parent), nextElement = nextElement + 1) to id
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

    fun updating(id: FeatureId, change: (Feature) -> Feature): Part = copy(features = features.map { if (it.id == id) change(it) else it })

    /** The part with its own parameter [name] set to [expression], added when it has none of that name. */
    fun withParameter(name: String, expression: String): Part = copy(parameters = parameters.setting(name, expression))
}

/**
 * A document: an assembly of [parts], each evaluated on its own, and the [parameters] every part's expressions can read.
 * A part's own parameter of the same name as one of the document's is a clash: inside that part its own value applies,
 * and evaluating the part reports the clash.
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
     * the micrometre's three (owner report 317). A larger unit shows as many more as it needs to say as much.
     */
    val decimals: Int = DECIMALS,
) {
    fun part(id: PartId): Part = parts.first { it.id == id }

    /** Adds an empty part with a new id; returns the document and the id. */
    fun addingPart(name: String): Pair<Document, PartId> {
        val id = PartId("P$nextPart")
        return copy(parts = parts + Part(id, name), nextPart = nextPart + 1) to id
    }

    /** The document with [id] changed by [change], which keeps its id. */
    fun updatingPart(id: PartId, change: (Part) -> Part): Document = copy(
        parts = parts.map { part ->
            if (part.id == id) change(part).also { require(it.id == id) { "part $id cannot become ${it.id}" } } else part
        },
    )

    fun removingPart(id: PartId): Document = copy(parts = parts.filterNot { it.id == id })

    /** The document with its parameter [name], which every part can read, set to [expression]; added when it has none. */
    fun withParameter(name: String, expression: String): Document = copy(parameters = parameters.setting(name, expression))

    /** The names [part] gives its own parameters that the document gives one too. */
    fun clashes(part: PartId): Set<String> = part(part).parameters.map { it.name }.toSet() intersect parameters.map { it.name }.toSet()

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
        // Boolean gave `Solid`, version 50 the places a document shows its sizes to, and version 51 sketch curves held on an
        // edge of the model, which they follow until unlinked.
        const val VERSION = 51

        /** The fewest places a length is shown to, in millimetres: the micrometre's. */
        const val DECIMALS = 3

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

/** These parameters with [name] set to [expression], added at the end when none has that name. */
private fun List<Parameter>.setting(name: String, expression: String): List<Parameter> =
    if (any { it.name == name }) map { if (it.name == name) Parameter(name, expression) else it } else this + Parameter(name, expression)
