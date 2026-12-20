package dittocad.model.evaluation

import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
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
        if (abs(held.size - radius) > near || !filed.containsAll(chain)) return false
        val from = held.faces.mapTo(mutableSetOf()) { name -> origins(name).singleOrNull { it in chain } }
        return from == chain
    }
}

internal fun Volume.afterLip(before: Body, move: FaceMoveFeature, distance: Double, tolerance: Tolerance): Volume {
    if (abs(distance) <= tolerance.linear || move.rotations.isNotEmpty() || move.locations.isNotEmpty()) return this
    val name = move.faces.singleOrNull()?.let { FaceName(it.value) } ?: return this
    val picked = Rounds.roundOf(before, name, tolerance.over(before)) ?: return this
    val size = picked.radiusMovedBy(distance)
    val near = maxOf(TOUCHING, before.fit)
    val initial = "${plainNumber(sizeOf(picked.radius, near))} mm"
    return if (size.isFinite() && size > near && abs(size - picked.radius) > near) {
        afterRoll(MovedLip(picked.chain + picked.face, size, initial))
    } else {
        this
    }
}
