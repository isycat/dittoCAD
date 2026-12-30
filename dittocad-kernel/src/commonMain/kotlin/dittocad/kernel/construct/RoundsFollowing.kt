package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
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
 * goes round the fillets along the arm's own rim. The pieces go out for a [sign] of 1 and in for -1.
 */
internal class RoundsFollowing(
    private val body: Body,
    private val pieces: Set<FaceName>,
    private val sign: Double,
    private val tolerance: Tolerance,
) {
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    private fun faceOf(name: FaceName): Face = body.facesCalled(name).last()

    /** Those that run from the pieces into faces that stay. */
    private val beside: Map<FaceName, Round> = pieces.asSequence()
        .flatMap { body.facesCalled(it).asSequence() }
        .flatMap { facesBeside(it).asSequence() }
        .distinct()
        .filter { it.name !in pieces }
        .mapNotNull(::roundOf)
        .filter { round -> round.walls().count { side -> side.any(pieces::contains) } == 1 }
        .associateBy { it.face }

    /** Those and each that runs along one of them in turn. */
    private val following: Map<FaceName, Round> = generateSequence(beside) { known ->
        val more = known.keys.flatMap { facesBeside(faceOf(it)) }.distinct().filter { it.name !in known && it.name !in pieces }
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
        val balls = ballsAmong(rounds.keys)
        val parts = rounds.values.any { round ->
            val face = faceOf(round.face)
            face.edges.any { edge ->
                facesOf.getValue(edge).any { other ->
                    val stays = other !== face && other.name !in rounds && other.name !in balls && other.name !in pieces &&
                        round.walls().none { other.name in it }
                    stays && smoothAlong(edge, face, other, tolerance) && !goesOnAs(round, other.name, rounds)
                }
            }
        }
        val inTurn = if (parts) null else ordered(emptyList(), (rounds + goingOn(rounds)).values.toList())
        return inTurn?.map { round ->
            val sides = round.sides.first.map(::faceOf) to round.sides.second.map(::faceOf)
            RoundAnew.of(faceOf(round.face), sides, tolerance, exact = true)
        }?.plus(balls.values)
    }

    /** The balls where one of [rounds] meets two rounds more, each made anew where their middle lines then meet. */
    private fun ballsAmong(rounds: Set<FaceName>): Map<FaceName, BallAnew> = rounds.flatMap { facesBeside(faceOf(it)) }.distinct()
        .filter { it.name !in rounds && it.name !in pieces }
        .mapNotNull { face ->
            val met = facesBeside(face)
            val runsOn = face.edges.size == met.size && face.edges.all { edge ->
                facesOf.getValue(edge).all { it === face || smoothAlong(edge, face, it, tolerance) }
            }
            val sphere = if (runsOn && met.size == BallAnew.SIDES) BallAnew.sphereOf(face) else null
            sphere?.let { BallAnew(face, it, met.map(::listOf), tolerance) }
        }.associateBy { it.face }

    /**
     * The fillets a file wrote as B-splines that the balls of [rounds] go on as ([goesOnAs]) and that the move makes longer:
     * rolled again between their walls, which stay, they run on past where the file ended them on the line they lay on.
     * One made shorter stays on the surface it had.
     */
    private fun goingOn(rounds: Map<FaceName, Round>): Map<FaceName, Round> = rounds.values.flatMap { round ->
        val face = faceOf(round.face)
        facesBeside(face).filter {
            it.surface is BSplineSurface && it.name !in rounds && it.name !in pieces &&
                goesOnAs(round, it.name, rounds) && lengthened(it, face)
        }
    }.distinct().mapNotNull(::roundOf).associateBy { it.face }

    /** Whether the pieces draw the end that [fillet] shares with [round] away from [fillet]. */
    private fun lengthened(fillet: Face, round: Face): Boolean = fillet.edges.first { it in round.edges }.let { end ->
        val way = faceOf(pieces.first()).normalAt(end.midpoint) * sign
        (fillet.justInside(end, tolerance) - end.midpoint) dot way < 0.0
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
        val walls = roundOf(faceOf(other))?.walls() ?: return false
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
