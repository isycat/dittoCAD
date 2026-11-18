package dittocad.kernel.blend

import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.pairs
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

/**
 * A blend that swallows the roundings its [tight] arcs run round: each upright rounded by less than the blend is wide
 * is taken off, its two faces meeting again in the sharp edge it rounded; the blend is made along the rest of [edges],
 * which run on to that edge and meet there as at any corner; and the upright is rounded again as it was, its rounding
 * now ending where it meets the blend, cut there in a crease, as the straight blends either side of a tight arc cut it
 * ([SectionCut]). Null where an arc's upright is no fillet that comes off, or an edge is not found again.
 */
internal class Swallowed(
    private val body: Body,
    private val edges: List<Edge>,
    private val tight: List<Edge>,
    private val tolerance: Tolerance,
    private val blend: (Body, List<Edge>) -> Body,
) {
    private val faceOf = body.faces.flatMap { face -> face.edges.map { it to face.name } }.groupBy({ it.first }, { it.second })

    fun result(): Body? {
        val uprights = uprights() ?: return null
        val bare = (Rounds.remove(body, uprights.mapTo(HashSet(), Round::face), tolerance) as? Outcome.Done)?.value
        val blended = bare?.let(::blendedBare)
        return blended?.let { made -> uprights.fold<Round, Body?>(made) { on, upright -> on?.let { roundedAgain(it, upright) } } }
    }

    /** The fillet each tight arc's upright is, one each; null where there are none or one is no fillet. */
    private fun uprights(): List<Round>? {
        val rounds = Rounds.withSwept(body, tolerance)
        val found = tight.map { arc -> faceOf[arc].orEmpty().firstNotNullOfOrNull { name -> rounds.firstOrNull { it.face == name } } }
        return found.takeIf { it.isNotEmpty() && null !in it }?.filterNotNull()?.distinctBy(Round::face)
    }

    /** The blend along the rest of [edges], found again on [bare] by the faces either side of each; null where one is not. */
    private fun blendedBare(bare: Body): Body? {
        val sides = (edges - tight.toSet()).map { edge -> faceOf[edge].orEmpty() }
        val again = sides.map { faces -> faces.takeIf { it.size == 2 }?.let { (a, b) -> Blends.edgesBetween(bare, a, b) }.orEmpty() }
        return if (again.any { it.isEmpty() }) null else (outcomeOf { blend(bare, again.flatten().distinct()) } as? Outcome.Done)?.value
    }

    /** [upright] rounded again on [made], as it was named, along every piece of the edge it rounded. */
    private fun roundedAgain(made: Body, upright: Round): Body? {
        val name = upright.face.value.substringBefore('[').takeIf { it.isNotEmpty() && it != upright.face.value } ?: return null
        val sharp = upright.pairs().flatMap { (a, b) -> Blends.edgesBetween(made, a, b) }.distinct().ifEmpty { return null }
        return Blends.fillet(made, sharp, upright.radius, name, tolerance).orNull()
    }
}
