package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A fillet resized where it lies, as a face move is made: its faces made anew at the new radius between the faces they
 * round, every round rolled along one of them made anew between its own two after it ([RoundAnew]), and every other
 * face kept on its surface, its edges and corners met anew only where they touch a face made anew ([Resurfacing]).
 * Nothing else of the body is taken off or laid back, and the rounds are read only among the faces beside those made
 * anew: the work follows the faces the resize changes, however many other rounds the body has.
 */
internal object ResizedInPlace {
    fun of(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        val worked = tolerance.over(body)
        val byName = body.faces.associateBy { it.name }
        val facesOf = facesOfEdges(body)
        val beside = { face: Face -> face.edges.flatMap { edge -> facesOf.getValue(edge) }.filter { it !== face }.distinct() }
        val roundOf = { face: Face -> if (face.surface is Plane) null else Rounds.roundOf(body, face.name, tolerance) }
        // A ball where three of the fillets meet at a corner is made anew at the new radius after them ([BallAnew]).
        val balls = faces.mapNotNull { byName[it] }.filter { it.surface !is Plane && roundOf(it) == null && BallAnew.sphereOf(it) != null }
        val asked = (faces - balls.mapTo(LinkedHashSet()) { it.name }).map { name ->
            byName[name]?.let(roundOf) ?: notBuilt(name, "a face resized that is no fillet")
        }
        // The rounds rolled along a face made anew, each between it and another: made anew too, after it, and so on.
        val remade = generateSequence(asked to asked) { (known, fresh) ->
            val names = known.mapTo(LinkedHashSet()) { it.face }
            val more = fresh.flatMap { beside(byName.getValue(it.face)) }.distinct().filter { it.name !in names }
                .mapNotNull(roundOf).filter { round -> (round.sides.first + round.sides.second).any(names::contains) }
            if (more.isEmpty()) null else (known + more) to more
        }.last().first
        // A ball the resized fillets alone meet at, at their radius, is resized with them, named or not.
        val resized = asked.mapTo(LinkedHashSet()) { it.face }
        val alike = { ball: Face ->
            val sphere = BallAnew.sphereOf(ball)
            sphere != null && asked.any { abs(it.radius - sphere.radius) <= maxOf(worked.linear, LOOSEST_FIT) }
        }
        val atCorners = asked.flatMap { beside(byName.getValue(it.face)) }.distinct().filter { ball ->
            ball.name !in faces && ball.surface !is Plane && roundOf(ball) == null && alike(ball) && beside(ball).all { it.name in resized }
        }
        val around by lazy { facesAtVertices(body) }
        val anew = ordered(remade, asked).map { round ->
            val face = byName.getValue(round.face)
            val between = round.sides.first.map(byName::getValue) to round.sides.second.map(byName::getValue)
            when {
                round in asked -> RolledRound(face, between, worked, radius)
                // A file's patch where three rounds meet at a corner, running smoothly into each along one edge, as an
                // upright round's foot turns into the foot rounds either side of it: made anew between them as they lie.
                cornerPatch(face, facesOf, roundOf, worked) ->
                    BlendPatchAnew(
                        face,
                        face.edges.map { edge ->
                            edge to facesOf.getValue(edge).first { it !== face }
                        },
                        around::getValue,
                        worked,
                    )
                else -> RoundAnew.of(face, between, worked)
            }
        } + (balls + atCorners).map { ball -> ballAnew(ball, facesOf, remade.mapTo(LinkedHashSet()) { it.face }, worked, radius) }
        val move = ShiftMove(emptySet(), Vec3.ZERO, worked, body.bounds.size.length, anew = anew)
        Resurfacing(body, move, tolerance).result()
    }

    /** [rounds] in the order they are made anew: those resized first, then each after the rounds it runs between. */
    private fun ordered(rounds: List<Round>, asked: List<Round>): List<Round> =
        generateSequence(emptyList<Round>() to rounds) { (placed, left) ->
            if (left.isEmpty()) return@generateSequence null
            val waiting = left.filterNot { it in asked }.mapTo(LinkedHashSet()) { it.face }
            val next = left.filter { round -> round in asked || (round.sides.first + round.sides.second).none(waiting::contains) }
            if (next.isEmpty()) notBuilt(left.first().face, "a round that runs between rounds made anew in turn")
            (placed + next) to (left - next.toSet())
        }.last().first

    /**
     * The ball [ball] made anew at [radius] after the rounds it lies between, every one of them among those [remade]:
     * pieces of one round, coincident, are one side of it.
     */
    private fun ballAnew(
        ball: Face,
        facesOf: Map<Edge, List<Face>>,
        remade: Set<FaceName>,
        tolerance: Tolerance,
        radius: Double,
    ): BallAnew {
        val sides = ball.edges.mapNotNull { edge -> facesOf.getValue(edge).firstOrNull { it !== ball } }.distinct()
            .fold(emptyList<List<Face>>()) { groups, side ->
                val at = groups.indexOfFirst { coincident(it.first(), side, tolerance) }
                if (at < 0) {
                    groups.plusElement(listOf(side))
                } else {
                    groups.mapIndexed { index, group -> if (index == at) group + side else group }
                }
            }
        if (sides.size != BallAnew.SIDES || sides.flatten().any { it.name !in remade }) {
            notBuilt(ball.name, "a ball whose rounds are not all resized with it")
        }
        return BallAnew(ball, checkNotNull(BallAnew.sphereOf(ball)), sides, tolerance, radius)
    }

    /** Whether [face] is a file's patch with three edges, one for each of the rounds meeting at the corner, running smoothly into each. */
    private fun cornerPatch(face: Face, facesOf: Map<Edge, List<Face>>, roundOf: (Face) -> Round?, tolerance: Tolerance): Boolean {
        if (face.surface !is BSplineSurface || face.edges.size != BallAnew.SIDES) return false
        val across = face.edges.map { edge -> edge to facesOf.getValue(edge).first { it !== face } }
        return across.map { it.second }.distinct().size == BallAnew.SIDES &&
            across.all { (edge, other) -> smoothAlong(edge, face, other, tolerance) && roundOf(other) != null }
    }

    private fun notBuilt(face: FaceName, what: String): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not resized in place yet", faces = listOf(face))
}
