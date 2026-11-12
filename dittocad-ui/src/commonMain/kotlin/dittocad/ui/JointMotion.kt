package dittocad.ui

import dittocad.code.Checked
import dittocad.model.evaluation.evaluateExpression
import kotlinx.coroutines.delay

/**
 * Joint [index], a pair of stops, held at a size between them, the parts placed so it holds: the hinge set to [written]
 * an angle, the slider to that travel; or, with none, free between its stops again.
 */
internal fun Session.drive(index: Int, written: String?) {
    val joints = document.joints
    val joint = joints.getOrNull(index)?.takeIf { it.holds.stops } ?: return
    setJoints(joints.toMutableList().also { it[index] = joint.copy(at = written) }, index)?.let(::refuse)
}

/**
 * Joint [index], a pair of stops, swept from its first stop to its second and back, the parts moving with it as the
 * view redraws; afterwards it is as it was, held or free, and the sweep is no edit to undo.
 */
internal suspend fun Session.sweep(index: Int) {
    val joint = document.joints.getOrNull(index)?.takeIf { it.holds.stops } ?: return
    val parameters = evaluation.parameters.ofDocument
    val (from, to) = listOf(joint.value, joint.upTo).map {
        (evaluateExpression(it, parameters) as? Checked.Accepted)?.value?.value ?: return
    }
    beginGesture()
    val write = { size: Double -> if (joint.holds.length) Units.written.length(size) else Units.written.angle(size) }
    try {
        for (step in 0..2 * SWEEP_STEPS) {
            val share = if (step <= SWEEP_STEPS) step.toDouble() / SWEEP_STEPS else (2 * SWEEP_STEPS - step).toDouble() / SWEEP_STEPS
            if (document.joints.getOrNull(index)?.name != joint.name) break
            drive(index, write(from + (to - from) * share))
            delay(SWEEP_FRAME_MILLIS)
        }
    } finally {
        backToGestureStart()
        endGesture()
    }
}

// A sweep each way in this many steps, one a frame.
private const val SWEEP_STEPS = 45
private const val SWEEP_FRAME_MILLIS = 33L
