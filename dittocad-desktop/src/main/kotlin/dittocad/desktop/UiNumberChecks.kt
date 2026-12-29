package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.blend.Blends
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.numbers.floatingPointArtifacts
import dittocad.ui.ALL_LINKS
import dittocad.ui.Commands
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.HandleName
import dittocad.ui.LINK_CHOICE
import dittocad.ui.LOCATION_ROW
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchItem
import dittocad.ui.Tab
import dittocad.ui.ToolHandle
import dittocad.ui.XYZ_FIELD
import dittocad.ui.change
import dittocad.ui.labelsDrawn
import dittocad.ui.newDocument
import dittocad.ui.openSketch
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import java.awt.event.KeyEvent
import java.io.File
import kotlin.math.abs

internal const val NUMBERS_SKETCH_CHECK = "numbers-sketch"
internal const val NUMBERS_UNLINKED_CHECK = "numbers-unlinked"
internal const val NUMBERS_SCALED_CHECK = "numbers-scaled"
internal const val NUMBERS_PALETTE_CHECK = "numbers-palette"
internal const val NUMBERS_REOPENED_CHECK = "numbers-reopened"

/**
 * `numbers-sketch`: a new document's sketch of a line and a circle, opened. The line's free end dragged by the pointer,
 * then the circle's rim, each picked after: every number shown as they go and at rest is a plain decimal.
 * The run's model is in front again.
 */
