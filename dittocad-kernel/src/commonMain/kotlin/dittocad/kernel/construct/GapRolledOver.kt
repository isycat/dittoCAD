package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * Closes the gap a face leaves with a fillet beside it whose ball, rolled on between the two faces that fillet runs
 * between, comes to every edge round the gap: the fillet takes the place of the face, and all of those edges stay.
 */
internal class GapRolledOver(private val body: Body, private val gone: Face, private val rounds: List<Round>, asked: Tolerance) {
    private val tolerance = asked.over(body)

    /** [body] without the face, closed over by each fillet beside it in turn, where that closes it. */
    fun closed(): Sequence<Body> {
        val beside = body.facesBeside(gone).mapTo(LinkedHashSet()) { it.name }
        return rounds.asSequence().filter { it.face in beside }.mapNotNull { outcomeOf { over(it) }.orNull() }
    }

    private fun over(round: Round): Body {
        val fillet = body.faceCalled(round.face) ?: unmet()
        val sides = round.sides.toList().map { side -> side.mapNotNull(body::faceCalled) }
        val made = RolledRound(fillet, sides.first() to sides.last(), tolerance).made(AsTheyLie)
        val shared = fillet.edges.toSet() intersect gone.edges.toSet()
        val uses = listOf(fillet, gone).flatMap { it.loops }.flatMap { it.coedges }.filter { it.edge !in shared }
        val reached = uses.all { use ->
            listOf(use.startVertex.position, use.edge.midpoint).all { abs(made.surface.signedDistance(it)) <= LOOSEST_FIT }
        }
        val loops = chainedLoops(uses, emptyList()) ?: unmet()
        if (!reached) unmet()
        val laid = Face(made.surface, fillet.forward != made.turned, loops, fillet.name, fillet.origins)
        return carriedBody(body, mapOf(gone to emptyList(), fillet to listOf(laid)), emptyList())
    }

    private object AsTheyLie : RoundAnew.Placing {
        override fun surfaceOf(face: Face): Surface = face.surface

        override fun gone(face: Face, p: Vec3): Vec3 = Vec3.ZERO
    }
}
