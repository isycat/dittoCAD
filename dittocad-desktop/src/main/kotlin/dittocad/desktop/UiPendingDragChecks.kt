// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepDocuments
import dittocad.ui.Commands
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.HandleName
import dittocad.ui.LINK_QUESTION
import dittocad.ui.LinkAnswer
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.SUPPRESS
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SnapLinking
import dittocad.ui.StandardView
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.open
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val LINK_QUESTION_CHECK = "link-question"
internal const val FILLET_FACE_INSPECTOR_CHECK = "fillet-face-inspector"
internal const val SIDE_FACE_DRAG_CHECK = "side-face-drag"
internal const val FACE_DRAG_UNDO_CHECK = "face-drag-undo"

/**
 * `link-question` (reports 491 and 525): a new document's box and a post beside it; the post's X arrow clicked, then
 * the box's corner: "Create link?" asks, its answers buttons to click. Escape answers No, no link made; asked again,
 * Y, the underlined letter of Yes, makes the link.
 */
internal fun UiRun.linkQuestion(): String {
    val (session, box) = boxDocument()
    val post = step("a post beside the box, links asked for") {
        workspace.modelling.linking.takeIf { it != SnapLinking.ASK }?.let { workspace.modelling.choose(SnapLinking.ASK) }
        val (part, post) = session.part.adding(
            "Post",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-80 mm", "0 mm", "0 mm")),
        )
        session.change(part)
        post
    }
    settled(session, "the post made").takeIf { it.isNotEmpty() }?.let { fail("$name: the post: ${it.joinToString("; ")}") }
    step("framing both") { session.view.frame() }
    val corner = step("the box's corner") { bodyOf(session, box).bounds.let { it.min.copy(z = it.maxZ) } }
    fun ask(what: String) {
        step("picking the post") { session.view.select(Selection.Feature(post)) }
        val arrow = "$DRAG_HANDLE:${HandleName.LOCATION[0]}"
        if (!settles("the post's X arrow") {
                nodesTagged(arrow).isNotEmpty()
            }
        ) {
            fail("$name: the post picked shows no X arrow, only ${handlesNow()}")
        }
        clickAt(step("finding the X arrow") { nodesTagged(arrow).first().boundsInRoot.center }, "the post's X arrow, $what")
        clickAt(pixelOf(session, corner) ?: fail("$name: the box's corner is out of view"), "the box's corner, $what")
        if (!settles("Create link? asked, $what") { nodesTagged(LINK_QUESTION).isNotEmpty() }) {
            fail("$name: the post's arrow snapped to the box's corner asked nothing ($what)")
        }
    }
    ask("the first time")
    val buttons = step("the answers") {
        LinkAnswer.entries.filter { answer -> nodesTagged(answer.label).none { SemanticsActions.OnClick in it.config } }.map { it.label }
    }
    if (buttons.isNotEmpty()) fail("$name: Create link? has no button to click for $buttons")
    key(KeyEvent.VK_ESCAPE, '\u001b', "Escape on Create link?")
    if (!settles("the question gone") { nodesTagged(LINK_QUESTION).isEmpty() }) fail("$name: Escape left Create link? open")
    if (step("the links") { session.document.snapLinks }.isNotEmpty()) fail("$name: Escape on Create link? made a link")
    step("undoing the snap") { session.undo() }
    settled(session, "the snap undone")
    ask("again")
    key(KeyEvent.VK_Y, 'y', "Y on Create link?")
    if (!settles("the question gone") { nodesTagged(LINK_QUESTION).isEmpty() }) fail("$name: Y left Create link? open")
    val links = step("the links") { session.document.snapLinks.size }
    if (links != 1) fail("$name: Y on Create link? made $links links, not one")
    return "Create link? asked with its answers as buttons; Escape said No, no link; Y said Yes, one link"
}

/**
 * `fillet-face-inspector` (report 531): a new document's box, an edge of its top filleted. The fillet's round face
 * picked shows the fillet's Radius once and the face's own Area and Perimeter, one Material, the face's; none of the
 * fillet's own Shape, Edit, Suppress, Delete or Separate volumes.
 */
