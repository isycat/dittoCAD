// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.FREEDOM_MARK
import dittocad.ui.HOLD_AT_SIZE
import dittocad.ui.JOINT_QUESTION
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.SWITCH_FIELD
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.frame
import dittocad.ui.open
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Projection
import dittocad.viewport.current
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val PIN_JOINT_CHECK = "pin-joint"
internal const val PIN_STOPS_CHECK = "pin-stops"
internal const val JOINT_OFFER_CHECK = "joint-offer"
internal const val HINGE_CHECK = "hinge"

/** A plate with a hole and a pin, [PIN], standing apart, opened and looked at whole from the iso view. */
internal fun UiRun.plateAndPin(): Session {
    val session = step("a plate with a hole and a pin apart") {
        val document = Document().updatingPart(PartId("P1")) { part ->
            part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
                .adding(
                    "hole",
                    ExtrudeFeature(
                        ProfileDefinition.Circle("5 mm"),
                        "-20 mm",
                        origin = listOf("20 mm", "20 mm", "15 mm"),
                        operation = Operation.Cut(),
                    ),
                ).first
        }.addingPart("Pin").let { (document, made) ->
            if (made != PIN) fail("$name: the pin's part is $made, not $PIN")
            document.updatingPart(made) { part ->
                part.adding(
                    "pin",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm")),
                ).first
            }
        }
        Session(document, "pinned").also { workspace.open(it) }
    }
    settled(session, "the plate and pin made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("the document looked at whole, from the iso view") {
        session.view.enterPart(null)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    if (!settles("the plate and pin drawn") {
            drawn(pictured("the frame of the plate and pin"))
        }
    ) {
        fail("$name: the plate and pin are not drawn")
    }
    return session
}

/** [plateAndPin], the hole's wall picked and the pin's side added, Join: one concentric joint, the pin on the hole's axis. */
private fun UiRun.pinJoined(): Session {
    val session = plateAndPin()
    step("picking the hole's wall, then the pin's side") {
        session.view.select(round(session, PartId("P1")))
        session.view.select(round(session, PIN), adding = true)
    }
    if (!step("Join") { workspace.runCommand(Commands.JOIN) }) fail("$name: Join is not offered for a hole's wall and a pin's side")
    settled(session, "the pin joined")
    val holds = step("the joints") { session.document.joints.map { it.holds } }
    if (holds != listOf(JointKind.CONCENTRIC)) fail("$name: Join made $holds, not one concentric joint")
    if (!onHoleAxis(pinAxis(session))) fail("$name: joined, the pin's axis is at ${pinAxis(session)}, not the hole's")
    return session
}

private fun UiRun.round(session: Session, part: PartId): FaceKey = step("the round face of ${part.value}") {
    session.view.drawing.scene.faces.firstOrNull { it.face.surface is Cylinder && session.view.drawing.partOf(it.body) == part }
} ?: fail("$name: ${part.value} has no round face")

// Where it is drawn: a part placed among others draws its solid's own volume moved.

/** [face]'s surface where the scene draws it, as its key answers there; null where it is not an exact quadric or plane. */
internal fun Session.drawnSurface(face: FaceKey): Surface? = view.drawing.scene.current(face)?.analytic

private fun UiRun.pinAxis(session: Session): Vec3 = (session.drawnSurface(round(session, PIN)) as Cylinder).frame.origin

/** [part]'s flat face named [face], as drawn. */
internal fun UiRun.flat(session: Session, part: PartId, face: String): FaceKey = step("${part.value}'s $face") {
    session.view.drawing.bodiesOf(part).firstNotNullOfOrNull { session.view.drawing.scene.keyNamed(it.value, FaceName(face)) }
} ?: fail("$name: ${part.value} has no face $face")

/**
 * `pin-stops` (milestone M6): [pinJoined], then the plate's top picked and the pin's end added, Add stops; the stops'
 * From and To typed in the document's inspector, -20 mm and 5 mm. The pin grabbed on the window and dragged far up
 * stops with its end 5 mm above the plate's top.
 */
internal fun UiRun.pinStops(): String {
    val session = pinJoined()
    step("picking the plate's top, then the pin's end") {
        session.view.select(flat(session, PartId("P1"), "F1.top"))
        session.view.select(flat(session, PIN, "F1.bottom"), adding = true)
    }
    if (!step("Add stops") {
            workspace.runCommand(Commands.ADD_STOPS)
        }
    ) {
        fail("$name: Add stops is not offered for the plate's top and the pin's end")
    }
    settled(session, "the stops added")
    if (step("the joints") { session.document.joints.lastOrNull()?.holds } != JointKind.SLIDE_STOPS) {
        fail("$name: Add stops made ${session.document.joints.map { it.holds }}")
    }
    step("the document's inspector, nothing picked") {
        workspace.panels.inspectorAlways(true)
        session.view.select(Selection.Empty)
    }
    listOf("From" to "-20", "To" to "5").forEach { (field, typed) -> typeInto(field, typed) }
    val stops = step("the stops") { session.document.joints.last().let { it.value to it.upTo } }
    if (!stops.first.startsWith("-20") ||
        !stops.second.startsWith("5")
    ) {
        fail("$name: the stops typed read $stops, not -20 mm and 5 mm (refused: ${session.view.refused?.said})")
    }
    step("picking the pin") { session.view.select(Selection.Part(PIN)) }
    val (_, at) = grabPoint(session, PIN)
    clickAt(at, "the pin, dragged far up", dragTo = at + Offset(0f, -FAR_UP))
    settled(session, "the pin dragged")
    val end = step("the pin's end") { (session.drawnSurface(flat(session, PIN, "F1.bottom")) as Plane).frame.origin.z }
    if (abs(end - STOPPED_AT) > ON_AXIS) fail("$name: dragged far up, the pin's end stands at $end mm, not $STOPPED_AT mm")
    return "stops between a plate's top and a pin's end typed -20 to 5 mm; dragged far up, the pin stopped with its end at ${"%.1f".format(
        end,
    )} mm"
}

