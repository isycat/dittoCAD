package dittocad.ui

/**
 * The work the pointer has caused in [Session]'s view so far, by kind: looks under it, view steps, handle steps and the
 * interface composed again. A check drives the same motion with more events and compares: the counts must not grow
 * with the pointer's event rate.
 */
fun Session.pointerWork(): Map<String, Long> = mapOf(
    "hover looks" to view.hoverPicks.toLong(),
    "view steps" to view.viewSteps.toLong(),
    "handle steps" to view.handleSteps.toLong(),
    "compositions" to PanelWork.by.values.sumOf { it.toLong() },
    "camera changes" to view.cameraChanges,
    "model draws" to view.modelDraws,
)
