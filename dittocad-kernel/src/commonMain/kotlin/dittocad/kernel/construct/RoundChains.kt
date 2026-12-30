package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Edge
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
    val seen = SeenChains()
    rounds.forEach { round ->
        RoundWork.chainSteps++
        val root = lead(round.face)
        val recorded = seen.record(round.chain) ?: return@forEach
        if (recorded.isNew) {
            round.chain.forEach { member ->
                RoundWork.chainSteps++
                leader[lead(member)] = root
            }
        } else {
            leader[lead(recorded.first)] = root
        }
    }
    val notRounds = faces.filter { it !in leader }
    if (notRounds.isNotEmpty()) {
        fail(
            FailureKind.INVALID_INPUT,
            "only a fillet comes off this way: ${notRounds.joinToString { it.value }} rounds no edge between two faces",
            faces = notRounds,
        )
    }
    val asked = faces.mapTo(LinkedHashSet(), ::lead)
    // Each joined chain in the order its first fillet is listed, with the fillets in theirs.
    return rounds.filter { lead(it.face) in asked }.groupBy { lead(it.face) }.values.toList()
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

/** Tracks visited chain set instances by reference, keyed by first face to avoid hashing sets. */
internal class SeenChains {
    internal class Entry(val isNew: Boolean, val first: FaceName)

    private var previous: Set<FaceName>? = null
    private var previousFirst: FaceName? = null
    private val byFirst = LinkedHashMap<FaceName, MutableList<Set<FaceName>>>()

    fun record(chain: Set<FaceName>): Entry? {
        if (chain === previous) return previousFirst?.let { Entry(isNew = false, it) }
        val first = chain.firstOrNull()
        previous = chain
        previousFirst = first
        if (first == null) return null
        val bucket = byFirst.getOrPut(first) { mutableListOf() }
        if (bucket.any { it === chain }) return Entry(isNew = false, first)
        bucket += chain
        return Entry(isNew = true, first)
    }
}

/**
 * Indexed lookup over a body's fillets so chain membership, later-than checks and ending-on candidate discovery run in
 * work local to the affected chains instead of rescanning all fillets on every step.
 */
internal class RoundIndex(val all: List<Round>) {
    val chains: Map<FaceName, Set<FaceName>> = chainsByFace(all)
    val byFace: Map<FaceName, List<IndexedValue<Round>>>
    private val bySide: Map<FaceName, List<IndexedValue<Round>>>
    private val chainRounds = ArrayList<MutableList<IndexedValue<Round>>>()
    private val chainsOfMember = LinkedHashMap<FaceName, MutableList<Int>>()

    init {
        val facesMap = LinkedHashMap<FaceName, MutableList<IndexedValue<Round>>>()
        val sidesMap = LinkedHashMap<FaceName, MutableList<IndexedValue<Round>>>()
        val idsByFirst = LinkedHashMap<FaceName, MutableList<Pair<Set<FaceName>, Int>>>()
        var lastChain: Set<FaceName>? = null
        var lastId = -1
        all.forEachIndexed { index, round ->
            val indexed = IndexedValue(index, round)
            facesMap.getOrPut(round.face) { mutableListOf() } += indexed
            (round.sides.first + round.sides.second).forEach { side ->
                sidesMap.getOrPut(side) { mutableListOf() } += indexed
            }
            val chain = round.chain
            val id = if (chain === lastChain) {
                lastId
            } else {
                val first = chain.firstOrNull()
                if (first == null) {
                    -1
                } else {
                    val bucket = idsByFirst.getOrPut(first) { mutableListOf() }
                    bucket.firstOrNull { it.first === chain }?.second ?: chainRounds.size.also { nextId ->
                        chainRounds += mutableListOf<IndexedValue<Round>>()
                        bucket += chain to nextId
                        chain.forEach { member -> chainsOfMember.getOrPut(member) { mutableListOf() } += nextId }
                    }
                }
            }
            lastChain = chain
            lastId = id
            if (id >= 0) chainRounds[id] += indexed
        }
        byFace = facesMap
        bySide = sidesMap
    }

    /** Rounds matching [faces] by face or chain membership in [all] order, or null if any face in [faces] is no fillet. */
    fun askedFor(faces: Set<FaceName>): List<Round>? {
        if (faces.any { it !in byFace && it !in chainsOfMember }) return null
        return roundsOfMembers(faces).map { it.value }
    }

    /** Distinct members of [rounds] across faces and chains, visiting each shared chain set once. */
    fun membersOf(rounds: List<Round>): Set<FaceName> {
        val result = LinkedHashSet<FaceName>()
        val seen = SeenChains()
        rounds.forEach { round ->
            result += round.face
            if (seen.record(round.chain)?.isNew == true) result += round.chain
        }
        return result
    }

    /** Those of [all] chained to one of [rounds]: of the same face, or one's face in the other's chain, in [all] order. */
    fun whole(rounds: List<Round>): List<Round> {
        val named = rounds.mapTo(LinkedHashSet()) { it.face }
        val chained = membersOf(rounds)
        val picked = LinkedHashMap<Int, Round>()
        chained.forEach { name -> byFace[name]?.forEach { picked[it.index] = it.value } }
        named.forEach { name ->
            chainsOfMember[name]?.forEach { id -> chainRounds[id].forEach { picked[it.index] = it.value } }
        }
        return picked.entries.sortedBy { it.key }.map { it.value }
    }

    /** Those of [all] laid over one of [under], in [all] order. */
    fun laterThan(under: List<Round>): List<Round> {
        val sidesOf = under.associate { it.face to (it.sides.first + it.sides.second) }
        val picked = LinkedHashMap<Int, Round>()
        under.forEach { base ->
            val baseSides = sidesOf.getValue(base.face)
            bySide[base.face]?.forEach { (idx, round) ->
                if (round.face !in baseSides) picked[idx] = round
            }
        }
        return picked.entries.sortedBy { it.key }.map { it.value }
    }

    /** Indexed rounds whose face or chain contains any name in [faces], in [all] order. */
    fun roundsOfMembers(faces: Set<FaceName>): List<IndexedValue<Round>> {
        val picked = LinkedHashMap<Int, Round>()
        faces.forEach { name ->
            byFace[name]?.forEach { picked[it.index] = it.value }
            chainsOfMember[name]?.forEach { id -> chainRounds[id].forEach { picked[it.index] = it.value } }
        }
        return picked.entries.sortedBy { it.key }.map { IndexedValue(it.key, it.value) }
    }

    /** The fillets of [round]'s chain, in [all] order. */
    fun chainOf(round: Round): List<Round> {
        val picked = LinkedHashMap<Int, Round>()
        byFace[round.face]?.forEach { picked[it.index] = it.value }
        round.chain.forEach { name -> byFace[name]?.forEach { picked[it.index] = it.value } }
        return picked.entries.sortedBy { it.key }.map { it.value }
    }

    /** Whether [edge] is a rail of every round on [face] or [neighbour] is already a side of every round on [face]. */
    fun isRailOrSide(face: FaceName, edge: Edge, neighbour: FaceName): Boolean {
        val rounds = byFace[face] ?: return false
        return rounds.all { (_, round) -> edge in round.rails || neighbour in round.sides.first || neighbour in round.sides.second }
    }
}
