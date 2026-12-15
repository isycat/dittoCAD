package dittocad.model.evaluation

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId

/**
 * What joining every volume of a composite element made: each volume that meets others, overlapping them or sharing a
 * face, added to them as one, kept under the first of their ids, as an add keeps its first target's; the ids taken into
 * another, and by each kept id the ids it took in; and each pair the kernel could not add, with why.
 */
internal class JoinedAll(
    val kept: Map<BodyId, Body>,
    val absorbed: List<BodyId>,
    val failed: List<Pair<List<BodyId>, Failure>>,
    val took: Map<BodyId, Set<BodyId>> = emptyMap(),
)

/**
 * [bodies], in the order of their ids, joined wherever they meet: one volume of every set of volumes that overlap or
 * share a face, however they chain, and each volume that meets none as it is (owner, 2026-11-15). Two volumes meet
 * where adding them leaves fewer shells than the two had; [linear] widens their bounds so volumes that only touch are
 * tried.
 */
internal fun joiningAll(bodies: Map<BodyId, Body>, linear: Double, union: (Body, Body) -> Outcome<Body>): JoinedAll {
    // The groups so far, each under its first id; confined to this run.
    val groups = ArrayList<Pair<BodyId, Body>>()
    val absorbed = ArrayList<BodyId>()
    val failed = ArrayList<Pair<List<BodyId>, Failure>>()
    val took = LinkedHashMap<BodyId, Set<BodyId>>()
    bodies.entries.sortedBy { it.key }.forEach { (id, body) ->
        val met = groups.filter { (_, group) -> group.bounds.overlaps(body.bounds, linear) }
        val joined = met.fold(id to body) { (keeper, joined), (groupId, group) ->
            when (val added = union(group, joined)) {
                is Outcome.Done -> if (added.value.shells.size < group.shells.size + joined.shells.size) {
                    groups.removeAll { it.first == groupId }
                    val gone = maxOf(keeper, groupId)
                    absorbed += gone
                    val stays = minOf(keeper, groupId)
                    took[stays] = took[stays].orEmpty() + gone + took.remove(gone).orEmpty()
                    minOf(keeper, groupId) to added.value
                } else {
                    keeper to joined
                }
                is Outcome.Failed -> (keeper to joined).also { failed += listOf(groupId, id) to added.failure }
            }
        }
        groups += joined
    }
    return JoinedAll(groups.toMap(), absorbed, failed, took)
}
