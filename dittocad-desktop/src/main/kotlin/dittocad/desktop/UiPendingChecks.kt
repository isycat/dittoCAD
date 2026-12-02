// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ADD_BUTTON
import dittocad.ui.ADD_MENU
import dittocad.ui.ADD_PART_TITLE
import dittocad.ui.CONVERT
import dittocad.ui.Commands
import dittocad.ui.FACE_LINK
import dittocad.ui.NEW_TEXT
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.PANEL
import dittocad.ui.Panel
import dittocad.ui.READING
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchItem
import dittocad.ui.SketchTool
import dittocad.ui.available
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.newDocument
import dittocad.ui.newSketch
import dittocad.ui.sketchOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent

// Checks for owner reports built on dev whose exe check was pending, each named for what it shows. They land together,
// on probation: a failure is sent to the thread that owns the row and holds up no install.
internal const val INSPECTOR_ORDER_CHECK = "inspector-order"
internal const val TWO_CODE_BLOCKS_CHECK = "two-code-blocks"
internal const val TYPED_LIVE_CHECK = "typed-live"
internal const val SKETCH_TEXT_CHECK = "sketch-text"
internal const val COMPOSITE_ONE_SOLID_CHECK = "composite-one-solid"
internal const val ADD_PART_PLUS_CHECK = "add-part-plus"
internal const val CONSTRUCTION_POINT_CHECK = "construction-point-click"

/** The inspector panel's tag: every node it shows is under it. */
internal val INSPECTOR_PANEL = "$PANEL:${Panel.INSPECTOR.title}"

/** How long the inspector may take to show what a pick shows. */
internal const val INSPECTOR_WAIT_SECONDS = 30L

/** The texts the inspector shows, top to bottom. */
internal fun UiRun.inspectorTexts(): List<String> = step("reading the inspector") {
    nodesTagged(INSPECTOR_PANEL).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
}

/** Where [at] in the model is on the window; null where the view does not show it. */
internal fun UiRun.pixelOf(session: Session, at: Vec3): Offset? {
    val bounds = modelViewBounds()
    return step("finding where the model point is on the window") {
        session.view.camera.project(at, bounds.width.toInt(), bounds.height.toInt())?.pixel
            ?.let { bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()) }
    }
}

/**
 * `inspector-order` (report 461): a new document with a round post. Its round face, its flat top, the post and its
 * volume picked in turn: in each inspector no control stands under a value it only reads, as Diameter, Centre or Area.
 */
internal fun UiRun.inspectorOrder(): String {
    val session = newDocumentWith("Post", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "20 mm"))
    val (round, top, body) = step("the post's round face, top and volume") {
        val faces = session.view.drawing.scene.faces
        Triple(
            faces.firstOrNull { it.face.surface is Cylinder } ?: fail("$name: the post has no round face"),
            faces.firstOrNull { (it.face.surface as? Plane)?.frame?.z?.z?.let { z -> z > UP } == true }
                ?: fail("$name: the post has no top"),
            session.evaluation.bodies.keys.first(),
        )
    }
    val picks = listOf(
        "its round face" to Selection.Faces(listOf(round)),
        "its top" to Selection.Faces(listOf(top)),
        "the post" to Selection.Feature(body.creator),
        "its volume" to Selection.Body(body),
    )
    val wrong = picks.mapNotNull { (what, pick) ->
        step("picking $what") { session.view.select(pick) }
        val read = settles("$what's readings", INSPECTOR_WAIT_SECONDS) { nodesTagged(READING).isNotEmpty() }
        if (!read && pick is Selection.Faces) return@mapNotNull "$what shows nothing it measures"
        val order = step("the inspector's rows, in order") {
            buildList { nodesTagged(INSPECTOR_PANEL).firstOrNull()?.let { walk(it, this) } }
        }
        val first = order.indexOfFirst { it == null }
        order.drop(first.coerceAtLeast(0)).filterNotNull().takeIf { first >= 0 && it.isNotEmpty() }?.let { "$what: $it under a reading" }
    }
    if (wrong.isNotEmpty()) fail("$name: ${wrong.joinToString("; ")}")
    return "a round post's round face, top, element and volume picked: no control under a reading in any"
}

