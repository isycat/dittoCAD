package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

fun Document.withSavedGroups(saved: List<SavedGroup>): Document {
    if (groups == saved) return this
    return copy(groups = saved).also { next ->
        next.importsCarried = knownImports
        next.boardsCarried = knownBoards
        next.placesCarried = knownPartPlaces
        if (partsMapped) next.partsCarried = partsById
    }
}

/**
 * A selection group kept with the document (docs/ux-standards.md §7): in [part], under [number], 1 to 9, with the
 * [name] the user gave it, if any, and its [picks] by name, found again in the part as it is made when it is opened.
 */
@Serializable
data class SavedGroup(val part: PartId, val number: Int, val name: String? = null, val picks: List<SavedPick> = emptyList())

/** One pick of a selection group, by name: what an edit leaves of it is found again as a selection's picks are. */
@Serializable
sealed interface SavedPick {
    /** Face [face] of volume [body]. */
    @Serializable
    @SerialName("face")
    data class Face(val body: String, val face: String) : SavedPick

    /** The edge of volume [body] where the faces [faces] meet. */
    @Serializable
    @SerialName("edge")
    data class Edge(val body: String, val faces: List<String>) : SavedPick

    /** The vertex of volume [body] where the faces [faces] meet. */
    @Serializable
    @SerialName("vertex")
    data class Vertex(val body: String, val faces: List<String>) : SavedPick

    /** Feature [id]: construction geometry, or a feature's row. */
    @Serializable
    @SerialName("feature")
    data class Feature(val id: FeatureId) : SavedPick

    /** Element [id]'s row. */
    @Serializable
    @SerialName("element")
    data class Element(val id: ElementId) : SavedPick

    /** Volume [id] whole. */
    @Serializable
    @SerialName("volume")
    data class Volume(val id: BodyId) : SavedPick

    /** Part [id] whole. */
    @Serializable
    @SerialName("part")
    data class Whole(val id: PartId) : SavedPick

    /** Assembly [id] whole, with all it holds. */
    @Serializable
    @SerialName("assembly")
    data class WholeAssembly(val id: AssemblyId) : SavedPick
}
