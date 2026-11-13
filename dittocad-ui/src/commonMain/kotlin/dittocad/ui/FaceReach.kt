package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.concurrent.Volatile

/**
 * How far each face picked can be pressed or pulled, as distances of the press-pull that moves it: worked out once for
 * each body, and kept while a handle is held so the drag stops where it would have at the press.
 *
 * Finding a reach takes many trial moves of the face (report 378: minutes on a large imported body), so it is worked
 * out [aside], never on the window's thread: until it comes, a face's reach is unknown and its handle drags freely.
 * Read as Compose state, so a handle takes its reach the moment it is known.
 */
class FaceReach(private val aside: (() -> ClosedFloatingPointRange<Double>, (ClosedFloatingPointRange<Double>) -> Unit) -> Unit) {
    private val reaches = mutableStateMapOf<Pair<Body, FaceName>, ClosedFloatingPointRange<Double>>()

    // The faces whose reach is known or being worked out, oldest first, so each is asked for once and only the latest
    // [KEPT] are kept.
    private val asked = LinkedHashSet<Pair<Body, FaceName>>()

    // [asked] as the thread working out reaches sees it: work for a face let go of is skipped before it starts.
    @Volatile
    private var wanted: Set<Pair<Body, FaceName>> = emptySet()

    /**
     * The distances [face] of [body] can be moved to, its press-pull at [distance] now: as [Shells.moveRange] finds from
     * where it is. A body's reach is its own, whatever else changes, so a drag of another volume, which makes the
     * others anew but leaves this one as it was, keeps it. While [held], as it was at the press. Null while it is still
     * being worked out.
     */
    fun of(body: Body, face: FaceName, distance: Double, held: Boolean): ClosedFloatingPointRange<Double>? {
        if (held) pressed?.takeIf { it.first == face }?.let { return it.second }
        return reachOf(body, face, distance).also { if (!held) pressed = face to it }
    }

    // The reach last given while no handle was held: the one a drag keeps.
    private var pressed: Pair<FaceName, ClosedFloatingPointRange<Double>?>? = null

    private fun reachOf(body: Body, face: FaceName, distance: Double): ClosedFloatingPointRange<Double>? {
        val key = body to face
        if (asked.add(key)) {
            while (asked.size > KEPT) {
                asked.first().let { oldest ->
                    asked.remove(oldest)
                    reaches.remove(oldest)
                }
            }
            wanted = asked.toSet()
            aside({
                if (key !in wanted) STALE else Shells.moveRange(body, face).let { (distance + it.start)..(distance + it.endInclusive) }
            }) { range -> if (key in asked && range !== STALE) reaches[key] = range }
        }
        return reaches[key]
    }

    private companion object {
        // What work for a face let go of answers, never kept.
        val STALE = 0.0..0.0

        // How many faces' reaches are kept: those picked lately.
        const val KEPT = 64
    }
}
