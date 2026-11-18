package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PatternWay
import dittocad.model.document.SketchFeature
import dittocad.ui.PATTERN_PARTS
import dittocad.ui.Pick
import dittocad.ui.SKETCH_BAR
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Sweep
import dittocad.ui.frame
import dittocad.ui.newSketch
import dittocad.ui.select
import dittocad.viewport.EdgeKey
import kotlin.math.abs

/** The longest a bar or a command may take to show what it made. */
private const val SHOW_SECONDS = 30L

/** How near to parallel, as one less the cosine, a pattern's row must be to the edge picked for it. */
private const val PARALLEL = 1e-6

/** What the Sweep button says while it waits for a path, as its tooltip names it. */
private const val SWEEP_WAITS = "draw its path in another sketch first"

/**
 * What the window shows under the node tagged [tag], to be read within a [UiRun.step]: each button's description, as its
 * tooltip names it, and whether it is enabled, as the window draws it lit or dimmed.
 */
private fun UiRun.buttonsUnder(tag: String): List<Pair<String, Boolean>> = nodesTagged(tag).mapNotNull { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        ?.let { it to (SemanticsProperties.Disabled !in node.config) }
}

/**
 * A new sketch opened in the part being edited, or in the document's first part where it is looked at whole: its bar
 * shows Extrude, Cut, Revolve and Sweep (report 502), and, the part holding no other sketch to give it a path, Sweep
 * dimmed with its tooltip saying it waits for a path, the other three lit. The sketch is closed after.
 */
internal fun UiRun.sketchBar(session: Session): String {
    step("entering a part") {
        if (!session.view.inPart) session.view.enterPart(session.document.parts.first().id)
        session.view.select(Selection.Empty)
    }
    settled(session, "the part entered")
    val sketches = step("counting the part's sketches") { session.part.features.count { it.definition is SketchFeature } }
    if (sketches > 0) fail("$name: ${session.part.name} holds $sketches sketches already: a path for Sweep may be among them")
    step("opening a new sketch") { session.newSketch() }
    val wanted = listOf(Sweep.EXTRUDE, Sweep.CUT, Sweep.REVOLVE, Sweep.SWEEP).map { it.title }
    var shown = emptyList<Pair<String, Boolean>>()
    val all = settles("the sketch's bar", SHOW_SECONDS) {
        shown = buttonsUnder(SKETCH_BAR)
        wanted.all { title -> shown.any { it.first.startsWith(title) } }
    }
    if (!all) fail("$name: the open sketch's bar shows ${shown.map { it.first }}, not all of $wanted")
    fun button(title: String) = shown.first { it.first.startsWith(title) }
    wanted.dropLast(1).filterNot { button(it).second }.takeIf { it.isNotEmpty() }?.let { fail("$name: $it dimmed on the sketch's bar") }
    val sweep = button(Sweep.SWEEP.title)
    if (sweep.second || SWEEP_WAITS !in sweep.first) fail("$name: with no path, Sweep shows as \"${sweep.first}\", enabled ${sweep.second}")
    step("closing the sketch") { session.view.sketch.open(null) }
    frame("the frame after closing the sketch")
    return "opened a sketch in ${session.part.name}: its bar shows ${wanted.joinToString()}, Sweep dimmed (\"${sweep.first}\")"
}

/**
 * The document looked at whole, a face of one part picked and a straight edge of another added to it, as a click and a
 * Ctrl+click on them pick them (through the view's own picking, not pointer events), then Pattern parts: its copies are
 * made along the edge at once, no click awaited, each drawn.
 */
internal fun UiRun.patternParts(session: Session): String {
    step("looking at the document whole") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        session.view.frame()
    }
    settled(session, "the document looked at whole")
    frame("the frame of the whole document")
    val (face, edge, direction) = step("finding a part's face and another part's straight edge") {
        val drawing = session.view.drawing
        val scene = drawing.scene
        val face = scene.faces.firstOrNull() ?: fail("$name: nothing drawn to pick")
        val part = drawing.partOf(face.body)
        // Of the other parts' straight edges, one not along X where there is one: the pattern's own first way is X.
        val edges = scene.bodies.filter { drawing.partOf(it.id) != part }.flatMap { body ->
            body.body.edges.mapNotNull { e -> (e.curve as? Line)?.let { Triple(face, EdgeKey(body.id, e, emptySet()), it.direction) } }
        }
        edges.firstOrNull { abs(it.third.x) < 1 - PARALLEL } ?: edges.firstOrNull()
            ?: fail("$name: no straight edge of a part other than ${partName(session, part)}")
    }
    val part = step("the face's part") { session.view.drawing.partOf(face.body) }
    step("picking the face, then the edge with Ctrl") {
        session.view.select(Pick.OnFace(face))
        session.view.select(Pick.OnEdge(edge), adding = true)
    }
    frame("the frame with the face and the edge picked")
    val picked = step("what is picked") { session.view.selection }
    if (picked != Selection.Mixed(listOf(face), listOf(edge), emptyList())) fail("$name: a face and a Ctrl-clicked edge picked $picked")
    val before = step("counting patterns") { session.document.patterns.map { it.name }.toSet() }
    if (!step("Pattern parts") { workspace.runCommand(PATTERN_PARTS) }) fail("$name: Pattern parts did not run on a face and an edge")
    settled(session, "the pattern evaluated")
    frame("the frame after Pattern parts")
    step("checking the pattern") {
        session.view.refused?.let { fail("$name: Pattern parts was refused: ${it.said}") }
        session.view.pickingForParts?.let { fail("$name: Pattern parts waits for a click ($it) though an edge was picked") }
    }
    val (pattern, row) = rowMade(session, before, direction)
    if (!drawn(frame("the frame of the copies"))) fail("$name: the model is not drawn after Pattern parts")
    val other = partName(session, session.view.drawing.partOf(edge.body))
    return "picked a face of ${partName(session, part)} and a straight edge of $other, " +
        "Pattern parts made ${pattern.copies.size} copies ${row.spacing} apart along the edge at once, each drawn"
}

/** The pattern of parts made since [before] named those there were: a row along [direction], its copies all made and drawn. */
private fun UiRun.rowMade(session: Session, before: Set<String>, direction: Vec3): Pair<PartPattern, PatternWay.Row> {
    val pattern = step("the new pattern") { session.document.patterns.firstOrNull { it.name !in before } }
        ?: fail("$name: Pattern parts made no pattern")
    val row = pattern.way as? PatternWay.Row ?: fail("$name: the pattern repeats ${pattern.way}, not in a row")
    val along = Vec3(row.direction[0], row.direction[1], row.direction[2])
    if (abs(along.normalized() dot direction.normalized()) <
        1 - PARALLEL
    ) {
        fail("$name: the row runs $along, not along the edge's $direction")
    }
    if (pattern.copies.size != row.count - 1) fail("$name: ${pattern.copies.size} copies for a row of ${row.count}")
    val drawn = step("the copies drawn") {
        val drawing = session.view.drawing
        pattern.copies.map { copy -> drawing.scene.bodies.count { drawing.partOf(it.id) == copy.part } }
    }
    if (drawn.any { it == 0 }) fail("$name: copies drawn with ${drawn.joinToString()} volumes each")
    return pattern to row
}

private fun partName(session: Session, part: PartId) = session.document.parts.firstOrNull { it.id == part }?.name ?: part.value
