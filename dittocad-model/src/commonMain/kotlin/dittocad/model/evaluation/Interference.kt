package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.PartId

/** Parts [a] and [b] taking up the same space, [volume] cubic millimetres of it, where [overlap] is, in the document. */
data class Clash(val a: PartId, val b: PartId, val volume: Double, val overlap: List<Body>)

/** Where a document's parts, placed, take up the same space. */
object Interference {
    /**
     * Each two of [document]'s parts whose bodies, as [bodiesOf] gives them in each part's own coordinates, placed as
     * [placements] says, overlap by more than [least] cubic millimetres: touching is no clash. Bodies whose boxes do not
     * meet are not compared; a pair the kernel cannot intersect is left out.
     */
    fun of(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        placements: Map<PartId, Transform>,
        least: Double = LEAST,
    ): List<Clash> {
        val placed = document.parts.associate { part ->
            val at = placements[part.id] ?: Transform.IDENTITY
            part.id to bodiesOf(part.id).map { if (at == Transform.IDENTITY) it else it.transformed(at) }
        }
        val ids = document.parts.map { it.id }.filter { placed.getValue(it).isNotEmpty() }
        // Each part's box first: two parts whose boxes do not meet are not looked into at all.
        val boxes = ids.associateWith { id -> placed.getValue(id).map { it.bounds }.reduce(Aabb::union) }
        return ids.flatMapIndexed { index, a ->
            ids.drop(index + 1).filter { b -> boxes.getValue(a).overlaps(boxes.getValue(b)) }
                .mapNotNull { b -> clashOf(a, b, placed.getValue(a), placed.getValue(b), least) }
        }
    }

    private fun clashOf(a: PartId, b: PartId, ones: List<Body>, others: List<Body>, least: Double): Clash? {
        val overlap = ones.flatMap { one ->
            others.filter { it.bounds.overlaps(one.bounds) }.mapNotNull { other ->
                (Booleans.intersect(one, other) as? Outcome.Done)?.value?.takeIf { !it.isEmpty }
            }
        }
        val volume = overlap.sumOf { MassProperties.of(it).volume }
        return Clash(a, b, volume, overlap).takeIf { volume > least }
    }

    // Overlaps smaller than this, in cubic millimetres, are faces touching, not a clash.
    private const val LEAST = 1e-6
}
