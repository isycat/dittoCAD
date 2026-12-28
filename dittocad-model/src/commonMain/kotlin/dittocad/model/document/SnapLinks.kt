package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A link made by snapping (report 289): [handle] keeps reaching [to], moved the way it was snapped there, as what it
 * reaches moves or changes; standing [offset] off it along the handle, a length, where one is given, as a face held at a
 * distance from another (format 124). Every dependency of one attribute on another is a link like this.
 */
@Serializable
data class SnapLink(val handle: SnappedHandle, val to: Anchor, val offset: String = "") {
    /** A full location along an edge or between two places takes a share, not a distance. */
    val along: Boolean
        get() = handle.of is HandleOwner.Feature && handle.names == HandleNames.LOCATION && (to is Anchor.OnEdge || to is Anchor.Between)
}

/**
 * The handle a snap moved, found again by what owns it in part [part] and its [names]: one name for an arrow or a face's
 * handle, the move handle's three for its origin taken across the view. A point to point snap from elsewhere on what
 * moves holds that point instead: [from] is where it stands from the origin, in millimetres in the mover's own axes.
 */
@Serializable
data class SnappedHandle(val part: PartId, val of: HandleOwner, val names: List<String>, val from: List<Double> = emptyList())

/**
 * What a handle belongs to: a feature, an element's placement, a face's location and rotation (format 126), or the
 * part's own place among the document's parts.
 */
@Serializable
sealed interface HandleOwner {
    @Serializable
    @SerialName("feature")
    data class Feature(val feature: FeatureId) : HandleOwner

    @Serializable
    @SerialName("element")
    data class Element(val element: ElementId) : HandleOwner

    /** A face's own place, its location and rotation, wherever they are held; on [body] alone where it is named. */
    @Serializable
    @SerialName("face")
    data class Face(val face: FaceReference, val body: BodyId? = null) : HandleOwner

    @Serializable
    @SerialName("part")
    data object Part : HandleOwner
}

/** A place on the model of part [part] that lasts through edits, named by the faces it lies on. */
@Serializable
sealed interface Anchor {
    val part: PartId

    /** The faces it is found by. */
    val faces: List<FaceLink>

    /** The corner where [faces] meet; of several, the one nearest [near], where it was snapped to. */
    @Serializable
    @SerialName("corner")
    data class Corner(override val part: PartId, override val faces: List<FaceLink>, val near: List<Double>) : Anchor

    /**
     * The point [along] the edge two faces [faces] share, as a share of its length from its start; of the pieces a cut
     * left of it, on the one nearest [near], where it was snapped to.
     */
    @Serializable
    @SerialName("edge")
    data class OnEdge(override val part: PartId, override val faces: List<FaceLink>, val along: Double, val near: List<Double>) : Anchor

    /**
     * The centre of the circle or arc edge two faces [faces] share; of several, the one whose centre is nearest [near],
     * where it was snapped to: it follows the round as it moves or its size changes (report 630).
     */
    @Serializable
    @SerialName("centre")
    data class Centre(override val part: PartId, override val faces: List<FaceLink>, val near: List<Double>) : Anchor

    /** The point of [face] at its surface parameters [at], or the origin of its round [axis]. */
    @Serializable
    @SerialName("face")
    data class OnFace(override val part: PartId, val face: FaceLink, val at: List<Double>, val axis: Boolean = false) : Anchor {
        override val faces: List<FaceLink> get() = listOf(face)
    }

    /** The point [at], in millimetres, on the principal plane [plane], which never moves. */
    @Serializable
    @SerialName("plane")
    data class OnPlane(override val part: PartId, val plane: SketchPlane, val at: List<Double>) : Anchor {
        override val faces: List<FaceLink> get() = emptyList()
    }

    /**
     * Construction [feature] of part [part] where it stands: a point at itself, a plane or a line at its origin; facing,
     * a plane's normal or a line's way. It follows the construction as that moves and turns.
     */
    @Serializable
    @SerialName("construction")
    data class Construction(override val part: PartId, val feature: FeatureId) : Anchor {
        override val faces: List<FaceLink> get() = emptyList()
    }

    /**
     * The point [share] of the way from the first of [ends] to the second, midway by default; facing, the way from the
     * first to the second.
     */
    @Serializable
    @SerialName("between")
    data class Between(override val part: PartId, val ends: List<Anchor>, val share: Double = HALF) : Anchor {
        override val faces: List<FaceLink> get() = ends.flatMap { it.faces }.distinct()
    }

    /** The centroid of [of] taken together, by area: faces, each found in every piece later features split it into. */
    @Serializable
    @SerialName("centroid")
    data class Centroid(override val part: PartId, val of: List<FaceLink>) : Anchor {
        override val faces: List<FaceLink> get() = of.distinct()
    }

    /**
     * Where the lines and planes [places] name meet: two lines, a line and a plane, or three planes, at a point; facing,
     * the way two planes meet along.
     */
    @Serializable
    @SerialName("meeting")
    data class Meeting(override val part: PartId, val places: List<Anchor>) : Anchor {
        override val faces: List<FaceLink> get() = places.flatMap { it.faces }.distinct()
    }

    /** The point [point] of sketch [sketch] as it is solved, where the sketch lies. */
    @Serializable
    @SerialName("sketched")
    data class Sketched(override val part: PartId, val sketch: FeatureId, val point: SketchPointId) : Anchor {
        override val faces: List<FaceLink> get() = emptyList()
    }