internal fun UiRun.filletFaceInspector(): String {
    val (session, box) = boxDocument()
    step("picking the edge between the top and a side") {
        val maker = box.creator.value
        val faces = setOf(FaceName("$maker.top"), FaceName("$maker.side0"))
        val (a, b) = faces.toList()
        val edge = Blends.edgesBetween(bodyOf(session, box), a, b).firstOrNull() ?: fail("$name: no edge between the top and side0")
        session.view.select(Selection.Edges(listOf(EdgeKey(box.value, edge, faces))))
    }
    if (!step("Fillet") { workspace.runCommand(Commands.FILLET) }) fail("$name: Fillet is not offered for an edge of the box")
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    settled(session, "the fillet made").takeIf { it.isNotEmpty() }?.let { fail("$name: the fillet: ${it.joinToString("; ")}") }
    val fillet = step("the fillet") { session.part.features.last().id }
    step("picking the fillet's round face") {
        val round = bodyOf(session, box).faces.firstOrNull { it.name.value.startsWith("${fillet.value}[") }
            ?: fail("$name: the fillet made no face of its own")
        session.view.select(Selection.Faces(listOf(FaceKey(box.value, round))))
    }
    if (!settles("the round face's inspector") { "Area" in inspectorTexts() }) {
        fail("$name: the fillet's round face shows no Area: ${inspectorTexts()}")
    }
    val texts = inspectorTexts()
    val radii = step("the Radius fields") { nodesTagged(INSPECTOR_PANEL).count { tagOf(it) == "$NUMBER_FIELD:Radius" } }
    val wrong = listOfNotNull(
        "the fillet's Radius shown $radii times, not once".takeIf { radii != 1 },
        listOf("Face", "Area", "Perimeter").filter { it !in texts }.takeIf { it.isNotEmpty() }?.let { "no $it" },
        PARENT_ONLY.filter { it in texts }.takeIf { it.isNotEmpty() }?.let { "the fillet's own $it" },
        "Material shown ${texts.count { it == MATERIAL_LABEL }} times, not once".takeIf { texts.count { it == MATERIAL_LABEL } != 1 },
    )
    if (wrong.isNotEmpty()) fail("$name: the fillet's round face's inspector shows ${wrong.joinToString("; ")}")
    return "a fillet's round face shows the fillet's Radius once, its own Area, Perimeter and Material, none of the fillet's own"
}

private val PARENT_ONLY = listOf("Shape", "Edit", SUPPRESS, "Delete", "Separate volumes")
private const val MATERIAL_LABEL = "Material"

private fun tagOf(node: androidx.compose.ui.semantics.SemanticsNode) = node.config.getOrNull(SemanticsProperties.TestTag)

/**
 * `side-face-drag` (reports 566 and 567): a new document's box, a side clicked: its inspector shows none of the
 * extrusion's Type, Profile, Rectangle or Extrusion. Its arrow dragged out: at every frame of the drag the inspector's
 * rows are those it had, only measures changing, and let go the same.
 */
internal fun UiRun.sideFaceDrag(): String {
    val (session, box) = boxDocument()
    val (side, at) = step("the box's upright sides") {
        session.view.drawing.scene.faces.filter {
            it.body == box.value &&
                (it.face.surface as? Plane)?.frame?.z?.z?.let(::abs)?.let { z -> z < LEVEL } == true
        }
    }.firstNotNullOfOrNull { face: FaceKey -> faceMiddle(session, face)?.let { face to it } }
        ?: fail("$name: no side of the box is in view")
    clickAt(at, "the box's side")
    if (!settles("the side's inspector") { "Area" in inspectorTexts() }) {
        fail("$name: the box's side picked shows no Area (picked ${session.view.selection})")
    }
    // The inspector's rows once all it shows of the side has come, not as soon as its Area has: rows that come after it,
    // as the window's thread gets round to them, were counted as the drag's on a loaded machine and passed alone.
    idle("the side's inspector")
    val extrusions = listOf("Type", "Profile", "Rectangle", "Extrusion").filter { it in inspectorTexts() }
    if (extrusions.isNotEmpty()) fail("$name: a side face's inspector shows the extrusion's $extrusions")
    val before = inspectorTexts().filterNot(::measured)
    val grip = handleNear(at) ?: fail("$name: the side picked shows no arrow")
    val changed = mutableListOf<List<String>>()
    clickAt(grip, "the side's arrow", dragTo = grip + (grip - at) * (DRAG_LENGTH / (grip - at).getDistance()), each = {
        inspectorTexts().filterNot(::measured).takeIf { it != before }?.let { changed += it }
    })
    settled(session, "the side moved").takeIf { it.isNotEmpty() }?.let { fail("$name: the side dragged: ${it.joinToString("; ")}") }
    val after = inspectorTexts().filterNot(::measured)
    if (changed.isNotEmpty() || after != before) {
        fail("$name: dragging a side changed its inspector's rows from $before to ${changed.firstOrNull() ?: after}")
    }
    return "a box's side shows none of the extrusion's kind or profile; dragged, its inspector's rows stayed as they were"
}

