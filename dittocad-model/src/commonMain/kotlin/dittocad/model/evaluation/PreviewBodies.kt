package dittocad.model.evaluation

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId

/** One drag's proof that the other volumes cannot have a face this selection or its file blends read. */
internal class PreviewBodies {
    data class Source(val evaluator: Any, val state: Int)

    private class Pick(val id: BodyId, val names: Set<FaceName>, val source: Source, val passed: Map<BodyId, String?>)

    private var pick: Pick? = null

    internal var examined = 0
        private set

    fun clear() {
        pick = null
        examined = 0
    }

    fun matching(
        source: Source,
        names: Set<FaceName>,
        volumes: Map<BodyId, Volume>,
        identities: Map<BodyId, String>,
        has: (BodyId, Volume) -> Boolean,
    ): Selection {
        val kept = pick?.takeIf { it.source == source && it.names == names }
        val single = kept?.let { volumes[it.id] }
        if (kept != null && single != null) {
            examined++
            if (has(kept.id, single)) return Selection(mapOf(kept.id to single), kept.passed)
        }
        return find(source, names, volumes, identities, has)
    }

    private fun find(
        source: Source,
        names: Set<FaceName>,
        volumes: Map<BodyId, Volume>,
        identities: Map<BodyId, String>,
        has: (BodyId, Volume) -> Boolean,
    ): Selection {
        var alone = true
        val found = volumes.filter { (id, volume) ->
            examined++
            val take = has(id, volume)
            if (!take && alone && volume.mayHold(names)) alone = false
            take
        }
        val passed = (volumes.keys - found.keys).associateWith { identities[it] }
        pick = found.keys.singleOrNull()?.takeIf { alone }?.let { Pick(it, names, source, passed) }
        return Selection(found, passed)
    }

    private fun Volume.mayHold(names: Set<FaceName>): Boolean =
        closed != null || solid.hasAny(names) || solid.standing?.hasAny(names) == true

    private fun Body.hasAny(names: Set<FaceName>) = names.any { faceCalled(it) != null || facesAnswering(it).isNotEmpty() }

    class Selection(val found: Map<BodyId, Volume>, val passed: Map<BodyId, String?>)
}
