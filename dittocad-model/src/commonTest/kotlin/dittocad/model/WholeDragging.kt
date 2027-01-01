package dittocad.model

import dittocad.code.units.Quantity
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.Placement
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joined
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.JointHolds
import dittocad.model.evaluation.Made
import dittocad.model.evaluation.NO_ORIGINS
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.boardRelations
import dittocad.model.evaluation.movingWith
import dittocad.constraints.PartId as Placed

private fun startOf(document: Document) = document.parts.associate { it.id to Joining.placementOf(document, it.id) }

/**
 * A drag step as it was before it was narrowed to the part's piece (PERF-60): every part placed, every joint related,
 * every piece solved. Kept here alone, as the answer [dittocad.model.evaluation.Dragging] must give.
 */
internal object WholeDragging {
    /** Every part of [document] placed as [pull] drags its part, every other part held; null where the joints cannot hold. */
    fun dragged(
        document: Document,
        bodiesOf: (PartId) -> Collection<Volume>,
        parameters: Map<String, Quantity>,
        pull: Pull,
        originOf: (PartId, ElementId?) -> Vec3 = NO_ORIGINS,
    ): Map<PartId, Transform>? {
        val made = Made(bodiesOf, originOf, parameters)
        val (part, grabbed, target) = pull
        val start = startOf(document)
        val holds = JointHolds(made)
        val relations = holds.relationsOf(document, start)
        val moving = document.movingWith(part)
        val held = relations.any { (_, relation) -> relation.references.any { PartId(it.part.value) in moving } }
        if (!held) {
            val at = start.getValue(part)
            val shift = Transform.translation(target - at.point(grabbed))
            return start + moving.associateWith { shift after start.getValue(it) }
        }
        val stops = holds.stopsOf(document, start)
        val assembly = Assembly(
            start.mapKeys { Placed(it.key.value) },
            start.keys.filterNot { it in moving }.mapTo(linkedSetOf()) { Placed(it.value) },
            document.boardRelations(start.keys) + relations.map { it.second },
            stops.turns,
            stops.slides,
        )
        val placement = AssemblySolver(Joining.TOLERANCE).drag(assembly, Placed(part.value), grabbed, target)
        return (placement as? Placement.Solved)?.placements?.mapKeys { PartId(it.key.value) }
    }
}

/** Every part of [this] document where it stands, but those [moved] gives, where it puts them: a drag step's whole answer. */
internal fun Document.placedAs(moved: Map<PartId, Transform>): Map<PartId, Transform> = startOf(this) + moved

/**
 * The parts of [document] placed as its joints hold, every joint solved at once, as before the joints were placed piece
 * by piece (PERF-60): the answer [Joining.placed] and [Joining.placedAgain] must give.
 */
internal fun wholePlaced(document: Document, bodiesOf: (PartId) -> Collection<Volume>): Joined {
    val holds = JointHolds(Made(bodiesOf, NO_ORIGINS, emptyMap()))
    val start = startOf(document)
    val relations = holds.relationsOf(document, start)
    holds.stopsOf(document, start)
    if (relations.isEmpty()) return Joined(start, holds.problems, 0)
    val all = document.boardRelations(start.keys) + relations.map { it.second }
    val related = all.flatMapTo(mutableSetOf()) { relation -> relation.references.map { it.part } }
    val parts = start.mapKeys { Placed(it.key.value) }
    val first = parts.keys.first { it in related }
    val assembly = Assembly(parts, parts.keys.filter { it !in related || it == first }.toSet(), all)
    val placement = AssemblySolver(Joining.TOLERANCE).place(assembly) as Placement.Solved
    return Joined(
        placement.placements.mapKeys { PartId(it.key.value) },
        holds.problems,
        placement.freedom,
        placement.motions.mapKeys { PartId(it.key.value) },
        relations.filter { it.second in placement.redundant }.map { it.first }.toSet(),
    )
}
