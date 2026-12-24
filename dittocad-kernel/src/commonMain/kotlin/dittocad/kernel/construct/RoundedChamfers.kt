package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A face moved with the chamfers along its rim whose own edges are filleted: a bore whose mouth is chamfered, the
 * chamfer's two edges rounded. Such a chamfer is read as one only without those fillets, so they come off with the ones
 * beside the face, the chamfers ride along at their width on the sharp body, and the fillets go back.
 */
internal object RoundedChamfers {
    /**
     * [body] with [face] moved as [moved] moves it on the sharp body; null where no chamfer with a filleted edge lies
     * along its rim, each keeps its width in [made], the move made with the fillets on and no step, or one does not keep it so.
     */
    fun ridden(body: Body, face: FaceName, tolerance: Tolerance, made: Body, moved: (Body) -> Body): Body? {
        val fine = tolerance.over(body)
        val stepped = made.faces.any { body.faceNamed(it.name) == null }
        val likely = likely(body, face, tolerance).filterTo(LinkedHashSet()) { stepped || !keeps(body, made, it, fine) }
        if (likely.isEmpty()) return null
        val sharp = Rounds.sharpAround(body, likely + face, tolerance)
        val bare = sharp.orNull()?.body?.takeIf { ChamferMoves.stretchOf(it, face, tolerance) == null }
        val widths = bare?.let { widths(it, likely, face, tolerance) }.orEmpty().ifEmpty { return null }
        val ridden = Rounds.around(body, likely + face, tolerance, sharp) { from ->
            outcomeOf {
                val carried = moved(from)
                val now = widths(carried, widths.keys, face, tolerance)
                val kept = widths.all { (name, was) -> now[name]?.let { abs(it - was) <= fine.linear } ?: false }
                if (!kept) fail(FailureKind.UNSUPPORTED_GEOMETRY, "a chamfer beside the face does not keep its width")
                carried
            }
        }.orNull()
        return ridden?.takeIf { whole ->
            body.faces.all { whole.faceNamed(it.name) != null } && BodyCheck.soundSince(whole, listOf(body), fine)
        }
    }

    private fun widths(body: Body, chamfers: Set<FaceName>, face: FaceName, tolerance: Tolerance): Map<FaceName, Double> = buildMap {
        for (name in chamfers) width(body, name, face, tolerance)?.let { put(name, it) }
    }

    /** Whether the face [name] is as wide in [made] as in [body], from the middle of each of its edges to the edge across. */
    private fun keeps(body: Body, made: Body, name: FaceName, fine: Tolerance): Boolean {
        val before = body.faceCalled(name)?.let(::spans).orEmpty()
        val after = made.faceCalled(name)?.let(::spans).orEmpty()
        return before.size == after.size && before.zip(after).all { (was, now) -> abs(was - now) <= fine.linear }
    }

    private fun spans(face: Face): List<Double> = face.edges.map { edge ->
        val middle = edge.midpoint
        face.edges.filter { it !== edge }.minOfOrNull { it.distanceTo(middle) } ?: 0.0
    }.sorted()

    /** The width of the chamfer [name] of [body] is along [face], or null where it is none, or one of two widths. */
    private fun width(body: Body, name: FaceName, face: FaceName, tolerance: Tolerance): Double? {
        val called = body.faceNamed(name)?.name ?: return null
        val chamfer = ChamferMoves.stretchOf(body, called, tolerance)?.takeIf { face in it.first || face in it.second } ?: return null
        val (first, second) = chamfer.distances
        return first.takeIf { abs(first - second) <= tolerance.over(body).linear }
    }

    /**
     * The faces beside [face], or across a fillet from it, that lean as much to it as to another face so beside them, as a
     * chamfer as wide on both its sides does, with fillets along those two sides alone.
     */
    private fun likely(body: Body, face: FaceName, tolerance: Tolerance): Set<FaceName> {
        val picked = body.faceCalled(face) ?: return emptySet()
        if (Rounds.roundOf(body, face, tolerance) != null) return emptySet()
        return across(body, picked, tolerance).map { it.face }.distinct().filter { other ->
            val beside = across(body, other, tolerance)
            val lean = beside.firstOrNull { it.face === picked }?.lean ?: return@filter false
            val (sides, ends) = beside.partition { abs(it.lean - lean) <= SMOOTH_NORMALS }
            val leans = abs(lean) in SMOOTH_NORMALS..1.0 - SMOOTH_NORMALS && sides.any { it.face !== picked }
            leans && sides.any { it.filleted } && ends.none { it.filleted }
        }.mapTo(LinkedHashSet()) { it.name }
    }

    /** A face met by another, over the fillet between them where they are [filleted], and the cosine of how the two lean. */
    private class Across(val face: Face, val filleted: Boolean, val lean: Double)

    private fun across(body: Body, face: Face, tolerance: Tolerance): List<Across> = face.edges.flatMap { edge ->
        val at = edge.midpoint
        body.facesOn(edge).filter { it !== face }.flatMap { next ->
            val round = Rounds.roundOf(body, next.name, tolerance)
            val far = when {
                round == null -> listOf(next)
                face.name in round.sides.first -> round.sides.second.flatMap(body::facesCalled)
                face.name in round.sides.second -> round.sides.first.flatMap(body::facesCalled)
                else -> emptyList()
            }
            far.filter { it !== face }.map { Across(it, round != null, face.normalAt(at) dot it.normalAt(at)) }
        }
    }
}
