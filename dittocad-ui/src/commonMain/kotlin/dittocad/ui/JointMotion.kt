package dittocad.ui

import dittocad.code.Checked
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collider
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.evaluateExpression
import kotlinx.coroutines.delay

/**
 * Joint [index], a pair of stops, held at a size between them, the parts placed so it holds: the hinge set to [written]
 * an angle, the slider to that travel; or, with none, free between its stops again.
 */
internal fun Session.drive(index: Int, written: String?) {
    val joints = document.joints
    val joint = joints.getOrNull(index)?.takeIf { it.holds.stops || it.holds.limits } ?: return
    setJoints(joints.toMutableList().also { it[index] = joint.copy(at = written) }, index)?.let(::refuse)
}

/**
 * Joint [index], a pair of stops, swept from its first stop to its second and back, the parts moving with it as the
 * view redraws; afterwards it is as it was, held or free, and the sweep is no edit to undo.
 */
internal suspend fun Session.sweep(index: Int) {
    val joint = document.joints.getOrNull(index)?.takeIf { it.holds.stops || it.holds.limits } ?: return
    val parameters = evaluation.parameters.ofDocument
    val (from, to) = listOf(joint.value, joint.upTo).map {
        (evaluateExpression(it, parameters) as? Checked.Accepted)?.value?.value ?: return
    }
    beginGesture()
    val write = { size: Double -> if (joint.holds.length) Units.written.length(size) else Units.written.angle(size) }
    val start = document
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
    val parts = document.parts.map { it.id }
    // Parts already in each other's space are left to pass through each other.
    val collider = Collider(start, bodies, collisionMeshes(), placedBoxes())
    val already = collider.pairs(start, parts.toSet())
    view.stopped = null
    try {
        var share = 0.0
        var step = 0
        var going = true
        while (step <= 2 * SWEEP_STEPS) {
            if (document.joints.getOrNull(index)?.name != joint.name) break
            val next = if (step <= SWEEP_STEPS) step.toDouble() / SWEEP_STEPS else (2 * SWEEP_STEPS - step).toDouble() / SWEEP_STEPS
            drive(index, write(from + (to - from) * next))
            // A part run into another stops the sweep there, back to where it was, and it turns back.
            val moved = parts.filter { Joining.placementOf(document, it) != Joining.placementOf(start, it) }.toSet()
            val hit = if (going && moved.isNotEmpty()) collider.first(document, moved, already) else null
            if (hit != null) {
                drive(index, write(from + (to - from) * share))
                view.stopped = Language.spoken.stoppedWhereRunsInto(document.part(hit.first).name, document.part(hit.second).name)
                going = false
                step = 2 * SWEEP_STEPS - (share * SWEEP_STEPS).toInt()
            } else {
                share = next
            }
            if (step == SWEEP_STEPS) going = false
            step++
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
