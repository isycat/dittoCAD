// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ANNOUNCED
import dittocad.ui.Commands
import dittocad.ui.DrawingCommands
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.HEADS_UP
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.change
import dittocad.ui.groupOf
import dittocad.ui.newDocument
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val SELECTION_GROUPS_CHECK = "selection-groups"

/**
 * `selection-groups` (docs/ux-standards.md §7): a new document's box and a second box beside it. The first box's top
 * picked and Ctrl+1, the second's and Ctrl+2; Escape clears the selection. 1 picks the first top again and the heads-up
 * place names it "Group 1"; Shift+2 adds the second top; Ctrl+3 with nothing picked leaves group 3 empty.
 */
internal fun UiRun.selectionGroups(): String {
    val (session, first) = boxDocument()
    val second = secondBox(session)
    val tops = listOf(first, second).map { box -> step("$box's top") { topOf(session, box) } ?: fail("$name: $box has no top") }
    tops.forEachIndexed { i, top ->
        step("top ${i + 1} picked") { session.view.select(Selection.Faces(listOf(top))) }
        withCtrl { key(KeyEvent.VK_1 + i, what = "Ctrl+${i + 1}") }
        if (step("group ${i + 1}") { session.groupOf(i + 1) } == null) fail("$name: Ctrl+${i + 1} set no group ${i + 1}")
    }
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    if (step("the selection") { session.view.selection } != Selection.Empty) fail("$name: Escape left ${session.view.selection} picked")
    key(KeyEvent.VK_1, '1', "1")
    if (!settles("group 1 picked") { session.view.selection == Selection.Faces(listOf(tops[0])) }) {
        fail("$name: 1 picked ${session.view.selection}, not the first top")
    }
    if (!settles("its name shown") {
            textsByLayer.values.any { GROUP_ONE in it }
        }
    ) {
        fail("$name: group 1 picked, \"$GROUP_ONE\" is not shown")
    }
    // Pressed again, the group selected already is framed: the view turns to stand on the first top.
    val before = step("the view before") { session.view.camera }
    key(KeyEvent.VK_1, '1', "1 again")
    if (!settles("the first top framed") { session.view.camera != before }) fail("$name: 1 pressed again left the view where it was")
    if (step("the selection") { session.view.selection } != Selection.Faces(listOf(tops[0]))) {
        fail("$name: 1 pressed again changed the selection to ${session.view.selection}")
    }
    shiftHeld = true
    try {
        key(KeyEvent.VK_2, '2', "Shift+2")
    } finally {
        shiftHeld = false
    }
    val both = step("both tops") { (session.view.selection as? Selection.Faces)?.faces?.toSet() }
    if (both != tops.toSet()) fail("$name: Shift+2 left ${session.view.selection} picked, not both tops")
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    withCtrl { key(KeyEvent.VK_3, what = "Ctrl+3, nothing picked") }
    if (step("group 3") { session.groupOf(EMPTY_GROUP) } != null) fail("$name: Ctrl+3 with nothing picked made group 3")
    return "Ctrl+1 and Ctrl+2 kept two tops; 1 picked the first again, named \"$GROUP_ONE\", and pressed again framed it; " +
        "Shift+2 added the second"
}

internal const val ESCAPE_STEPS_CHECK = "escape-steps"

/**
 * `escape-steps` (docs/ux-standards.md §8: Escape undoes the innermost thing in progress, one per press): a new
 * document's box picked, I isolates it and M opens the move tool on it. The first Escape closes the tool alone, the
 * second clears the selection alone, the third stops isolating.
 */
internal fun UiRun.escapeSteps(): String {
    val (session, _) = boxDocument()
    val box = step("the box") { session.part.features.first().id }
    step("the box picked") { session.view.select(Selection.Feature(box)) }
    key(KeyEvent.VK_I, 'i', "I")
    if (!settles("isolated") { session.view.isolated }) fail("$name: I did not isolate the box")
    key(KeyEvent.VK_M, 'm', "M")
    if (!settles("the move tool open") { session.view.tool != null }) fail("$name: M opened no tool on the box (${session.view.tool})")
    val steps = listOf(
        "the tool closed alone" to { s: Session -> s.view.tool == null && s.view.selection != Selection.Empty && s.view.isolated },
        "the selection cleared alone" to { s: Session -> s.view.tool == null && s.view.selection == Selection.Empty && s.view.isolated },
        "isolating stopped" to { s: Session -> s.view.selection == Selection.Empty && !s.view.isolated },
    )
    steps.forEachIndexed { i, (what, done) ->
        key(KeyEvent.VK_ESCAPE, what = "Escape ${i + 1}")
        if (!settles(what) { done(session) }) {
            fail("$name: Escape ${i + 1} left tool ${session.view.tool}, ${session.view.selection}, isolated ${session.view.isolated}")
        }
    }
    return "Escape closed the move tool, then cleared the selection, then stopped isolating, one each"
}