/** [node] and those under it, in order: null for a reading, a control's label for a control; a link to a pick is neither. */
private fun walk(node: SemanticsNode, into: MutableList<String?>) {
    val config = node.config
    val tag = config.getOrNull(SemanticsProperties.TestTag)
    when {
        tag == READING -> into += null
        tag == FACE_LINK -> Unit
        // The panel's own scroll arrows, not the inspector's.
        config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Scroll") } == true -> Unit
        SemanticsActions.SetText in config || SemanticsProperties.ToggleableState in config || SemanticsActions.OnClick in config ->
            into += tag ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "a control"
        else -> node.children.forEach { walk(it, into) }
    }
}

/**
 * `two-code-blocks` (report 481): a new document, two code blocks added by Add code element. The first picked, so the
 * window asks at every frame whether it converts, while the second's script is changed again and again, as a drag
 * changes it: every change is made, no script refuses to start while another runs, and the window keeps drawing.
 */
internal fun UiRun.twoCodeBlocks(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    repeat(2) { i ->
        if (!step("Add code element, ${i + 1}") { workspace.runCommand(Commands.ADD_CODE) }) fail("$name: Add code element did not run")
        settled(session, "code block ${i + 1} made").takeIf { it.isNotEmpty() }?.let { fail("$name: code block ${i + 1}: $it") }
    }
    val blocks = step("the code blocks") { session.part.features.filter { it.definition is CodeFeature }.map { it.id } }
    if (blocks.size != 2) fail("$name: two Add code element made ${blocks.size} code blocks")
    step("picking the first block") { session.view.select(Selection.Feature(blocks[0])) }
    repeat(CODE_CHANGES) { i ->
        step("the second block's box made ${CODE_SIZE + i} mm") {
            workspace.available(CONVERT)
            val size = "${CODE_SIZE + i}.mm"
            session.change(
                session.part.updating(blocks[1]) {
                    it.copy(definition = (it.definition as CodeFeature).copy(source = "val box by volume(box($size, $size, $size))\n"))
                },
            )
        }
        frame("the frame after change ${i + 1}")
    }
    val problems = settled(session, "the code blocks after the changes")
    if (problems.isNotEmpty()) fail("$name: the code blocks: ${problems.joinToString("; ")}")
    val volumes = step("the blocks' volumes") { session.evaluation.bodies.keys.count { it.creator in blocks } }
    if (volumes != 2) fail("$name: the two code blocks made $volumes volumes")
    if (!drawn(pictured("the frame of both blocks"))) fail("$name: the model is not drawn after the changes")
    return "two code blocks, the first picked, the second changed $CODE_CHANGES times: each made, nothing refused"
}

private const val CODE_CHANGES = 20
private const val CODE_SIZE = 10

/**
 * `typed-live` (report 489): a new document's box picked, its Distance clicked and 35 typed: the box takes 35 mm as
 * typing pauses, the box still open to type in; Escape puts the 20 mm back, with nothing left to undo.
 */
internal fun UiRun.typedLive(): String {
    val (session, box) = boxDocument()
    step("picking the box") { session.view.select(Selection.Feature(box.creator)) }
    val field = "$NUMBER_FIELD:Distance"
    if (!settles("the box's Distance", INSPECTOR_WAIT_SECONDS) { nodesTagged(field).isNotEmpty() }) fail("$name: the box shows no Distance")
    val history = step("the undo steps") { session.undoSteps.size }
    fun distance() = step("the box's distance") { (session.part.feature(box.creator).definition as ExtrudeFeature).distance }
    val before = distance()
    clickAt(step("finding Distance") { nodesTagged(field).first().boundsInRoot.center }, "the box's Distance")
    // Typed only once the click has put the caret in Distance: keys sent before land nowhere, as on a slow PC.
    if (!settles("Distance open to type in") { focused(field) }) fail("$name: a click on Distance did not open it to type in")
    key(KeyEvent.VK_3, '3', "3")
    key(KeyEvent.VK_5, '5', "5")
    if (!settles("35 taken as typing pauses") { distance().trim().startsWith("35") }) {
        fail("$name: 35 typed in Distance was not taken live: the box's distance is ${distance()}")
    }
    if (step("Distance still there") { nodesTagged(field).isEmpty() }) fail("$name: taking 35 live closed the box typed in")
    settled(session, "the box 35 mm")
    key(KeyEvent.VK_ESCAPE, '\u001b', "Escape in Distance")
    if (!settles("the box put back") { distance() == before }) fail("$name: Escape left the box's distance ${distance()}, not $before")
    settled(session, "the box put back")
    val steps = step("the undo steps") { session.undoSteps }
    if (steps.size != history) fail("$name: Escape left ${steps.size - history} steps to undo: ${steps.take(steps.size - history)}")
    return "35 typed in a box's Distance: taken as typing paused, the box open; Escape put $before back, nothing to undo"
}