internal fun UiRun.numbersInSketch(): String {
    val model = workspace.shown
    val (session, sketch) = step("a new document with a sketch of a line and a circle, opened") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (pointed, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (ended, end) = pointed.addingPoint(LINE_END.x, LINE_END.y)
        val (centred, centre) = ended.addingCurve { SketchCurve.Line(it, start, end) }.first.addingPoint(ROUND.x, ROUND.y)
        val round = centred.addingCurve { SketchCurve.Circle(it, centre, ROUND_RADIUS) }.first
        val (part, sketch) = session.part.adding("outline", SketchFeature(round))
        session.change(part)
        session.openSketch(sketch)
        session to sketch
    }
    val numbers = NumbersSeen(this)
    settled(session, "the sketch made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    settles("the view turned to the sketch") { session.view.turning == null }
    fun drawn(): SketchDefinition = step("the sketch") { (session.part.feature(sketch).definition as SketchFeature).sketch }
    val before = drawn()
    val (line, round) = before.curves.map { it.id }
    dragged(session, LINE_END, "the line's end", numbers)
    step("picking the line's end") { session.view.sketch.pick(SketchItem.Point(before.points[1].id), adding = false) }
    numbers.read("the line's end picked")
    step("picking the line") { session.view.sketch.pick(SketchItem.Curve(line), adding = false) }
    numbers.read("the line picked")
    dragged(session, ROUND + Vec3(ROUND_RADIUS, 0.0, 0.0), "the circle's rim", numbers)
    step("picking the circle") { session.view.sketch.pick(SketchItem.Curve(round), adding = false) }
    numbers.read("the circle picked")
    val after = drawn()
    if (after.points[1] == before.points[1]) fail("$name: the line's end dragged stayed at ${after.points[1]}")
    if (after.curves[1] == before.curves[1]) fail("$name: the circle's rim dragged left it ${after.curves[1]}")
    step("closing the sketch, the run's model in front") {
        session.view.sketch.open(null)
        workspace.show(model)
    }
    return "a sketch's line end and a circle's rim dragged: ${numbers.said()}"
}

/** The point [at] of the sketch open on XY pressed on and dragged, every number shown read at each step's frame. */
private fun UiRun.dragged(session: Session, at: Vec3, what: String, numbers: NumbersSeen) {
    val pixel = pixelOf(session, at) ?: fail("$name: $what is out of view")
    clickAt(pixel, what, dragTo = pixel + SKETCH_DRAG, each = { numbers.read("$what dragged") })
    settled(session, "$what let go").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
}

/**
 * `numbers-unlinked`: a new document's hexagonal prism, no corner of it at a round place. A construction plane made on
 * its top and a point at the middle of a top edge, each unlinked by Unlink's keys, then moved by M and its arrow: the
 * places they are left at, found on the geometry, are kept as plain decimals, and every number shown is one.
 */
internal fun UiRun.numbersUnlinked(): String {
    val session = newDocumentWith("Prism", ExtrudeFeature(ProfileDefinition.Polygon(PRISM_RADIUS, "6", "10 deg"), PRISM_HEIGHT))
    val box = step("the prism") { session.evaluation.bodies.keys.single() }
    val (top, side) = step("the prism's top and a side") {
        listOf("top", "side0").map { FaceName("${box.creator.value}.$it") }
    }
    val plane = made(session, Commands.PLANE_ON_FACE, "Plane on face") {
        Selection.Faces(listOf(FaceKey(box.value, checkNotNull(bodyOf(session, box).faceOfName(top)) { "no face $top" })))
    }
    val point = made(session, Commands.POINT_AT_MIDPOINT, "Point at midpoint") {
        val edge = Blends.edgesBetween(bodyOf(session, box), top, side).singleOrNull()
            ?: fail("$name: no single edge between $top and $side")
        Selection.Edges(listOf(EdgeKey(box.value, edge, setOf(top, side))))
    }
    val numbers = NumbersSeen(this)
    val places = listOf("plane" to plane, "point" to point).map { (what, feature) -> what to unlinked(session, feature, what, numbers) }
    return "a prism's top plane and edge point unlinked, left at ${places.joinToString { (what, at) -> "$what $at" }}: ${numbers.said()}"
}

/** [feature] picked and unlinked by its keys, then moved by M and its arrow; the location it was left at. */
private fun UiRun.unlinked(session: Session, feature: FeatureId, what: String, numbers: NumbersSeen): List<String> {
    if (!tied(session, feature)) fail("$name: the $what is not linked")
    step("picking the $what") { session.view.select(Selection.Feature(feature)) }
    numbers.read("the $what linked")
    val keys = pressUnlink()
    // One held by several links asks which to cut.
    if (settles("the list of links") { session.view.choosingLink && nodesTagged(LINK_CHOICE, prefix = true).isNotEmpty() }) {
        val all = step(ALL_LINKS) { nodesTagged(LINK_CHOICE, prefix = true).last().boundsInRoot.center }
        clickAt(all, ALL_LINKS)
    }
    if (!settles("the $what unlinked") { !tied(session, feature) }) fail("$name: $keys (Unlink) left the $what linked")
    settled(session, "the $what unlinked")
    numbers.read("the $what unlinked")
    // Where it was left is its location.
    val kept = step("the $what's location") { session.part.feature(feature).location }
    if (kept.any { floatingPointArtifacts(it).isNotEmpty() }) fail("$name: the $what unlinked is kept at $kept")
    if (kept.none(DECIMAL::containsMatchIn)) fail("$name: the $what unlinked stands at $kept, no place that is not round")
    shownAt(kept, "the $what's inspector")
    key(KeyEvent.VK_M, 'm', "M, Move")
    if (!settles("the move tool open") { session.view.tool != null }) fail("$name: M on the $what unlinked opened no move tool")
    shownAt(kept, "the move tool")
    val arrow = handleAt("$DRAG_HANDLE:${HandleName.LOCATION.last()}") ?: fail("$name: the $what unlinked shows no arrow to move it by")
    clickAt(arrow, "the $what's arrow", dragTo = arrow + TOP_DRAG, each = { numbers.read("the $what dragged") })
    settled(session, "the $what let go").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    numbers.read("the $what moved")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the $what's move kept")
    val moved = step("the $what's location, moved") { session.part.feature(feature).location }
    if (moved == kept || moved.any { floatingPointArtifacts(it).isNotEmpty() }) fail("$name: the $what moved from $kept is kept at $moved")
    return kept
}

/** Fails unless the boxes of a location shown in [where] say [place]. */
private fun UiRun.shownAt(place: List<String>, where: String) {
    val wanted = place.map { it.removeSuffix(" mm") }
    fun shown() = nodesTagged("$XYZ_FIELD:$LOCATION_ROW")
        .flatMap {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty()
        }.map { plain(it.text).removeSuffix("mm").trim() }.filter(DIGIT::containsMatchIn)
    if (!settles("the place shown in $where") { shown() == wanted }) {
        fail("$name: $where shows ${step("the place") { shown() }}, not the place $wanted")
    }
}

/**
 * `numbers-scaled`: a new document's box, its top dragged by its arrow, then the box picked, S pressed and the scale
 * tool's handle dragged, all by the pointer: every number shown as they go and at rest is a plain decimal.
 */
internal fun UiRun.numbersScaled(): String {
    val (session, box) = boxDocument()
    val numbers = NumbersSeen(this)
    topDragged(session, box, numbers)
    step("picking the box") { session.view.select(Selection.Feature(box.creator)) }
    numbers.read("the box picked")
    key(KeyEvent.VK_S, 's', "S, Scale")
    if (step("Scale open") { session.view.tool?.handle } != ToolHandle.SCALE) fail("$name: S on the box picked did not open Scale")
    settles("the scale handle shown") { nodesTagged("$DRAG_HANDLE:${HandleName.SCALE}").isNotEmpty() }
    val grip = handleAt("$DRAG_HANDLE:${HandleName.SCALE} X") ?: fail("$name: Scale shows no handle of its own")
    val from = pixelOf(session, Vec3.ZERO) ?: fail("$name: the box's origin is out of view")
    clickAt(grip, "the scale handle", dragTo = grip + (grip - from) * SCALE_DRAG, each = { numbers.read("the scale handle dragged") })
    settled(session, "the box scaled").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    numbers.read("the box scaled")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the scale kept")
    val scale = step("the box's scale") { session.part.feature(box.creator).scale }
    if (scale == "1") fail("$name: the scale handle dragged left the box's scale at 1")
    listOf(
        "the box" to Selection.Feature(box.creator),
        "its volume" to Selection.Body(box),
        "its top" to Selection.Faces(listOfNotNull(step("the top") { topOf(session, box) })),
    ).forEach { (what, pick) ->
        step("picking $what") { session.view.select(pick) }
        numbers.read("$what, scaled, picked")
    }
    return "a box's top dragged, then the box scaled to $scale by its handle: ${numbers.said()}"
}

/** [box]'s top picked by a click and dragged by its arrow, every number shown read at each step's frame. */
private fun UiRun.topDragged(session: Session, box: BodyId, numbers: NumbersSeen) {
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    clickAt(faceMiddle(session, top) ?: fail("$name: the box's top is not in view"), "the box's top")
    numbers.read("the top picked")
    val height = step("the box's height") { bodyOf(session, box).bounds.maxZ }
    val arrow = handleAt(DRAG_HANDLE) ?: fail("$name: the box's top shows no arrow")
    clickAt(arrow, "the top's arrow", dragTo = arrow + TOP_DRAG, each = { numbers.read("the top dragged") })
    settled(session, "the top dragged").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val raised = step("the box's height, dragged") { bodyOf(session, box).bounds.maxZ }
    if (abs(raised - height) < MOVED) fail("$name: the top's arrow dragged moved nothing")
    numbers.read("the top let go")
}

/** Where the one drag handle whose tag begins [tag] is on the window; null where none or several show. */
private fun UiRun.handleAt(tag: String): Offset? =
    step("finding the handle") { nodesTagged(tag, prefix = true).singleOrNull()?.boundsInRoot?.center }

/**
 * `numbers-palette`: a new document whose parameters come out at no round double, one kept with a double's own rounding
 * in it. Each searched for in the command palette, the palette lists it with its value as a plain decimal.
 */
internal fun UiRun.numbersInPalette(): String {
    val (session, _) = boxDocument()
    step("the parameters") {
        session.change(PALETTE_PARAMETERS.fold(session.part) { part, (parameter, given, _) -> part.withParameter(parameter, given) })
    }
    settled(session, "the parameters given").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val numbers = NumbersSeen(this)
    PALETTE_PARAMETERS.forEach { (parameter, _, says) ->
        step("opening the palette") { workspace.paletteOpen = true }
        if (!settles("the palette taking the keyboard") { focusedNamed(PALETTE_SEARCH) }) {
            fail("$name: the palette opens without the keyboard")
        }
        typed(parameter)
        if (!settles("the palette listing $parameter") { textsShown().any { says in plain(it) } }) {
            fail("$name: the palette, searched for $parameter, does not say $says: ${step("the texts") { textsShown() }}")
        }
        numbers.read("the palette, $parameter")
        key(KeyEvent.VK_ESCAPE, what = "Escape")
        if (!settles("the palette closed") { !workspace.paletteOpen }) step("closing the palette") { workspace.paletteOpen = false }
    }
    return "the palette searched for ${PALETTE_PARAMETERS.size} parameters: ${numbers.said()}"
}

/**
 * `numbers-reopened`: a file whose block is kept with a double's own rounding, opened; the block's top dragged by its
 * arrow, Ctrl+S, its tab closed and the file opened again. Every number shown is a plain decimal, and the block, its
 * volume and its top read in the inspector as they did before it was saved. The run's model is in front again.
 */
internal fun UiRun.numbersReopened(): String {
    val before = workspace.shown
    val files = checkNotNull(workspace.files) { "The desktop opens files" }
    val file = File(checkFolder("numbers-reopened").toFile(), "numbers.dittocad")
    step("writing the block's file") { file.writeText(DocumentFormat.encode(roundingBlock())) }
    val opened = openedFrom(files, file)
    val numbers = NumbersSeen(this)
    settled(opened, "the file opened").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    if (!settles("the block drawn") { drawn(pictured("the frame of the block")) }) fail("$name: the file opened draws no block")
    val block = step("the block") { opened.evaluation.bodies.keys.single() }
    topDragged(opened, block, numbers)
    val shown = inspected(opened, block, numbers, "before it was saved")
    ctrlHeld = true
    key(KeyEvent.VK_S, what = "Ctrl+S")
    ctrlHeld = false
    if (!settles("the file saved") { !opened.dirty }) fail("$name: Ctrl+S left the tab unsaved: ${files.failure}")
    step("closing its tab") { workspace.close(Tab.Part(opened)) }
    if (!settles("its tab closed") { opened !in workspace.documents }) fail("$name: the saved tab did not close")
    val again = openedFrom(files, file)
    settled(again, "the file opened again").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val reopened = inspected(again, block, numbers, "opened again")
    if (reopened != shown) fail("$name: opened again, the inspector shows $reopened, not $shown")
    step("closing it, the run's model in front") {
        workspace.close(Tab.Part(again))
        workspace.show(before)
    }
    return "a file of a block with rounding in it, its top dragged, saved and opened again, shows the same: ${numbers.said()}"
}

/** What the inspector shows with a number in it as [block], its volume and its top are picked in turn. */
private fun UiRun.inspected(session: Session, block: BodyId, numbers: NumbersSeen, stage: String): List<List<String>> = listOf(
    Triple("the block", null) { Selection.Feature(block.creator) },
    Triple("its volume", "mm³") { Selection.Body(block) },
    Triple("its top", "mm²") { Selection.Faces(listOfNotNull(topOf(session, block))) },
).map { (what, measure, pick) ->
    step("picking $what") { session.view.select(pick()) }
    // What is measured shows once it is worked out, off the window's thread: read before that, it would be missing.
    if (measure != null && !settles("$what measured") { inspectorNodes().flatMap(::textsOf).any { measure in it } }) {
        fail("$name: the inspector does not say $what in $measure $stage")
    }
    fun shown() = inspectorNodes().flatMap(::textsOf).filter { DIGIT.containsMatchIn(it) }
    if (!settles("$what in the inspector") { shown().isNotEmpty() }) fail("$name: the inspector shows no number of $what $stage")
    numbers.read("$what $stage")
    step("the inspector") { shown() }
}

/** A document of one block, each of its sizes kept as a double prints it. */
private fun roundingBlock() = Document().updatingPart(PartId("P1")) { part ->
    val profile = ProfileDefinition.Rectangle("40.300000000000004 mm", "29.999999999999996 mm")
    part.copy(name = "Block").adding("block", ExtrudeFeature(profile, "10.000000000000002 mm")).first
}

/**
 * Every number the window shows, in its rows, boxes, popups and drawn on the model, as [read] finds them: the check fails
 * at the first with a double's rounding in it or with more than the project's four decimals. A value under a hundredth
 * may have more, to three significant digits, and a box being typed in shows all the digits its value is kept with.
 */
private class NumbersSeen(private val run: UiRun) {
    private val seen = LinkedHashSet<String>()

    /** Reads every number shown once the window has nothing left to do, as [stage]. */
    fun read(stage: String) {
        run.frame("the frame of $stage")
        val (resting, typed) = run.step("reading the numbers of $stage") {
            val (typed, resting) = run.nodes.partition { it.config.getOrNull(SemanticsProperties.Focused) == true && typedIn(it) != null }
            val still = resting.flatMap(::textsOf) + labelsDrawn()
            still.filter(DIGIT::containsMatchIn) to typed.flatMap(::textsOf).filter(DIGIT::containsMatchIn)
        }
        val wrong = (resting + typed).filter { floatingPointArtifacts(plain(it)).isNotEmpty() } + resting.filter(::tooLong)
        if (wrong.isNotEmpty()) run.fail("${run.name}: $stage, the window shows ${wrong.distinct().map(::plain)}")
        seen += resting.map(::plain)
    }

    /** The numbers read that are not whole, said for the check's line; it fails where there were none to look at. */
    fun said(): String = seen.filter { DECIMAL.containsMatchIn(it) }
        .ifEmpty { run.fail("${run.name}: no number shown had decimals: $seen") }
        .joinToString(" | ", "shown as plain decimals: ")
}

private fun UiRun.fail(message: String): Nothing = dittocad.desktop.fail(message)

/** The texts [node] shows: its words, what a box in it holds as drawn, and what an icon is read by. */
internal fun textsOf(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
    listOfNotNull(typedIn(node)) + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

/** What the box [node] shows, where it is one. */
private fun typedIn(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.EditableText)?.text

/** Every text the window shows, read within a step. */
internal fun UiRun.textsShown(): List<String> = nodes.flatMap(::textsOf)

/** [text] with the narrow space a unit is drawn after written as a plain one. */
private fun plain(text: String): String = text.replace('\u202F', ' ')

/** Whether [text] shows a number of more than four decimals that is not a small one to three significant digits. */
private fun tooLong(text: String): Boolean = DECIMAL.findAll(text).map { it.value }.any { number ->
    val small = number.toDouble() < SMALL && number.filter { it != '.' }.trimStart('0').length <= SIGNIFICANT
    number.substringAfter('.').length > DECIMALS && !small
}

private val DIGIT = Regex("""\d""")
private val DECIMAL = Regex("""\d+\.\d+""")
private const val DECIMALS = 4
private const val SIGNIFICANT = 3
private const val SMALL = 0.01
private const val MOVED = 0.01

private val LINE_END = Vec3(30.0, 10.0, 0.0)
private val ROUND = Vec3(10.0, -15.0, 0.0)
private const val ROUND_RADIUS = 5.0

// How far the pointer drags, in the check's pixels: no round step across or down.
private val SKETCH_DRAG = Offset(37f, -23f)
private val TOP_DRAG = Offset(3f, -47f)

/** How far the scale's handle is dragged on, of its length. */
private const val SCALE_DRAG = 0.37f

private const val PRISM_RADIUS = "20 mm / 3"
private const val PRISM_HEIGHT = "10 mm / 3"

/** A parameter's name, what gives it, and what the palette says of it. */
private val PALETTE_PARAMETERS = listOf(
    Triple("summed", "0.1 mm + 0.2 mm", "= 0.3 mm"),
    Triple("shared", "10 mm / 3", "= 3.3333 mm"),
    Triple("rounded", "19.999999999999996 mm", "20 mm = 20 mm"),
    Triple("tilted", "100 deg / 7", "= 14.2857"),
)

// What the palette's search is called.
private const val PALETTE_SEARCH = "Search commands, elements and parameters"