/** A box beside the first in [session], made and settled: its volume. */
private fun UiRun.secondBox(session: Session): BodyId {
    val second = step("a second box beside it") {
        val square = ProfileDefinition.Rectangle("20 mm", "20 mm")
        session.change(session.part.adding(SECOND, ExtrudeFeature(square, "20 mm", origin = BESIDE)).first)
        BodyId(session.part.features.last().id.value)
    }
    settled(session, "the second box made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    return second
}

private fun UiRun.withCtrl(act: () -> Unit) {
    ctrlHeld = true
    try {
        act()
    } finally {
        ctrlHeld = false
    }
}

internal const val BACK_AND_TABS_CHECK = "back-and-tabs"

/**
 * `back-and-tabs` (docs/ux-standards.md §10, back and forward as JetBrains' IDEs go): a new document of two boxes, the
 * first's row clicked, then the second's. Ctrl+Alt+Left picks the first again, Ctrl+Alt+Right the second. New drawing
 * brings its tab to front; Ctrl+Tab brings back the part's tab, used before it, and Ctrl+Tab again the drawing's.
 */
internal fun UiRun.backAndTabs(): String {
    val (session, _) = boxDocument()
    secondBox(session)
    val (first, second) = step("the boxes") { session.part.features.map { it.id } }.let { it[0] to it[1] }
    listOf(BOX, SECOND).forEach { box ->
        val row = step("$box's row") { boundsOfText(ELEMENTS_LIST, box) } ?: fail("$name: the elements panel lists no row $box")
        clickAt(row.center, "$box's row")
    }
    fun picked() = step("the selection") { session.view.selection }
    if (picked() != Selection.Feature(second)) fail("$name: the second box's row clicked picked ${picked()}")
    ctrlHeld = true
    altHeld = true
    key(KeyEvent.VK_LEFT, what = "Ctrl+Alt+Left")
    val back = picked()
    key(KeyEvent.VK_RIGHT, what = "Ctrl+Alt+Right")
    val forward = picked()
    altHeld = false
    ctrlHeld = false
    if (back != Selection.Feature(first)) fail("$name: Ctrl+Alt+Left picked $back, not the first box")
    if (forward != Selection.Feature(second)) fail("$name: Ctrl+Alt+Right picked $forward, not the second box")
    if (!step("New drawing") { workspace.runCommand(DrawingCommands.NEW_DRAWING) }) fail("$name: New drawing is not offered")
    val drawing =
        step("the drawing's tab") { workspace.shown } as? Tab.Drawing ?: fail("$name: New drawing left ${workspace.shown} in front")
    withCtrl { key(KeyEvent.VK_TAB, '\t', "Ctrl+Tab") }
    val before = step("the tab in front") { workspace.shown }
    withCtrl { key(KeyEvent.VK_TAB, '\t', "Ctrl+Tab again") }
    val again = step("the tab in front") { workspace.shown }
    if (before != Tab.Part(session)) fail("$name: Ctrl+Tab from the drawing brought $before to front, not the part")
    if (again != drawing) fail("$name: Ctrl+Tab again brought $again to front, not the drawing")
    step("the box's tab in front") { workspace.show(Tab.Part(session)) }
    return "Ctrl+Alt+Left and Right stepped back to the first box picked and on to the second; Ctrl+Tab went from a new " +
        "drawing to the part and back"
}

private const val SECOND = "Second box"
private const val GROUP_ONE = "Group 1"
private val BESIDE = listOf("100 mm", "0 mm", "0 mm")
private const val EMPTY_GROUP = 3

internal const val INFERRED_SAYS_CHECK = "inferred-says"

/**
 * `inferred-says` (docs/ux-standards.md §2 and §5: a tapped tool runs the one way the picks place and says which): a new
 * document's box, its top picked, P tapped and Enter: a plane is made, and the heads-up place pulses "Plane on face".
 * The top picked again and Plane on face run by name: a plane is made and nothing new is said.
 */
internal fun UiRun.inferredSays(): String {
    val (session, box) = boxDocument()
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    val count = step("the features") { session.part.features.size }
    step("the top picked") { session.view.select(Selection.Faces(listOf(top))) }
    key(KeyEvent.VK_P, 'p', "P tapped")
    if (step("a tool open") { session.view.tool != null || workspace.typing }) key(KeyEvent.VK_ENTER, '\n', "Enter")
    if (!settles("a plane made") { session.part.features.size == count + 1 && session.view.tool == null }) {
        fail("$name: P tapped on a picked top made ${session.part.features.size - count} features")
    }
    val said = step("what was said") { session.view.announced }
    if (said?.name != PLANE_ON_FACE_SAID) fail("$name: P on a top said ${said?.name}, not \"$PLANE_ON_FACE_SAID\"")
    if (!settles("it shown") { nodesTagged(ANNOUNCED).isNotEmpty() }) fail("$name: \"$PLANE_ON_FACE_SAID\" is not shown")
    step("the top picked again") { session.view.select(Selection.Faces(listOf(top))) }
    if (!step("Plane on face by name") { workspace.runCommand(Commands.PLANE_ON_FACE) }) fail("$name: Plane on face is not offered")
    if (step("a tool open") { session.view.tool != null || workspace.typing }) key(KeyEvent.VK_ENTER, '\n', "Enter")
    if (!settles("a second plane made") { session.part.features.size == count + 2 && session.view.tool == null }) {
        fail("$name: Plane on face by name made ${session.part.features.size - count - 1} features")
    }
    if (step("what was said") { session.view.announced } != said) {
        fail("$name: Plane on face chosen by name was announced: ${session.view.announced}")
    }
    return "P tapped on a top made a plane and said \"$PLANE_ON_FACE_SAID\"; chosen by name, it made one and said nothing"
}

private const val PLANE_ON_FACE_SAID = "Plane on face"

internal const val STANDARD_KEYS_CHECK = "standard-keys"

/**
 * `standard-keys` (docs/ux-standards.md §10, the keys every app has): a new document of two boxes. Ctrl+A picks both;
 * the first picked, Down picks the second; Ctrl+D duplicates it, Ctrl+Z takes that back; Delete deletes it, Ctrl+Z
 * brings it back; Ctrl+C and Ctrl+V paste one more; a second document opened, Ctrl+Tab brings the first to front again.
 */
internal fun UiRun.standardKeys(): String {
    val (session, _) = boxDocument()
    secondBox(session)
    val (first, second) = step("the boxes") { session.part.features.map { it.id } }.let { it[0] to it[1] }
    fun count() = step("the features") { session.part.features.size }
    val boxes = count()
    withCtrl { key(KeyEvent.VK_A, what = "Ctrl+A") }
    val all = step("what Ctrl+A picked") { session.view.selection }
    if (all !=
        Selection.Rows(listOf(Selection.Feature(first), Selection.Feature(second)))
    ) {
        fail("$name: Ctrl+A picked $all, not both boxes")
    }
    step("the first picked") { session.view.select(Selection.Feature(first)) }
    key(KeyEvent.VK_DOWN, what = "Down")
    if (step("what Down picked") { session.view.selection } != Selection.Feature(second)) {
        fail("$name: Down from the first box picked ${session.view.selection}, not the second")
    }
    listOf(
        Triple(KeyEvent.VK_D, true, boxes + 1) to "Ctrl+D",
        Triple(KeyEvent.VK_Z, true, boxes) to "Ctrl+Z",
        Triple(KeyEvent.VK_DELETE, false, boxes - 1) to "Delete",
        Triple(KeyEvent.VK_Z, true, boxes) to "Ctrl+Z",
    ).forEach { (press, what) ->
        val (code, ctrl, wanted) = press
        if (session.view.selection == Selection.Empty) step("the second picked") { session.view.select(Selection.Feature(second)) }
        if (ctrl) withCtrl { key(code, what = what) } else key(code, what = what)
        if (!settles("$what done") { count() == wanted }) fail("$name: $what left ${count()} features, not $wanted")
    }
    step("the second picked") { session.view.select(Selection.Feature(second)) }
    val parts = step("what the part holds") { session.part.features.size + session.document.parts.size }
    withCtrl {
        key(KeyEvent.VK_C, what = "Ctrl+C")
        key(KeyEvent.VK_V, what = "Ctrl+V")
    }
    if (!settles("pasted") {
            session.part.features.size + session.document.parts.size > parts
        }
    ) {
        fail("$name: Ctrl+C, Ctrl+V pasted nothing")
    }
    step("a second document") { workspace.newDocument() }
    if (step("in front") { workspace.front } === session) fail("$name: a new document did not come to front")
    withCtrl { key(KeyEvent.VK_TAB, what = "Ctrl+Tab") }
    if (!settles("the first in front again") {
            workspace.front === session
        }
    ) {
        fail("$name: Ctrl+Tab did not bring the tab used before to front")
    }
    return "Ctrl+A picked both boxes, Down stepped to the second, Ctrl+D, Delete and Ctrl+Z each did their one thing, " +
        "Ctrl+C and Ctrl+V pasted, Ctrl+Tab went back to the tab used before"
}

internal const val TOOL_LIFE_CHECK = "tool-life"

/**
 * `tool-life` (docs/ux-standards.md §11): a new document's box, nothing picked. Shell chosen by name opens and says at
 * the heads-up place what to pick; a click on the top opens the shell as a tool, never finished by the click alone,
 * and Enter applies it as one undo step. Draft opened on a side and Escape: nothing made, no step. Opened once more and another tab brought to
 * front: the draft is applied as it stood, never left open half done.
 */
internal fun UiRun.toolLife(): String {
    val (session, box) = boxDocument()
    fun state() = step("the features and steps") { session.part.features.size to session.undoSteps.size }
    val (features, steps) = state()
    step("nothing picked") { session.view.select(Selection.Empty) }
    if (!step("Shell by name") { workspace.runCommand(Commands.SHELL) }) fail("$name: Shell with nothing picked does not open")
    if (step("Shell waiting") { session.view.waiting } == null) fail("$name: Shell with nothing picked does not wait for picks")
    if (!settles("what it waits for said") {
            nodesTagged(HEADS_UP).isNotEmpty() &&
                textsByLayer.values.flatten().any { it.startsWith("Pick") }
        }
    ) {
        fail("$name: Shell waiting for picks says nothing at the heads-up place")
    }
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    val at = step("the top's middle") {
        top.face.edges.map { it.startVertex.position }.let { points -> points.reduce { a, b -> a + b } / points.size.toDouble() }
    }
    clickAt(pixelOf(session, at) ?: fail("$name: the top is out of view"), "the top, Shell waiting")
    if (!settles("Shell open on the top") { session.view.waiting == null && session.view.operation != null }) {
        fail("$name: a click on the top made the shell with no tool open for Enter or Escape")
    }
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    if (!settles("the shell made") { state() == (features + 1) to (steps + 1) && session.view.operation == null }) {
        fail("$name: Enter on Shell left ${state()}, not one feature and one step more, open ${session.view.operation}")
    }
    draftLife(session, box)
    step("the box's tab in front") { workspace.show(dittocad.ui.Tab.Part(session)) }
    return "Shell chosen with nothing picked said what to pick, took a click and made one step on Enter; Draft cancelled " +
        "by Escape left nothing; Draft left open as another tab came to front was applied"
}

/** Draft on a side of [box]: Escape takes it back whole, and another tab brought to front applies it as it stands. */
private fun UiRun.draftLife(session: Session, box: BodyId) {
    fun state() = step("the features and steps") { session.part.features.size to session.undoSteps.size }
    val (afterShell, afterSteps) = state()
    step("a side picked") { session.view.select(Selection.Faces(listOf(sideOf(session, box)))) }
    step("Draft opened") { workspace.runCommand(Commands.DRAFT) }
    if (step("the tool open") { session.view.operation } == null) fail("$name: Draft on a picked side opened no tool")
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    if (!settles("taken back") { session.view.operation == null }) fail("$name: Escape left Draft open")
    if (state() != afterShell to afterSteps) fail("$name: Draft cancelled by Escape left ${state()}, not $afterShell, $afterSteps")
    step("the side picked again, Draft opened") {
        session.view.select(Selection.Faces(listOf(sideOf(session, box))))
        workspace.runCommand(Commands.DRAFT)
    }
    step("another tab in front") { workspace.newDocument() }
    if (!settles("Draft applied on leaving") { session.view.operation == null && state().first == afterShell + 1 }) {
        fail("$name: another tab brought to front left Draft ${session.view.operation} with ${state()}")
    }
}

/** A flat side of [box], square to the ground: one a draft runs along. */
private fun UiRun.sideOf(session: Session, box: BodyId): FaceKey = session.view.drawing.scene.faces.firstOrNull {
    it.body == box.value && (it.face.surface as? Plane)?.frame?.z?.normalized()?.z?.let(::abs)?.let { up -> up < ALONG } == true
} ?: fail("$name: the box has no side")
