package dittocad.kernel.construct

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * The fillets of [body] that follow [pieces] of a curved face once those are offset, each to be rolled again at its
 * radius: those that run from the pieces into faces that stay, as a boss's foot ring, not one between two of the
 * pieces; and those that run along one of these in turn, as the inside fillet an arm springs from a wall with, which
 * goes round the fillets along the arm's own rim.
 */
internal class RoundsFollowing(private val body: Body, private val pieces: Set<FaceName>, private val tolerance: Tolerance) {
    private val named: Map<FaceName, Face> = body.faces.associateBy { it.name }

    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    /** Those that run from the pieces into faces that stay. */
    private val beside: Map<FaceName, Round> = Rounds.withSwept(body, tolerance).filter { round ->
        round.face !in pieces && round.walls().count { side -> side.any(pieces::contains) } == 1
    }.associateBy { it.face }

    /** Those and each that runs along one of them in turn. */
    private val following: Map<FaceName, Round> = generateSequence(beside) { known ->
        val more = known.keys.flatMap { facesBeside(named.getValue(it)) }.distinct().filter { it.name !in known && it.name !in pieces }
            .mapNotNull(::roundOf).filter { round -> round.walls().any { side -> side.any(known::contains) } }
        if (more.isEmpty()) null else known + more.associateBy { it.face }
    }.last()

    /**
     * The fillets made anew, each after those it runs along: every one that follows, or those beside the pieces alone
     * where another further along cannot; none where those cannot either.
     */
    fun anew(): List<RoundAnew> = listOf(following, beside).distinctBy { it.keys }.firstNotNullOfOrNull(::rolled).orEmpty()

    /**
     * [rounds] made anew. None where one of them runs smoothly on into a face that stays besides the two it runs
     * between, as a drafted corner's rim fillet into the rim's along the sides: rolled again, it would part from it.
     * One that goes on along that face ([goesOnAs]) does not.
     */
    private fun rolled(rounds: Map<FaceName, Round>): List<RoundAnew>? {
        val parts = rounds.values.any { round ->
            val face = named.getValue(round.face)
            face.edges.any { edge ->
                facesOf.getValue(edge).any { other ->
                    val stays = other !== face && other.name !in rounds && other.name !in pieces &&
                        round.walls().none { other.name in it }
                    stays && smoothAlong(edge, face, other, tolerance) && !goesOnAs(round, other.name, rounds)
                }
            }
        }
        val inTurn = if (parts) null else ordered(emptyList(), rounds.values.toList())
        return inTurn?.map { round ->
            val sides = round.sides.first.map(named::getValue) to round.sides.second.map(named::getValue)
            RoundAnew.of(named.getValue(round.face), sides, tolerance)
        }
    }

    /**
     * Whether the ball that rolls out [round], beside a wall and along another of [rounds], goes on as the fillet
     * [other], which stays, between that wall and the one the other fillet runs into: it leaves that one for the fillet
     * along it wherever that fillet begins, so [other] only becomes longer or shorter.
     */
    private fun goesOnAs(round: Round, other: FaceName, rounds: Map<FaceName, Round>): Boolean {
        val (followed, staying) = round.walls().partition { side -> side.any(rounds::contains) }
        val along = followed.singleOrNull()?.firstNotNullOfOrNull(rounds::get) ?: return false
        val left = along.walls().filter { side -> side.none { it in pieces || it in rounds } }
        val walls = roundOf(named.getValue(other))?.walls() ?: return false
        return walls.any { wall -> staying.any { it.meets(wall) } } && walls.any { wall -> left.any { it.meets(wall) } }
    }

    /** [face] as a fillet, one along a curved edge among them, read among the faces beside it alone. */
    private fun roundOf(face: Face): Round? = if (face.surface is Plane) null else Rounds.roundOf(body, face.name, tolerance)

    private fun facesBeside(face: Face): List<Face> = face.edges.flatMap(facesOf::getValue).filter { it !== face }.distinct()

    private fun Round.walls(): List<Set<FaceName>> = listOf(sides.first, sides.second)

    private fun Set<FaceName>.meets(other: Set<FaceName>): Boolean = any(other::contains)

    /** [left] after [placed], each after those it runs along; null where two run along each other. */
    private tailrec fun ordered(placed: List<Round>, left: List<Round>): List<Round>? {
        if (left.isEmpty()) return placed
        val waiting = left.mapTo(LinkedHashSet()) { it.face }
        val next = left.filter { round -> round.walls().none { it.meets(waiting) } }
        return if (next.isEmpty()) null else ordered(placed + next, left - next.toSet())
    }
}