/**
 * `sketch-text` (report 509): a new document's box, a new sketch, the text tool taken and the sketch clicked: a text is
 * written there, "Text", and picked to be typed over.
 */
internal fun UiRun.sketchText(): String {
    val (session, _) = boxDocument()
    val sketch = step("a new sketch, the text tool taken") {
        session.newSketch()
        session.view.sketch.feature?.also { session.view.sketch.use(SketchTool.TEXT) }
    } ?: fail("$name: a new sketch did not open")
    frame("the frame of the new sketch")
    val at = pixelOf(session, session.view.camera.target) ?: fail("$name: the sketch's middle is out of view")
    clickAt(at, "the sketch, with the text tool")
    if (!settles("the text written") { sketchOf(session, sketch)?.texts?.size == 1 }) {
        fail("$name: a click with the text tool wrote ${step("the texts") { sketchOf(session, sketch)?.texts }} texts")
    }
    val (text, picked) = step("the text and what is picked") {
        sketchOf(session, sketch)!!.texts.single() to session.view.sketch.picked
    }
    if (text.text != NEW_TEXT) fail("$name: the text written reads \"${text.text}\", not \"$NEW_TEXT\"")
    if (picked != listOf(SketchItem.Text(text.id))) fail("$name: the text written is not picked: $picked")
    step("closing the sketch") { session.view.sketch.open(null) }
    return "the text tool's click wrote \"$NEW_TEXT\" in a new sketch, picked to be typed over"
}

/**
 * `composite-one-solid` (report 519): a new document, an L of a floor and a wall in one composite element. The edge
 * where they meet picked and Fillet, Enter: the fillet goes after the composite, not inside it, and the L stays one
 * solid with nothing wrong.
 */
internal fun UiRun.compositeOneSolid(): String {
    val (session, floor, wall) = step("a new document with an L in a composite") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (start, tray) = session.part.addingElement("tray")
        val (floored, floor) = start.adding("floor", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "2 mm"), element = tray)
        val (walled, wall) = floored.adding(
            "wall",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "2 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "2 mm")),
            element = tray,
        )
        session.change(walled)
        Triple(session, floor, wall)
    }
    settled(session, "the L made").takeIf { it.isNotEmpty() }?.let { fail("$name: the L: ${it.joinToString("; ")}") }
    val solid = step("the L's volumes") { session.evaluation.bodies.keys.toList() }.singleOrNull()
        ?: fail("$name: the composite made ${session.evaluation.bodies.size} volumes, not one solid")
    step("picking the edge where the wall meets the floor") {
        val faces = setOf(FaceName("${floor.value}.top"), FaceName("${wall.value}.side2"))
        val (a, b) = faces.toList()
        val edge = Blends.edgesBetween(bodyOf(session, solid), a, b).firstOrNull() ?: fail("$name: no edge where the wall meets the floor")
        session.view.select(Selection.Edges(listOf(EdgeKey(solid.value, edge, faces))))
    }
    if (!step("Fillet") {
            workspace.runCommand(Commands.FILLET)
        }
    ) {
        fail("$name: Fillet is not offered for the edge where the L's pieces meet")
    }
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    val problems = settled(session, "the fillet made")
    val (fillet, volumes) = step("the fillet and the volumes") { session.part.features.last() to session.evaluation.bodies.size }
    val wrong = listOfNotNull(
        "problems: ${problems.joinToString("; ")}".takeIf { problems.isNotEmpty() },
        "the fillet stands inside ${fillet.element}, not after the composite".takeIf { fillet.element != null },
        "$volumes volumes, not one solid".takeIf { volumes != 1 },
    )
    if (wrong.isNotEmpty()) fail("$name: a fillet where the L's pieces meet: ${wrong.joinToString("; ")}")
    if (!drawn(pictured("the frame of the filleted L"))) fail("$name: the filleted L is not drawn")
    return "an L of two pieces in a composite, one solid; the edge where they meet filleted after the composite, one solid still"
}