private fun measured(text: String) = text.endsWith(" mm") || text.endsWith(" mm²") || text == "…"

/** The drag handles the window shows, by their tags. */
private fun UiRun.handlesNow(): List<String?> = step("the handles shown") { nodesTagged(DRAG_HANDLE, prefix = true).map(::tagOf) }

/** Where the drag handle nearest [at] is on the window; null where none shows. */
private fun UiRun.handleNear(at: Offset): Offset? = step("finding the handle") {
    nodesTagged(DRAG_HANDLE, prefix = true).map { it.boundsInRoot.center }.minByOrNull { (it - at).getDistance() }
}

/**
 * `face-drag-undo` (report 576), her case: an imported cylinder, its top clicked and its arrow dragged up, the top
 * rises; Ctrl+Z takes it back and the view shows it, Ctrl+Y brings it back; dragged down again, the top comes down.
 */
internal fun UiRun.faceDragUndo(): String {
    val session = step("an imported cylinder") {
        val cylinder = Solids.cylinder(CYLINDER_RADIUS, CYLINDER_HEIGHT, "cylinder", Frame.WORLD).orThrow()
        val text = StepExport.write("cylinder", listOf(StepSolid("cylinder", cylinder)), "2026-11-18T00:00:00")
        Session(StepDocuments.read(text, "cylinder.step").document, "cylinder").also { workspace.open(it) }
    }
    settled(session, "the cylinder opened").takeIf { it.isNotEmpty() }?.let { fail("$name: the cylinder: ${it.joinToString("; ")}") }
    step("looking at the cylinder from the iso view, framed") {
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    if (!settles("the cylinder drawn") { drawn(pictured("the frame of the cylinder")) }) fail("$name: the cylinder is not drawn")
    fun height() = step("how high it stands") {
        session.view.drawing.scene.bodies.maxOf { b -> b.body.vertices.maxOf { b.placed(it.position).z } }
    }
    val before = height()
    val at = pixelOf(session, Vec3(0.0, 0.0, before)) ?: fail("$name: the cylinder's top is out of view")
    clickAt(at, "the cylinder's top")
    val grip = handleNear(at) ?: fail("$name: the cylinder's top clicked picked ${session.view.selection}, handles ${handlesNow()}")
    val up = (grip - at) * (DRAG_LENGTH / (grip - at).getDistance())
    clickAt(grip, "the top's arrow, up", dragTo = grip + up)
    settled(session, "the top pulled up")
    val pulled = height()
    if (pulled < before + 1) fail("$name: dragged up, the top stands at $pulled mm, from $before mm")
    if (step("the cylinder's own top moved") {
            session.part.features.singleOrNull()?.faceLocations.isNullOrEmpty()
        }
    ) {
        fail("$name: the drag did not move the cylinder's own top: ${session.part.features.map { it.definition }}")
    }
    ctrlHeld = true
    key(KeyEvent.VK_Z, what = "Ctrl+Z")
    ctrlHeld = false
    if (!settles("the pull undone") {
            abs(height() - before) < CLOSE_MM
        }
    ) {
        fail("$name: Ctrl+Z left the top at ${height()} mm, not $before mm")
    }
    ctrlHeld = true
    key(KeyEvent.VK_Y, what = "Ctrl+Y")
    ctrlHeld = false
    if (!settles("the pull redone") {
            abs(height() - pulled) < CLOSE_MM
        }
    ) {
        fail("$name: Ctrl+Y left the top at ${height()} mm, not $pulled mm")
    }
    val again = pixelOf(session, Vec3(0.0, 0.0, pulled)) ?: fail("$name: the pulled top is out of view")
    clickAt(again, "the pulled top")
    val down = handleNear(again) ?: fail("$name: the pulled top shows no arrow")
    clickAt(down, "the top's arrow, down", dragTo = down - up)
    settled(session, "the top pushed down")
    if (height() > pulled - 1) fail("$name: dragged down, the top stands at ${height()} mm, from $pulled mm")
    return "an imported cylinder's top dragged up $before to $pulled mm; Ctrl+Z took it back, Ctrl+Y brought it back; " +
        "dragged down to ${height()} mm"
}

private const val CYLINDER_RADIUS = 10.0
private const val CYLINDER_HEIGHT = 40.0
private const val DRAG_LENGTH = 60f
private const val LEVEL = 1e-6
private const val CLOSE_MM = 1e-3
