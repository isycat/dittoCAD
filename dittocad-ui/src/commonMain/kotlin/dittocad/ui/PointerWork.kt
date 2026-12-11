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

/**
 * Whether anything is still at work behind the window for [Session] that changes what it shows: an evaluation, the
 * search for collisions, or the measuring of the collisions it found.
 */
fun Session.workingBehind(): Boolean = evaluating || collisionSearch != null || collisionMeasuring != null

/**
 * Holds the search for collisions and the measuring of what it found where they stand, as a drag does, or [held] false
 * lets them go on: no piece more is handed behind the window while held, and the one out comes back ([outBehind]). A
 * check that wants nothing to come from behind while it acts holds them rather than waiting for a whole search, which
 * on a large assembly is minutes of work.
 */
fun Session.holdBehind(held: Boolean) {
    behindHeld = held
    if (!held) resumeBehind()
}

/** Whether anything is out behind the window for [Session] now: an evaluation, or a piece of the search or measuring. */
fun Session.outBehind(): Boolean = evaluating || behindOut != null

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
