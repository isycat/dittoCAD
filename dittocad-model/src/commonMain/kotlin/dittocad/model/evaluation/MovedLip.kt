package dittocad.model.evaluation

import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.FaceMoveFeature
import kotlin.math.abs

// A file row still set to its original radius follows a direct move of the entire round.
internal data class MovedLip(val chain: Set<FaceName>, val radius: Double, val size: String) {
    fun follows(
        definition: BlendFeature,
        held: HeldBlend,
        near: Double,
        filed: Set<FaceName>,
        origins: (FaceName) -> Set<FaceName>,
    ): Boolean {
        if (definition.shape != BlendShape.FILLET || definition.forks.isNotEmpty() || definition.size != size) return false
        if (abs(held.size - radius) > near || held.faces.isEmpty()) return false
        val from = held.faces.mapTo(mutableSetOf()) { name -> origins(name).singleOrNull { it in chain } }
        return null !in from && filed.containsAll(from) && (from == chain || from.size == held.faces.size)
    }
}

internal fun Volume.afterLip(before: Body, move: FaceMoveFeature, distance: Double, tolerance: Tolerance): Volume {
    if (abs(distance) <= tolerance.linear || move.rotations.isNotEmpty() || move.locations.isNotEmpty()) return this
    val worked = tolerance.over(before)
    val near = maxOf(TOUCHING, before.fit)
    val rolled = move.faces.singleOrNull()?.let { FaceName(it.value) }
        ?.let { before.movedSeed(solid, it, distance, worked) }
        ?.takeIf { (radius, size, _) -> size.isFinite() && size > near && abs(size - radius) > near }
        ?.let { (radius, size, start) ->
            val chain = before.connectedMovedRounds(solid, start, radius, worked)
            MovedLip(before.movedPieces(solid, chain, size, worked), size, "${plainNumber(sizeOf(radius, near))} mm")
        }
    return rolled?.let(::afterRoll) ?: this
}

private fun Body.movedSeed(after: Body, name: FaceName, distance: Double, worked: Tolerance): Triple<Double, Double, Set<FaceName>>? =
    Rounds.roundOf(this, name, worked)?.let { picked ->
        Triple(picked.radius, picked.radiusMovedBy(distance), picked.chain + picked.face)
    } ?: faceCalled(name)?.takeIf { it.surface is Sphere }?.let { ball ->
        movedBesideBall(after, ball, maxOf(TOUCHING, fit), worked)?.let { (round, size) ->
            Triple(round.radius, size, setOf(ball.name) + round.chain + round.face)
        }
    }

private fun Body.movedBesideBall(after: Body, ball: Face, near: Double, worked: Tolerance): Pair<Round, Double>? =
    facesBeside(ball).firstNotNullOfOrNull { beside ->
        val was = Rounds.roundOf(this, beside.name, worked) ?: return@firstNotNullOfOrNull null
        val now = after.facesAnswering(was.face).firstNotNullOfOrNull { Rounds.roundOf(after, it.name, worked)?.radius }
            ?: return@firstNotNullOfOrNull null
        (was to now).takeIf { abs(now - was.radius) > near }
    }

/** [found] and the other pieces of the same fillets, as either side of a slot cut through one, that the move made [size] with them. */
private fun Body.movedPieces(after: Body, found: Set<FaceName>, size: Double, worked: Tolerance): Set<FaceName> {
    val near = maxOf(TOUCHING, fit)
    val rounds = found.mapNotNull(::faceCalled)
    return found + faces.filter { face ->
        val at = face.edges.firstOrNull()?.midpoint
        at != null && face.name !in found && rounds.any { it.surface.coincidesWith(face.surface, worked, at) } &&
            after.facesAnswering(face.name).any { abs((Rounds.roundOf(after, it.name, worked)?.radius ?: 0.0) - size) <= near }
    }.map { it.name }
}

private fun Body.connectedMovedRounds(after: Body, seed: Set<FaceName>, radius: Double, worked: Tolerance): Set<FaceName> {
    val near = maxOf(TOUCHING, fit)
    val found = LinkedHashSet(seed)
    val seen = LinkedHashSet(seed)
    val queue = ArrayDeque<Face>()
    seed.mapNotNullTo(queue, ::faceCalled)
    while (queue.isNotEmpty()) {
        for (next in facesBeside(queue.removeFirst())) {
            if (!seen.add(next.name) || after.facesAnswering(next.name).none { it.surface != next.surface }) continue
            val added = movedRoundStep(next, radius, near, worked) ?: continue
            found += added.first
            added.second.filter(seen::add).mapNotNullTo(queue, ::faceCalled)
            queue += next
        }
    }
    return found
}

private fun Body.movedRoundStep(face: Face, radius: Double, near: Double, worked: Tolerance): Pair<Set<FaceName>, Set<FaceName>>? {
    val round = Rounds.roundOf(this, face.name, worked)
    if (round != null) {
        val whole = round.chain + round.face
        return (if (abs(round.radius - radius) <= near) whole else emptySet()) to whole
    }
    return if (face.surface is Sphere) setOf(face.name) to emptySet() else null
}
