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

/** The interface's compositions so far, by what was composed: where the "compositions" of [pointerWork] went. */
fun composedSoFar(): Map<String, Int> = HashMap(PanelWork.by)

/**
 * What came to the session from behind the window and is shown, by identity: each part's last result and the clashes found.
 * Where it differs after a motion, what the motion counted includes what that recomposed, not only the pointer's work.
 */
fun Session.shownFromBehind(): List<Any?> = document.parts.map { resultOf(it.id) } + clashing