/**
 * `add-part-plus` (report 545): the plus at the top of the hierarchy, clicked, lists Add part, which adds a part.
 */
internal fun UiRun.addPartPlus(): String {
    val (session, _) = boxDocument()
    val plus = step("finding the plus") {
        nodesTagged("$PANEL:${Panel.ELEMENTS.title}").firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == ADD_BUTTON }
            ?.boundsInRoot
    } ?: fail("$name: the Elements panel shows no plus")
    val parts = step("counting the parts") { session.document.parts.size }
    clickAt(plus.center, "the plus")
    val row = {
        nodesTagged(ADD_MENU).firstOrNull {
            it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == ADD_PART_TITLE } ==
                true
        }
    }
    if (!settles("the plus's menu") { row() != null }) fail("$name: the plus's menu does not list $ADD_PART_TITLE")
    clickAt(step("finding $ADD_PART_TITLE") { row()!!.boundsInRoot.center }, ADD_PART_TITLE)
    if (!settles("the part added") { session.document.parts.size == parts + 1 }) {
        fail("$name: $ADD_PART_TITLE left ${session.document.parts.size} parts, not ${parts + 1}")
    }
    return "the plus at the top of the Elements panel lists $ADD_PART_TITLE, which added a part"
}

/**
 * `construction-point-click` (report 547): a new document's box, a construction point in the middle of its top and
 * another standing clear above it, as in her screenshot. Each clicked where it is seen is picked, not the face behind.
 */
internal fun UiRun.constructionPointClick(): String {
    val (session, box) = boxDocument()
    val top = step("the box's size") { bodyOf(session, box).bounds }
    val middle = Vec3((top.min.x + top.max.x) / 2, (top.min.y + top.max.y) / 2, top.max.z)
    val points = listOf("on the top" to middle, "clear above it" to middle + Vec3(0.0, 0.0, CLEAR_ABOVE))
    val made = points.map { (what, at) ->
        val id = step("a construction point $what") {
            val (part, id) = session.part.adding(
                "point $what",
                ConstructionFeature(Datum.Point(listOf(at.x, at.y, at.z).map { "%.3f mm".format(it) })),
            )
            session.change(part)
            id
        }
        settled(session, "the point $what made").takeIf { it.isNotEmpty() }?.let { fail("$name: the point $what: $it") }
        Triple(what, at, id)
    }
    step("picking nothing") { session.view.select(Selection.Empty) }
    made.forEach { (what, at, id) ->
        clickAt(pixelOf(session, at) ?: fail("$name: the point $what is out of view"), "the point $what")
        if (!settles("the point $what picked") { session.view.selection == Selection.Feature(id) }) {
            fail("$name: a click on the construction point $what picked ${session.view.selection}")
        }
    }
    return "construction points on a box's top and clear above it, each picked by a click where it is seen"
}

private const val CLEAR_ABOVE = 20.0
private const val UP = 0.99

/** A new document with [definition] made in it as [named], framed and drawn. */
private fun UiRun.newDocumentWith(named: String, definition: ExtrudeFeature): Session {
    val session = step("a new document with $named") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.adding(named, definition).first)
        session
    }
    settled(session, "$named made").takeIf { it.isNotEmpty() }?.let { fail("$name: $named made: ${it.joinToString("; ")}") }
    step("framing $named") { session.view.frame() }
    if (!settles("$named drawn") { drawn(pictured("the frame of $named")) }) fail("$name: $named is not drawn")
    return session
}