/**
 * Where the last node tagged [tag] is in the inspector once the inspector is scrolled down to show it, as the user
 * scrolls it; null where scrolling never shows it.
 */
internal fun UiRun.shownInInspector(tag: String): androidx.compose.ui.geometry.Rect? {
    fun box() = step("finding $tag") {
        nodesTagged(tag).lastOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }?.boundsInRoot
    }
    repeat(SCROLLS) {
        box()?.takeIf { it.height >= MIN_SHOWN }?.let { return it }
        val panel = step("the inspector") { nodesTagged(INSPECTOR_PANEL).firstOrNull()?.boundsInRoot } ?: return null
        clickAt(panel.center, "the inspector, scrolled down", wheel = WHEEL_NOTCHES)
    }
    return box()?.takeIf { it.height >= MIN_SHOWN }
}

/**
 * `joint-offer` (milestone M6): [plateAndPin] seen from straight above in parallel, the pin grabbed on the window and
 * let go on the plate by the hole: "Make joint" is asked for the joint the drop suggests, nothing made yet; M, its
 * underlined letter, makes that joint, and it holds.
 */
internal fun UiRun.jointOffer(): String {
    val session = plateAndPin()
    step("seen from straight above, parts let pass through each other, the pin picked") {
        session.view.camera = session.view.camera.turnedTo(StandardView.TOP.direction).copy(projection = Projection.ORTHOGRAPHIC)
        session.view.frame()
        session.view.dragThrough = true
        session.view.select(Selection.Part(PIN))
    }
    frame("the frame from above")
    val from = pixelOf(session, pinAxis(session).copy(z = PIN_TOP)) ?: fail("$name: the pin's top is out of view")
    val to = pixelOf(session, Vec3(HOLE_X, HOLE_Y, PIN_TOP)) ?: fail("$name: the hole is out of view")
    clickAt(from, "the pin, let go by the hole", dragTo = to)
    settled(session, "the pin let go")
    if (!settles("Make joint asked", INSPECTOR_WAIT_SECONDS) { nodesTagged(JOINT_QUESTION).isNotEmpty() }) {
        fail("$name: the pin let go on the plate asked nothing; it stands at ${pinAxis(session)}")
    }
    val offered = step("the joint offered") { session.view.jointOffer?.holds } ?: fail("$name: Make joint asked with no joint offered")
    if (step("the joints") { session.document.joints }.isNotEmpty()) fail("$name: a joint was made before it was taken")
    key(KeyEvent.VK_M, 'm', "M, Make joint")
    val problems = settled(session, "the joint made")
    val holds = step("the joints") { session.document.joints.map { it.holds } }
    if (holds != listOf(offered)) fail("$name: Make joint made $holds, not the ${offered.word} offered")
    if (problems.isNotEmpty()) fail("$name: the ${offered.word} made: ${problems.joinToString("; ")}")
    if (nodesTagged(JOINT_QUESTION).isNotEmpty()) fail("$name: Make joint is still asked once M made it")
    return "a pin let go on a plate asked Make joint for a ${offered.word}; M made it, and it holds"
}

