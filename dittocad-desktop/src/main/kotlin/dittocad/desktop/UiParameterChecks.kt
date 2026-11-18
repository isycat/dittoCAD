package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.ui.PARAMETER_LOCK
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.change
import dittocad.ui.dragPickedFace

internal const val PARAMETER_LOCK_CHECK = "parameter-lock"

/** The parameter the check locks and unlocks, which gives the box's depth. */
private const val PARAMETER = "thickness"
private const val DEPTH = "20 mm"

/** How far the box's top is dragged, in millimetres. */
private const val PULL = 3.0

/**
 * `parameter-lock`: a new document, a box made in it whose depth is a new parameter, thickness; its part picked: the
 * parameter table shows a closed lock on thickness; the box's top does not drag and thickness stays as it was; a click on
 * the lock opens it, thickness drivable; the top then drags and thickness follows.
 */
internal fun UiRun.parameterLock(): String {
    val (session, box) = thicknessBox()
    fun thickness() = session.part.parameters.firstOrNull { it.name == PARAMETER }
    fun pickTop(): Boolean = topOf(session, box)?.let { session.view.select(Selection.Faces(listOf(it))) } != null
    val start = step("reading $PARAMETER") { thickness() } ?: fail("$name: no parameter $PARAMETER")
    if (start.drivable) fail("$name: $PARAMETER opens drivable, not locked")
    showParameters(session)
    val locked = lockSays()
    if (!locked.startsWith("Locked")) fail("$name: $PARAMETER's lock says \"$locked\", not that it is locked")
    if (step("dragging the box's top while $PARAMETER is locked") { pickTop() && session.dragPickedFace(PULL) }) {
        fail("$name: the box's top dragged while $PARAMETER is locked")
    }
    if (step("reading $PARAMETER") { thickness()?.expression } != start.expression) {
        fail("$name: $PARAMETER changed while locked")
    }
    openLock(session)
    if (!step("dragging the box's top with $PARAMETER drivable") { pickTop() && session.dragPickedFace(PULL) }) {
        fail("$name: the box's top does not drag with $PARAMETER drivable")
    }
    if (!settles("$PARAMETER following the drag") { thickness()?.expression != start.expression }) {
        fail("$name: dragging the top with $PARAMETER drivable left it ${start.expression}")
    }
    return "$PARAMETER opened locked with a closed lock, the box's top did not drag; a click opened the lock, the top " +
        "dragged and $PARAMETER went from ${start.expression} to ${step("reading $PARAMETER") { thickness()?.expression }}"
}

/** The part picked, so the inspector shows its parameters, and drawn. */
private fun UiRun.showParameters(session: Session) {
    step("picking the part") { session.view.select(Selection.Part(session.active)) }
    if (!settles("$PARAMETER's lock shown") { nodesTagged("$PARAMETER_LOCK:$PARAMETER").isNotEmpty() }) {
        fail("$name: no lock is shown on $PARAMETER")
    }
}

/** What the lock on the parameter says: its button's description. */
private fun UiRun.lockSays(): String = step("reading $PARAMETER's lock") {
    nodesTagged("$PARAMETER_LOCK:$PARAMETER").firstNotNullOfOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
    }.orEmpty()
}

/** A new document with a box whose depth is the parameter [PARAMETER]; the session and the box. */
private fun UiRun.thicknessBox(): Pair<Session, BodyId> {
    val (session, box) = boxDocument()
    step("the box's depth given by $PARAMETER") {
        val made = checkNotNull(session.part.features.firstOrNull { it.id == box.creator })
        session.change(
            session.part.withParameter(PARAMETER, DEPTH).updating(made.id) { feature ->
                feature.copy(definition = (feature.definition as ExtrudeFeature).copy(distance = PARAMETER))
            },
        )
    }
    settled(session, "the depth given by $PARAMETER").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    return session to box
}

/** A click on the parameter's closed lock: it opens, the parameter drivable, its tooltip saying so. */
private fun UiRun.openLock(session: Session) {
    showParameters(session)
    val at = step("finding $PARAMETER's lock") { nodesTagged("$PARAMETER_LOCK:$PARAMETER").firstOrNull()?.boundsInRoot?.center }
        ?: fail("$name: $PARAMETER's lock is not shown")
    clickAt(at, "$PARAMETER's lock")
    if (!settles("$PARAMETER drivable") {
            session.part.parameters.firstOrNull { it.name == PARAMETER }?.drivable == true
        }
    ) {
        fail("$name: a click on $PARAMETER's lock did not open it")
    }
    val open = lockSays()
    if (!open.startsWith("Drivable")) fail("$name: $PARAMETER's open lock says \"$open\", not that it is drivable")
}
