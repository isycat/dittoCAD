package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.withAssemblyParameter
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import dittocad.ui.ADD_PARAMETER
import dittocad.ui.PARAMETERS_BUTTON
import dittocad.ui.PARAMETER_LOCK
import dittocad.ui.ParameterScope
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.change
import dittocad.ui.dragPickedFace
import dittocad.ui.pickedFaceLockedBy
import dittocad.ui.setParameter

internal const val PARAMETER_LOCK_CHECK = "parameter-lock"
internal const val ASSEMBLY_PARAMETERS_CHECK = "assembly-parameters"

/** The parameter the check locks and unlocks, which gives the box's depth. */
private const val PARAMETER = "thickness"
private const val DEPTH = "20 mm"

/** How far the box's top is dragged, in millimetres. */
private const val PULL = 3.0

/**
 * `parameter-lock`: a new document, a box made in it whose depth is a new parameter, thickness. With nothing picked, the
 * Parameters button beside the plus shows the part's parameters, a closed lock on thickness; the box's top shows its
 * arrow marked locked, does not drag, and thickness stays as it was; a click on the lock opens it, thickness drivable;
 * the top then drags and thickness follows.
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
    lockedTopStays(session, ::pickTop)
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

/** The box's top, picked by [pickTop], shows its arrow marked locked by the parameter, and does not drag. */
private fun UiRun.lockedTopStays(session: Session, pickTop: () -> Boolean) {
    if (step("reading the top's arrow") { pickTop() && session.pickedFaceLockedBy() != PARAMETER }) {
        fail("$name: the box's top shows no arrow marked locked by $PARAMETER")
    }
    if (step("dragging the box's top while $PARAMETER is locked") { pickTop() && session.dragPickedFace(PULL) }) {
        fail("$name: the box's top dragged while $PARAMETER is locked")
    }
}

/** Nothing picked, a click on the Parameters button beside the plus, so the inspector shows the part's parameters. */
private fun UiRun.showParameters(session: Session) {
    step("picking nothing") { session.view.select(Selection.Empty) }
    val at = step("finding the Parameters button") { nodesTagged(PARAMETERS_BUTTON).firstOrNull()?.boundsInRoot?.center }
        ?: fail("$name: no Parameters button beside the plus")
    clickAt(at, "the Parameters button")
    if (!settles("$PARAMETER's lock shown") { nodesTagged("$PARAMETER_LOCK:$PARAMETER").isNotEmpty() }) {
        fail("$name: the Parameters button shows no lock on $PARAMETER")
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

/** The assembly's own parameter and the document's the assembly check shows. */
private const val OWN = "gap"
private const val SHARED = "wall"

/**
 * `assembly-parameters`: a new document whose box stands in an assembly, the assembly giving a parameter, gap, and the
 * document one, wall; the box's depth is gap. The assembly picked shows gap and wall, each with a closed lock, and an
 * Add parameter button; a click on gap's lock opens it; the box reads gap: set anew, the box's depth follows.
 */
internal fun UiRun.assemblyParameters(): String {
    val (session, box) = boxDocument()
    val group = step("the box put in an assembly that gives $OWN, the document giving $SHARED") {
        val made = checkNotNull(session.part.features.firstOrNull { it.id == box.creator })
        val (grouped, group) = session.document.updatingPart(session.active) { part ->
            part.updating(made.id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = OWN)) }
        }.withParameter(SHARED, DEPTH).addingAssembly("Group")
        session.changeDocument(grouped.movingPart(session.active, group).withAssemblyParameter(group, OWN, DEPTH))
        group
    }
    settled(session, "the box in its assembly").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("picking the assembly") {
        session.view.enterPart(null)
        session.view.select(Selection.Assembly(group))
    }
    if (!settles("the assembly's parameters shown") { listOf(OWN, SHARED).all { nodesTagged("$PARAMETER_LOCK:$it").isNotEmpty() } }) {
        fail("$name: the assembly picked does not show both its own parameter $OWN and the document's $SHARED, each with a lock")
    }
    if (step("finding Add parameter") { nodesTagged(ADD_PARAMETER).isEmpty() }) fail("$name: the assembly offers no Add parameter")
    val at = step("finding $OWN's lock") { nodesTagged("$PARAMETER_LOCK:$OWN").firstOrNull()?.boundsInRoot?.center }
        ?: fail("$name: $OWN's lock is not shown")
    clickAt(at, "$OWN's lock")
    if (!settles("$OWN drivable") { session.document.assemblies.single().parameters.single().drivable }) {
        fail("$name: a click on $OWN's lock did not open it")
    }
    step("$OWN set to $LATER") { session.setParameter(ParameterScope.OfAssembly(group), OWN, LATER) }
    if (!settles("the box following $OWN") { session.resultOf(session.active).evaluation.parameters.inScope[OWN]?.value == LATER_MM }) {
        fail("$name: the box in the assembly does not read $OWN as $LATER")
    }
    return "an assembly picked showed its own $OWN and the document's $SHARED, each locked, and Add parameter; a click opened " +
        "$OWN's lock; set to $LATER, the box in it followed"
}

/** What the assembly's parameter is set to after, as typed and in millimetres. */
private const val LATER = "25 mm"
private const val LATER_MM = 25.0
