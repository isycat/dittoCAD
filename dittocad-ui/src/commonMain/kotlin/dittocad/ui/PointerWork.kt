package dittocad.ui

/**
 * The work the pointer has caused in [Session]'s view so far, by kind: looks under it, view steps, handle steps and the
 * interface composed again. A check drives the same motion with more events and compares: the counts must not grow
 * with the pointer's event rate.
 */
fun Session.pointerWork(): Map<String, Long> = mapOf(
    Language.spoken.hoverLooks() to view.hoverPicks.toLong(),
    Language.spoken.viewSteps() to view.viewSteps.toLong(),
    Language.spoken.orbitPivots() to view.pivotsFound.toLong(),
    Language.spoken.handleSteps() to view.handleSteps.toLong(),
    "compositions" to PanelWork.by.values.sumOf { it.toLong() },
    Language.spoken.cameraChanges() to view.cameraChanges,
    Language.spoken.modelDraws() to view.modelDraws,
    Language.spoken.turnedDraws() to view.turnedDraws,
)

/** The interface's compositions so far, by what was composed: where the "compositions" of [pointerWork] went. */
fun composedSoFar(): Map<String, Int> = HashMap(PanelWork.by)

/**
 * What came to the session from behind the window and is shown, by identity: each part's last result and the collisions found.
 * Where it differs after a motion, what the motion counted includes what that recomposed, not only the pointer's work.
 */
fun Session.shownFromBehind(): List<Any?> = document.parts.map { resultOf(it.id) } + colliding

/** Whether anything is still at work behind the window for [Session]: an evaluation, or the search for collisions. */
fun Session.workingBehind(): Boolean = evaluating || collisionSearch != null

/**
 * What of [shownFromBehind] differs from [was], one taken before: the parts whose result came anew, by name, and the
 * collisions; empty where nothing did.
 */
fun Session.cameFromBehind(was: List<Any?>): List<String> {
    val now = shownFromBehind()
    val parts = document.parts
    return now.indices.filter { now[it] !== was.getOrNull(it) }.map { at ->
        parts.getOrNull(at)?.let { "the result of ${it.name}" } ?: "the collisions found"
    }
}
