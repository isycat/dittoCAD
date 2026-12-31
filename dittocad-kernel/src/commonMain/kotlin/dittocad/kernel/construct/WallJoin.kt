package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.anyFaceMeeting

internal class WallJoin private constructor(private val built: Body, private val apart: List<Separate>) {
    constructor(solid: Body) : this(solid, emptyList())

    private class Separate(val piece: Body, val refusal: Outcome.Failed)

    val solid: Body get() = apart.firstOrNull()?.refusal?.orFail() ?: built

    // A cut between fills can be ambiguous until a neighbouring slab covers their common edge.
    fun joined(other: WallJoin, fit: Tolerance): WallJoin {
        val join = Booleans.union(built, other.built, fit)
        if (join is Outcome.Failed) return WallJoin(other.built, apart + other.apart + separate(built, join))
        if (apart.isEmpty() && other.apart.isEmpty()) return WallJoin(join.orFail())
        var made = join.orFail()
        fun include(pending: List<Separate>, added: Body) = pending.mapNotNull { item ->
            if (!added.anyFaceMeeting(item.piece.box, fit.linear)) return@mapNotNull item
            when (val result = Booleans.union(item.piece, made, fit)) {
                is Outcome.Done -> {
                    made = result.value
                    null
                }
                is Outcome.Failed -> separate(item.piece, result)
            }
        }
        val left = include(apart, other.built) + include(other.apart, built)
        return WallJoin(made, left)
    }

    private fun separate(piece: Body, result: Outcome.Failed): Separate = when (result.failure.kind) {
        FailureKind.INVALID_RESULT, FailureKind.UNCLASSIFIABLE_REGION -> Separate(piece, result)
        else -> result.orFail()
    }
}
