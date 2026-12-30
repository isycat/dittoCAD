package dittocad.kernel.blend

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.perThread
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

private data class RestoredRoll(
    val edge: Edge,
    val first: Face,
    val second: Face,
    val section: Section,
    val name: String,
    val tolerance: Tolerance,
    val pastEnds: Double,
)

private class RestoredBalls {
    private var rolls: MutableMap<RestoredRoll, RollingBall>? = null

    fun <T> during(restore: () -> T): T {
        if (rolls != null) return restore()
        rolls = LinkedHashMap()
        return try {
            restore()
        } finally {
            rolls = null
        }
    }

    fun current(): MutableMap<RestoredRoll, RollingBall>? = rolls
}

private val restored = perThread(::RestoredBalls)

// One successful roll per distinct request for the duration of a put-back, including its nested attempts.
internal fun <T> withRestoredBalls(restore: () -> T): T = restored.get().during(restore)

internal fun rollingBall(
    edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    section: Section,
    name: String,
    tolerance: Tolerance,
    pastEnds: Double = 0.0,
): RollingBall {
    fun make() = RollingBall(edge, uses, section, name, tolerance, pastEnds = pastEnds)
    // Closed rolls own the vertices and edges of their bands.
    if (edge.isClosed) return make()
    val rolls = restored.get().current() ?: return make()
    val first = uses.single { it.second.forward }.first
    val second = uses.single { !it.second.forward }.first
    return rolls.getOrPut(RestoredRoll(edge, first, second, section, name, tolerance, pastEnds)) { make() }
}
