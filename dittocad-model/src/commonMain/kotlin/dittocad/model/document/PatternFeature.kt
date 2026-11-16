package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Copies of the volume feature [source] made or acted with, or of [body] as every other feature leaves it where one
 * is named ([source] made it), [count] in all with the source's own, each moved one more step of [placement] than
 * the last, acting as [operation] says: new bodies, or added to, cut from or intersected with the bodies they meet.
 * Where [across] is given, that row is repeated in its second direction, a rectangular pattern of [count] by its count.
 * The places in [unlinked], 2 for the first copy on, it no longer makes: each was unlinked into a feature of its own.
 */
@Serializable
@SerialName("pattern")
data class PatternFeature(
    val source: FeatureId,
    val placement: Placement,
    val count: String = "2",
    override val operation: Operation = Operation.NewBody,
    val body: BodyId? = null,
    val across: Across? = null,
    val unlinked: List<Int> = emptyList(),
) : FeatureDefinition {

    override fun withOperation(operation: Operation): PatternFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(count) + when (placement) {
        is Placement.Along -> namesIn(placement.spacing)
        is Placement.Around -> namesIn(placement.angle) + placement.origin.flatMap(::namesIn)
        is Placement.Path -> placement.distance?.let(::namesIn).orEmpty()
    } + across?.let { namesIn(it.spacing) + namesIn(it.count) }.orEmpty()

    override val sketchesRead: List<FeatureId> get() = listOfNotNull((placement as? Placement.Path)?.sketch)

    override val repeatedBody: BodyId? get() = body

    override val repeated: FeatureId get() = source
}

/** A pattern's second direction: its whole row [count] times in all, each [spacing] further along [axis] than the last. */
@Serializable
data class Across(val axis: Axis = Axis.Y, val spacing: String = "10 mm", val count: String = "2")