/** The last value box [field] of the inspector clicked, [typed] typed and Enter. */
internal fun UiRun.typeInto(field: String, typed: String) {
    val tag = "$NUMBER_FIELD:$field"
    if (!settles("the inspector's $field", INSPECTOR_WAIT_SECONDS) {
            nodesTagged(tag).isNotEmpty()
        }
    ) {
        fail("$name: the inspector shows no $field")
    }
    val box = shownInInspector(tag) ?: fail("$name: the inspector's $field cannot be scrolled into view")
    clickAt(box.center, field)
    typed.forEach { c -> key(if (c == '-') KeyEvent.VK_MINUS else KeyEvent.getExtendedKeyCodeForChar(c.code), c, "$c in $field") }
    key(KeyEvent.VK_ENTER, '\n', "Enter in $field")
}

/**
 * `pin-joint` (milestone M6, joints, until now checked only in tests): a plate with a hole and a pin standing apart,
 * the document looked at whole. The hole's wall picked and the pin's side added, Join: the pin stands in the hole, on
 * its axis, held by one concentric joint. Picked, the pin says it slides along Z and turns about Z; grabbed on the
 * window and dragged up, it slides up the hole's axis and stays on it, one step, which one undo takes back.
 */
internal fun UiRun.pinJoint(): String {
    val session = pinJoined()
    fun axis() = pinAxis(session)
    step("picking the pin") { session.view.select(Selection.Part(PIN)) }
    // Said by the mark beside its name, and its tooltip.
    fun said() = nodesTagged(FREEDOM_MARK).flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    if (!settles("the pin's freedom said", INSPECTOR_WAIT_SECONDS) { FREEDOM in said() }) {
        fail("$name: the pin picked does not say \"$FREEDOM\": ${step("its mark") { said() }}")
    }
    val slid = slidUp(session) { axis() }
    return "a pin joined in a plate's hole by Join, concentric; it says \"$FREEDOM\"; dragged up it slid " +
        "%.1f mm up the hole's axis as one step, which one undo took back".format(slid)
}

/** The pin grabbed on the window and dragged up: how far it slid along the hole's axis, checked on it as one step undone. */
private fun UiRun.slidUp(session: Session, axis: () -> Vec3): Double {
    val (_, at) = grabPoint(session, PIN)
    val before = axis()
    val history = step("the undo steps") { session.undoSteps.size }
    clickAt(at, "the pin, dragged up", dragTo = at + Offset(0f, -DRAG_UP))
    settled(session, "the pin dragged")
    val after = axis()
    val wrong = listOfNotNull(
        "it moved ${after.z - before.z} mm along its axis".takeIf { abs(after.z - before.z) < SLID },
        "it left the hole's axis for $after".takeIf { !onHoleAxis(after) },
        "it made ${session.undoSteps.size - history} steps, not one".takeIf { session.undoSteps.size != history + 1 },
    )
    if (wrong.isNotEmpty()) fail("$name: the pin dragged up: ${wrong.joinToString("; ")}")
    step("one undo") { session.undo() }
    settled(session, "the drag undone")
    if (abs(axis().z - before.z) > ON_AXIS) fail("$name: one undo left the pin at ${axis()}, not $before")
    return after.z - before.z
}

