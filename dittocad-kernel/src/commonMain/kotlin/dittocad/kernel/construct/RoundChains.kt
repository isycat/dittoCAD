package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.FaceName

// A file can give one unchanged run several readings of the same radius. Keep its most frequent reading.
internal fun retainedSizes(chain: List<Round>, tolerance: Tolerance): List<Pair<FaceName, Double>> {
    val counts = chain.groupingBy(Round::radius).eachCount()
    if (counts.size < 2 || counts.keys.max() - counts.keys.min() > tolerance.linear) return emptyList()
    val most = counts.values.max()
    val radius = counts.filterValues { it == most }.keys.min()
    return chain.mapNotNull { if (it.radius == radius) null else it.face to radius }
}

/**
 * Those of [rounds] named [faces], each as the rounds of its whole chain; a face that is no fillet is refused. A chain
 * is read from each of its fillets, and two fillets of one chain may read it apart: where radii a file writes a
 * hair apart in turn are alike two by two but not end to end, one reads a chain the other reads longer. Chains that
 * share a fillet are one chain, so a chain asked for again is that very chain, and taking one off never asks for
 * the same chains again: a fillet asked for with two such readings was asked for again and again, never ending.
 */
internal fun chainsOf(rounds: List<Round>, faces: Set<FaceName>): List<List<Round>> {
    val notRounds = faces.filter { name -> rounds.none { it.face == name || name in it.chain } }
    if (notRounds.isNotEmpty()) {
        fail(
            FailureKind.INVALID_INPUT,
            "only a fillet comes off this way: ${notRounds.joinToString { it.value }} rounds no edge between two faces",
            faces = notRounds,
        )
    }
    // Chains that share a fillet are joined as they are met: each name led to the name standing for its chain.
    val leader = LinkedHashMap<FaceName, FaceName>()
    fun lead(name: FaceName): FaceName {
        var at = name
        while (true) {
            val next = leader.getOrPut(at) { at }
            if (next == at) return at
            leader[at] = leader.getValue(next)
            at = next
        }
    }
    rounds.forEach { round ->
        lead(round.face)
        round.chain.forEach { leader[lead(it)] = lead(round.face) }
    }
    val asked = faces.filter(leader::containsKey).mapTo(LinkedHashSet(), ::lead)
    // Each joined chain in the order its first fillet is listed, with the fillets in theirs.
    return rounds.groupBy { lead(it.face) }.filterKeys { it in asked }.values.toList()
}

/** The faces of [all] the fillets, each with the chain it is of: read once for every chain whose end pieces are asked after. */
internal fun chainsByFace(all: List<Round>): Map<FaceName, Set<FaceName>> = buildMap {
    var previous: Set<FaceName>? = null
    all.forEach { round ->
        val chain = if (round.face in round.chain) round.chain else round.chain + round.face
        if (chain !== previous) chain.forEach { put(it, chain) }
        previous = chain
    }
}
