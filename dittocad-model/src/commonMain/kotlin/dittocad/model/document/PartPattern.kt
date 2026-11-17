package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Parts and assemblies repeated in a document as linked instances of them: [sources] and [assemblies], each repeated as
 * [way] says; [copies] and [assemblyCopies] the instances, each placed from its source's place as its step says,
 * following the source as it moves and as the pattern changes.
 */
@Serializable
data class PartPattern(
    val name: String,
    val sources: List<PartId>,
    val way: PatternWay,
    val copies: List<PatternCopy> = emptyList(),
    val assemblies: List<AssemblyId> = emptyList(),
    val assemblyCopies: List<AssemblyCopy> = emptyList(),
)

/** Copy [step] (1 for the first after the source) of [source], the instance [part]. */
@Serializable
data class PatternCopy(val step: Int, val source: PartId, val part: PartId)

/** Copy [step] of assembly [source], the assembly instance [assembly]. */
@Serializable
data class AssemblyCopy(val step: Int, val source: AssemblyId, val assembly: AssemblyId)

/** How a pattern of parts repeats them: [count] places in all, the sources' among them. */
@Serializable
sealed interface PatternWay {
    val count: Int

    /** In a row along [direction], [spacing] apart, a length written as any size is. */
    @Serializable
    @SerialName("row")
    data class Row(val direction: List<Double>, val spacing: String, override val count: Int) : PatternWay

    /** Round the line through [origin] along [axis], [angle] apart, an angle written as any size is. */
    @Serializable
    @SerialName("round")
    data class Round(val origin: List<Double>, val axis: List<Double>, val angle: String, override val count: Int) : PatternWay

    /**
     * Reflected in the plane across [normal] [at] its distance from the origin, a length written as any size is: one
     * copy, each part's mirror image, each assembly's an instance of it mirrored.
     */
    @Serializable
    @SerialName("mirror")
    data class Mirror(val normal: List<Double>, val at: String) : PatternWay {
        override val count: Int get() = 2
    }
}