private fun onHoleAxis(at: Vec3): Boolean = ((at - Vec3(HOLE_X, HOLE_Y, 0.0)) cross Vec3.Z).length < ON_AXIS

/**
 * `hinge` (milestone M6, joints): [pinJoined], the joint made a Hinge in the document's inspector by its Joint choice.
 * The pin grabbed and dragged up stays where it is, as a hinge only turns; its To typed 90 and Hold at a size switched
 * on, 30 typed at At: the hinge holds at 30 deg, nothing it cannot hold.
 */
internal fun UiRun.hinge(): String {
    val session = pinJoined()
    step("the document's inspector, nothing picked") {
        workspace.panels.inspectorAlways(true)
        session.view.select(Selection.Empty)
    }
    clickInInspector("Hinge")
    if (!settles("the joint a hinge") { session.document.joints.singleOrNull()?.holds == JointKind.HINGE }) {
        fail("$name: Hinge chosen left the joint ${session.document.joints.map { it.holds }}")
    }
    fun end() = step("the pin's end") { (session.drawnSurface(flat(session, PIN, "F1.bottom")) as Plane).frame.origin.z }
    val before = end()
    step("picking the pin") { session.view.select(Selection.Part(PIN)) }
    val (_, at) = grabPoint(session, PIN)
    clickAt(at, "the pin, dragged up", dragTo = at + Offset(0f, -DRAG_UP))
    settled(session, "the pin dragged")
    if (abs(end() - before) > ON_AXIS) fail("$name: a hinged pin dragged up slid ${end() - before} mm along its axis")
    step("the document's inspector again") { session.view.select(Selection.Empty) }
    typeInto("To", "90")
    val hold = shownInInspector("$SWITCH_FIELD:$HOLD_AT_SIZE") ?: fail("$name: the hinge has no $HOLD_AT_SIZE switch")
    clickAt(hold.center, HOLD_AT_SIZE)
    typeInto("At", "30")
    val joint = step("the hinge") { session.document.joints.single() }
    if (joint.upTo?.startsWith("90") != true || joint.at?.startsWith("30") != true) {
        fail("$name: the hinge typed To 90 and At 30 reads To ${joint.upTo}, At ${joint.at} (refused: ${session.view.refused?.said})")
    }
    val problems = settled(session, "the hinge at 30 deg")
    if (problems.isNotEmpty()) fail("$name: the hinge at 30 deg: ${problems.joinToString("; ")}")
    return "a pin's joint made a Hinge in the inspector; dragged up the pin stayed put; held at 30 deg of 0 to 90, it holds"
}

/** The inspector's option or button showing [text] clicked, the inspector scrolled down until it shows it. */
internal fun UiRun.clickInInspector(text: String) {
    if (!settles("the inspector's $text", INSPECTOR_WAIT_SECONDS) { boundsOfText(INSPECTOR_PANEL, text) != null }) {
        fail("$name: the inspector shows no $text")
    }
    repeat(SCROLLS) {
        val box = step("finding $text") { boundsOfText(INSPECTOR_PANEL, text) }
        if (box != null && box.height >= MIN_SHOWN) {
            clickAt(box.center, text)
            return
        }
        val panel = step("the inspector") { nodesTagged(INSPECTOR_PANEL).firstOrNull()?.boundsInRoot } ?: fail("$name: no inspector")
        clickAt(panel.center, "the inspector, scrolled down", wheel = WHEEL_NOTCHES)
    }
    fail("$name: the inspector's $text cannot be scrolled into view")
}

internal val PIN = PartId("P2")
private const val FREEDOM = "Slides along Z, turns about Z"
private const val HOLE_X = 20.0
private const val HOLE_Y = 20.0
private const val ON_AXIS = 1e-4
private const val SLID = 1.0
private const val DRAG_UP = 60f
private const val FAR_UP = 300f
private const val SCROLLS = 20
private const val WHEEL_NOTCHES = 3f
private const val MIN_SHOWN = 8f
private const val STOPPED_AT = 15.0
private const val PIN_TOP = 30.0
