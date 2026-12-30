package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny

/**
 * The names the new faces of a chain laid back take: each the name a face of the [whole] chain had in [was], by the
 * faces it rounds, the nearest of those not yet taken. A face rounded is known by any of the [pieces] it is in now,
 * where it was parted or made one with another. Where none rounded those faces, and one of them is not [kept], a fillet that came off with the one
 * taken away ([gone], by the faces it rounded) is where the faces it rounded now meet: a fillet that rounded an edge
 * of it is named so too.
 */
internal class PutBackNames(
    private val was: Body,
    private val whole: List<Round>,
    private val into: (FaceName) -> FaceName,
    private val pieces: (FaceName) -> List<FaceName>,
    private val kept: (FaceName) -> Boolean,
    private val gone: () -> Map<FaceName, Set<FaceName>>,
) {
    private val taken = LinkedHashSet<FaceName>()
    private val piecesCache = LinkedHashMap<FaceName, List<FaceName>>()
    private val exact = namesBy(::cachedPieces)
    private val throughGone by lazy {
        val goneSides by lazy(gone)
        namesBy { side -> (if (kept(side)) null else goneSides[side])?.flatMap(::cachedPieces)?.distinct() ?: cachedPieces(side) }
    }

    private fun cachedPieces(side: FaceName): List<FaceName> = piecesCache.getOrPut(side) { pieces(side) }

    /** The nearest of [names] not yet taken to [face], taken now; one [was] did not have, a piece made since, last. */
    fun nearest(names: List<FaceName>?, face: Face): FaceName? = names.orEmpty().filter {
        it !in taken
    }.minByOrNull { was.faceCalled(it)?.bounds?.center?.distanceTo(face.bounds.center) ?: Double.MAX_VALUE }?.also(taken::add)

    /**
     * The name of [face], a new blend face between the faces named [sides]; null where none of the chain rounded them.
     * Where an edit has parted a fillet into more faces than it was, as a slot run through to a hole parts the hole's,
     * each further piece is named as a piece of the nearest of those fillets.
     */
    fun of(face: Face, sides: Set<String>): FaceName? =
        nearest(exact[sides], face) ?: nearest(throughGone[sides], face) ?: pieceOf(exact[sides] ?: throughGone[sides], face)

    private val parts = LinkedHashMap<FaceName, Int>()

    /** [face] named as a further piece of the nearest of [names], which it is one more of. */
    private fun pieceOf(names: List<FaceName>?, face: Face): FaceName? =
        names.orEmpty().minByOrNull { checkNotNull(was.faceCalled(it)).bounds.center.distanceTo(face.bounds.center) }?.let { base ->
            val index = parts.getOrPut(base) { 0 } + 1
            parts[base] = index
            FaceName("${base.value}#$index").also { partOf[it] = base }
        }

    private val partOf = LinkedHashMap<FaceName, FaceName>()

    /** The fillet [name] was given as a further piece of; null where it is a name [was] had. */
    fun partOf(name: FaceName?): FaceName? = partOf[name]

    /** The name each face of [whole] had in [was], by the names of the faces it rounds: a ball's, those its fillets round. */
    private fun namesBy(pieces: (FaceName) -> List<FaceName>): Map<Set<String>, List<FaceName>> {
        val members = whole.associateBy { it.face }
        val balls = was.facesCalledAny(whole.first().chain).filter { it.name !in members }.associate { ball ->
            val beside = ball.edges.flatMap(was::facesOn).mapNotNull { members[it.name] }
            beside.flatMap { it.sides.first + it.sides.second }.map { into(it).value }.toSet() to listOf(ball.name)
        }
        val fillets = whole.flatMap { round ->
            round.pairs().flatMap { (a, b) ->
                pieces(a).flatMap { one ->
                    pieces(b).map { other ->
                        setOf(one.value, other.value) to
                            round.face
                    }
                }
            }
        }
        // A fillet's own name comes first: a face of the chain that is no member beside one member alone, as a fillet a
        // later row laid on the same chain when a row is resized alone, is known by that member's two faces too.
        return balls + fillets.distinct().groupBy({ it.first }, { it.second })
    }
}