    /** Facing, the way square to the ways of the first two of [places]; the point of the first. */
    @Serializable
    @SerialName("square")
    data class Square(override val part: PartId, val places: List<Anchor>) : Anchor {
        override val faces: List<FaceLink> get() = places.flatMap { it.faces }.distinct()
    }

    /**
     * The plane halfway between the first two of [places], planes that cross or lie side by side: through where they
     * cross, nearest the middle of the two; facing, its normal. Planes that cross have two such, square to each other:
     * the one facing between their ways, the second's turned about where [opposed].
     */
    @Serializable
    @SerialName("halfway")
    data class Halfway(override val part: PartId, val places: List<Anchor>, val opposed: Boolean = false) : Anchor {
        override val faces: List<FaceLink> get() = places.flatMap { it.faces }.distinct()
    }

    /**
     * Facing, the way of [from] taken square to the way of [about], then turned about that way by the angle its link's
     * offset gives (a plane at an angle about a line); the point of [about].
     */
    @Serializable
    @SerialName("turned")
    data class Turned(override val part: PartId, val from: Anchor, val about: Anchor) : Anchor {
        override val faces: List<FaceLink> get() = (from.faces + about.faces).distinct()
    }
}

private const val HALF = 0.5

/** The construction features [this] place is named by, itself or the places it is made from. */
val Anchor.constructionRead: Set<FeatureId> get() = named.filterIsInstance<Anchor.Construction>().mapTo(LinkedHashSet()) { it.feature }

/** The sketches [this] place is named by, itself or the places it is made from. */
val Anchor.sketchesRead: Set<FeatureId> get() = named.filterIsInstance<Anchor.Sketched>().mapTo(LinkedHashSet()) { it.sketch }

/** The places [this] is made from, itself where it is made from none. */
private val Anchor.named: List<Anchor> get() = when (this) {
    is Anchor.Between -> ends.flatMap { it.named }
    is Anchor.Meeting -> places.flatMap { it.named }
    is Anchor.Square -> places.flatMap { it.named }
    is Anchor.Halfway -> places.flatMap { it.named }
    is Anchor.Turned -> from.named + about.named
    else -> listOf(this)
}

/** This place found by [to] wherever it was found by [from]: the faces a corner or an edge lies on, or the face it is on. */
fun Anchor.relinked(from: FaceLink, to: FaceLink): Anchor = when (this) {
    is Anchor.Corner -> copy(faces = faces.map { it.relinked(from, to) })
    is Anchor.OnEdge -> copy(faces = faces.map { it.relinked(from, to) })
    is Anchor.Centre -> copy(faces = faces.map { it.relinked(from, to) })
    is Anchor.OnFace -> copy(face = face.relinked(from, to))
    is Anchor.OnPlane, is Anchor.Construction, is Anchor.Sketched -> this
    is Anchor.Between -> copy(ends = ends.map { it.relinked(from, to) })
    is Anchor.Centroid -> copy(of = of.map { it.relinked(from, to) })
    is Anchor.Meeting -> copy(places = places.map { it.relinked(from, to) })
    is Anchor.Square -> copy(places = places.map { it.relinked(from, to) })
    is Anchor.Halfway -> copy(places = places.map { it.relinked(from, to) })
    is Anchor.Turned -> copy(from = this.from.relinked(from, to), about = about.relinked(from, to))
}

/**
 * The document with [link] made: one already made for any of the same numbers, an arrow of its handle, is replaced. An
 * angle, a distance or a share construction measures from the link's place is the construction's own.
 */
fun Document.linkingSnap(link: SnapLink): Document {
    val cleared = snapLinks.filter { it.handle overlaps link.handle }.fold(this, Document::unlinkingSnap)
    val own = cleared.constructionHeldBy(link)?.let(link::measureOf) != null
    val made = if (own) link.copy(offset = "") else link
    return cleared.measuring(link, link.offset).let { it.copy(snapLinks = it.snapLinks + made) }
}

private infix fun SnappedHandle.overlaps(other: SnappedHandle) = part == other.part && of == other.of && names.any { it in other.names }

/** The document without [link]: what it moved stays where it is now, measured from nothing. */
fun Document.unlinkingSnap(link: SnapLink): Document = measuring(link, "").copy(snapLinks = snapLinks - link)

/** The links made by snapping a handle of [owner] of part [part], looked up. */
fun Document.snapLinksOf(part: PartId, owner: HandleOwner): List<SnapLink> = linksByOwner[part to owner].orEmpty()

/** The names a link made by snapping knows its handles by, which the model reads where it solves the link itself. */
object HandleNames {
    /** An extrusion's end, which its distance moves, and a face moved by an extension or cut. */
    const val DISTANCE = "Distance"

    /** A rectangle's far sides, which its width and its height move. */
    const val WIDTH = "Width"
    const val HEIGHT = "Height"

    /** A rectangle's near sides, at its origin, which move its origin and its width or height together. */
    const val WIDTH_START = "Width from the start"
    const val HEIGHT_START = "Height from the start"

    /** A circle's side, which its radius moves out from its axis. */
    const val RADIUS = "Radius"

    /** A face's rotation, or a thing's own Z, as a parallel link drives it: the way the face or the thing faces. */
    const val FACING = "Facing"

    /** A thing's rotation about its own Z, as an aiming link drives it: the way its own X points. */
    const val AIMING = "Aiming"

    /** The arrows that move a thing, by its own axis each runs along: each sets its location along it. */
    val LOCATION = listOf("Location x", "Location y", "Location z")
}
