package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * Full rounds: one round from wall to wall, its two walls flat and running into it smoothly across its axis, as a rib's
 * round top or a slot's round end. A full round has no radius apart from its walls: its radius is half the rib's
 * thickness, or half the slot's width.
 */
object FullRounds {
    /** Whether [face] of [body] is a full round ([Slots.slotRound]). */
    fun isFull(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): Boolean =
        Slots.slotRound(body, face, tolerance.over(body))

    /**
     * [body] with the full rounds among [faces] at [radius]: their walls move with them, each as far as the round's
     * radius changes, the round about the same axis. Null where [faces] has no fillet, any fillet of it is no full
     * round, or its walls do not follow one: left standing apart from them it is no full round, and is resized as a fillet.
     */
    internal fun resized(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Body? {
        val rounds = faces.mapNotNull { Rounds.roundOf(body, it, tolerance) }.filter { it.face in faces }
        if (rounds.isEmpty() || rounds.any { !isFull(body, it.face, tolerance) }) return null
        // The rounds of one slot move together: each is read again on what the one before it made.
        val moved = rounds.map { it.face }.fold(body) { on, face ->
            val round = Rounds.roundOf(on, face, tolerance)
                ?: fail(FailureKind.INVALID_RESULT, "the full round $face is gone after another moved")
            val by = (radius - round.radius) * if (round.arc.convex) 1.0 else -1.0
            if (abs(by) <= tolerance.over(on).linear) return@fold on
            widened(on, face, radius, tolerance) { FaceMoves.moved(on, face, by, tolerance) { true } }
        }
        return moved.takeIf { made -> rounds.all { isFull(made, it.face, tolerance) } }
    }

    /**
     * [body] with the full round [face] at [radius] by its faces [moved]; where they cannot be, or the walls do not follow
     * it, and it grows, by the whole rib or slot laid anew ([WidenedRound]).
     */
    private fun widened(body: Body, face: FaceName, radius: Double, tolerance: Tolerance, moved: () -> Body): Body {
        val made = outcomeOf(moved)
        if (made.orNull()?.let { isFull(it, face, tolerance) } == true) return made.orFail()
        val round = body.faceCalled(face)
        return outcomeOf { round?.let { WidenedRound.of(body, it, tolerance) }?.made(radius) }.orNull() ?: made.orFail()
    }

    /**
     * [made], a resize of [faces] of [body] as fillets, where every full round among them is about its axis as before.
     * Rolled again between leaning walls that stay, a round sinks as it grows: a rib asked to be thicker comes out lower
     * and as thin as it was, sound and smooth, so that no check of the solid tells it. That is refused.
     */
    internal fun aboutTheirAxes(made: Body, body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body {
        val within = tolerance.over(body)
        val sunk = faces.filter { face ->
            val (was, now) = listOf(body, made).map { (it.faceCalled(face)?.surface as? Cylinder)?.frame }
            was != null && now != null && ((now.origin - was.origin) cross was.z).length > within.linear &&
                isFull(body, face, tolerance) && isFull(made, face, tolerance)
        }
        if (sunk.isEmpty()) return made
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a full round is as wide as its walls stand apart, and the walls of ${sunk.first()} cannot follow it to another radius here",
            faces = sunk,
        )
    }
}
