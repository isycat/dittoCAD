package dittocad.model.document

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** An assembly's identity in its document: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class AssemblyId(val value: String) : Comparable<AssemblyId> {
    /** The number in the id, so A10 sorts after A9. */
    private val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: AssemblyId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

/**
 * An assembly of a document: the parts whose [Part.assembly] it is and the assemblies whose [parent] it is, held
 * together and moved as one, as another app hold their sub-assemblies (owner, 2026-11-16).
 * [parent] null is the document's own level. Where [link], it is a linked instance of another assembly: it holds an
 * instance of each part and assembly its source holds, placed as the source places them and moved by the link, and
 * follows every edit of the source. It is listed among the parts and assemblies beside it by [place], as a part is.
 */
@Serializable
data class Assembly(
    val id: AssemblyId,
    val name: String,
    val parent: AssemblyId? = null,
    val link: AssemblyLink? = null,
    val place: Int = 0,
    // Whether where its parts, at any depth, overlap other parts is meant: no warning says so (regression case 624).
    val ignoreOverlaps: Boolean = false,
    /** Its own parameters, which every part in it, however deep, reads (Model: attributes). */
    val parameters: List<Parameter> = emptyList(),
)

/**
 * What makes an assembly an instance of assembly [source]: everything in it stands where the source's own stands, moved
 * by the placement with its origin at [origin] and its X and Y along [x] and [y], as a [PartPlace] writes one. Where
 * [mirrored], it is first reflected in the YZ plane: a mirror of the source, its parts the mirror images of the source's.
 */
@Serializable
data class AssemblyLink(
    val source: AssemblyId,
    val origin: List<Double> = listOf(0.0, 0.0, 0.0),
    val x: List<Double> = listOf(1.0, 0.0, 0.0),
    val y: List<Double> = listOf(0.0, 1.0, 0.0),
    val mirrored: Boolean = false,
)

/**
 * What makes a part a linked instance of part [source]: it is made as the source is made, every edit of the source
 * showing in it and an edit made on it made on the source, and stands where its own place puts it. Unlinked, it holds
 * a copy of its own. A [mirrored] instance is the source's mirror image: made as the source is, then reflected in the
 * plane of its own Y and Z axes, so a part's place, which only moves and turns, can stand it anywhere.
 */
@Serializable
data class PartLink(val source: PartId, val mirrored: Boolean = false)
