package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.levels
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.movingPart
import dittocad.ui.ASSEMBLY_ROW
import dittocad.ui.Commands
import dittocad.ui.PART_ROW
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.change
import dittocad.ui.newDocument
import dittocad.ui.regionAt
import dittocad.viewport.Camera
import java.awt.event.KeyEvent
import kotlin.math.PI

/** Rows of [tag] placed in view whole, each once, top first. */
private fun UiRun.rowsOf(tag: String): List<Rect> = step("finding rows") {
    nodesTagged(tag).filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }.filter { it.height >= WHOLE }
        .sortedBy { it.top }.distinctBy { it.top }
}

/**
 * Tree: a row carried and let go just above another of its level stands before it there, and let go on an assembly's
 * row goes into that assembly; undo puts it back. [tag] the kind of row carried: an assembly's or a part's.
 */
internal fun UiRun.treeCarries(session: Session, tag: String): String? {
    step("letting go of what is picked") { session.view.select(Selection.Empty) }
    val rows = rowsOf(tag)
    val assemblies = rowsOf(ASSEMBLY_ROW)
    if (rows.size < 2) return "fewer than two rows of $tag in view"
    val before = session.document
    // Carried up, let go a little above the row above it: reordered, its level's order changed.
    val (moved, above) = rows[rows.size - 1] to rows[rows.size - 2]
    clickAt(moved.center, "a row carried up", dragTo = Offset(above.center.x, above.top + 2f))
    val reordered = session.document.levels() != before.levels()
    step("undoing the move") { if (session.document != before) session.undo() }
    // Let go on an assembly's row, not its own: into it.
    val into =
        assemblies.firstOrNull { it.top != moved.top && it.top != above.top }
            ?: return if (reordered) null else "carried up a row, the order stayed"
    val atDrop = session.document
    clickAt(moved.center, "a row carried onto an assembly", dragTo = into.center)
    val nested = session.document.levels().entries.any { (level, members) -> level != null && members !in atDrop.levels().values }
    step("undoing the nesting") { if (session.document != atDrop) session.undo() }
    return when {
        !reordered -> "carried up a row, the order stayed"
        !nested -> "let go on an assembly's row, it did not go into it"
        else -> null
    }
}

/**
 * A sketch picked, a region of it clicked on the model (the sketch staying picked), then E: the extrusion made is of
 * that region alone, and its distance field has the keyboard, so 7 typed and Enter make it 7 deep. In a new document of
 * two rectangles side by side.
 */
internal fun UiRun.regionExtrudes(): String? = gapOf {
    val session = step("a new document with a sketch of two rectangles") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val sketch = listOf(0.0, 40.0).fold(SketchDefinition()) { drawn, x -> rectangle(drawn, x) }
        session.change(session.part.adding("sketch", SketchFeature(sketch)).first)
        session.view.camera = Camera(Vec3(35.0, 10.0, 0.0), 150.0, -PI / 2, PI / 2)
        session
    }
    settled(session, "the sketch made")
    val sketch = FeatureId("F1")
    val solved = step("the sketch solved") { session.evaluation.sketches[sketch] } ?: gap("the sketch did not solve")
    val left = regionAt(solved, Vec2(15.0, 10.0)) ?: gap("no region in the left rectangle")
    step("picking the sketch") { session.view.select(Selection.Feature(sketch)) }
    val bounds = modelViewBounds()
    val at = step("finding the region on the window") {
        session.view.camera.project(Vec3(15.0, 10.0, 0.0), bounds.width.toInt(), bounds.height.toInt())?.pixel
    } ?: gap("the region is out of view")
    clickAt(bounds.topLeft + Offset(at.x.toFloat(), at.y.toFloat()), "the left region")
    val picked = session.view.selection
    if (picked != Selection.Regions(sketch, listOf(left))) gap("a click in the region picked $picked")
    key(KeyEvent.VK_E, 'e', "E")
    settled(session, "the extrusion made")
    val made = step("finding the extrusion") { session.part.features.lastOrNull { it.definition is ExtrudeFeature } }
        ?: gap("E made no extrusion")
    val profile = (made.definition as ExtrudeFeature).profile as? ProfileDefinition.Sketched
    if (profile?.regions != listOf(left)) gap("E extruded ${profile?.regions ?: "the whole sketch"}, not the region picked")
    // As a person sees the field open before typing: the keyboard is its within a moment of the tool opening.
    val typing = valueTyped(session, "the distance")
    key(KeyEvent.VK_7, '7', "7")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the distance typed")
    val distance = (session.part.feature(made.id).definition as ExtrudeFeature).distance
    when {
        !typing -> "the distance field did not have the keyboard as Extrude opened (distance now $distance)"
        distance.trim().removeSuffix("mm").trim() != "7" -> "7 and Enter typed made the distance $distance"
        else -> null
    }
}

/** What a flow found wrong, said as soon as it is found: the rest of the flow cannot be walked. */
internal class Gap(val said: String) : RuntimeException(said)

internal fun gap(said: String): Nothing = throw Gap(said)

/** [this], or a gap saying [said] where there is none. */
internal fun <T : Any> T?.orGap(said: String): T = this ?: gap(said)

/** What [walk] found wrong, or null; a [gap] stops it there. */
internal inline fun gapOf(walk: () -> String?): String? = try {
    walk()
} catch (found: Gap) {
    found.said
}

/** [drawn] with a 30 by 20 rectangle from ([x], 0). */
private fun rectangle(drawn: SketchDefinition, x: Double): SketchDefinition {
    val (points, corners) = listOf(x to 0.0, x + RECT_X to 0.0, x + RECT_X to RECT_Y, x to RECT_Y)
        .fold(drawn to emptyList<SketchPointId>()) { (next, ids), (px, py) ->
            next.addingPoint(px, py).let { (with, id) -> with to ids + id }
        }
    return corners.indices.fold(points) { next, i ->
        next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
    }
}

/**
 * Whether the value just made opened, on the model or in the inspector, and has the keyboard once the window has done
 * all it was asked: a field that had the keyboard before it opened never counts.
 */
private fun UiRun.valueTyped(session: Session, what: String): Boolean {
    val placed = settles("$what opened where it shows") { session.view.opening?.onModel != null || session.view.opening == null }
    idle("$what taking the keyboard")
    return placed && step("$what open") { session.view.opening != null } && workspace.keysOwned
}

private const val WHOLE = 30f
private const val RECT_X = 30.0
private const val RECT_Y = 20.0

/**
 * Sweep, as Extrude: a profile sketch picked and Sweep (the bar's button runs it): made along the sketch whose curve
 * starts on its plane; open as a tool; Escape takes it back; made again, Enter keeps it and ends the tool. In a new
 * document of a 4 mm square on XZ and a 30 mm line along y from its middle.
 */
internal fun UiRun.sweeps(): String? {
    val (session, profile) = step("a new document with a profile and a path") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val square = SketchDefinition(SketchPlane.XZ).let { drawn ->
            listOf(-2.0 to -2.0, 2.0 to -2.0, 2.0 to 2.0, -2.0 to 2.0)
                .fold(drawn to emptyList<SketchPointId>()) { (next, ids), (px, py) ->
                    next.addingPoint(px, py).let { (w, id) ->
                        w to
                            ids + id
                    }
                }
                .let { (points, corners) ->
                    corners.indices.fold(points) { next, i ->
                        next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first
                    }
                }
        }
        val line = SketchDefinition().addingPoint(0.0, 0.0).let { (a, p1) ->
            a.addingPoint(0.0, PATH).let { (b, p2) -> b.addingCurve { SketchCurve.Line(it, p1, p2) }.first }
        }
        val (withProfile, profile) = session.part.adding("profile", SketchFeature(square))
        session.change(withProfile.adding("path", SketchFeature(line)).first)
        session to profile
    }
    settled(session, "the sketches made")
    fun sweepOnce(): FeatureId? {
        step("picking the profile") { session.view.select(Selection.Feature(profile)) }
        if (!step("running Sweep") { workspace.runCommand(SketchCommands.SWEEP) }) return null
        settled(session, "the sweep made")
        return session.part.features.lastOrNull { it.definition is SweepFeature }?.id
    }
    val first = sweepOnce() ?: return "Sweep did not run on a profile sketch with a path starting on its plane"
    val done = step("its outcome") { session.evaluation.outcomes[first] is FeatureOutcome.Done }
    val open = session.view.operation == first
    val typing = valueTyped(session, "its portion")
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    settled(session, "the sweep taken back")
    val cancelled = first !in session.part.featurePlaces
    val second = sweepOnce() ?: return "Sweep did not run a second time"
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    settled(session, "the sweep kept")
    val kept = second in session.part.featurePlaces && session.view.operation == null
    return listOfNotNull(
        "it failed".takeIf { !done },
        "it did not open as a tool".takeIf { !open },
        "no value field had the keyboard as it opened".takeIf { !typing },
        "Escape did not take it back".takeIf { !cancelled },
        "Enter did not keep it and end the tool".takeIf { !kept },
    ).joinToString("; ").ifEmpty { null }
}

/**
 * A composite element is one solid outside its edit context: two blocks in it, the second turned 30 degrees about Z
 * across the first; looked at from the part, the edge where they meet is an edge of the one solid, and Chamfer, then
 * Fillet, on it work; its row picked, Pattern and Mirror repeat the whole solid. In a new document.
 */
internal fun UiRun.compositeBlends(): String? {
    val session = step("a new document with a composite of two blocks at an angle") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (withElement, pair) = session.part.addingElement("pair")
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "20 mm")
        val (withA, _) = withElement.adding("a", block, element = pair)
        val (withB, b) = withA.adding("b", block.copy(origin = listOf("10 mm", "0 mm", "0 mm")), element = pair)
        session.change(withB.updating(b) { it.located(it.location, listOf("0 deg", "0 deg", "30 deg"), it.origin) })
        session.view.enter(null)
        session
    }
    settled(session, "the composite made")
    val bodies = step("its bodies") { session.evaluation.bodies.size }
    if (bodies != 1) return "the composite is $bodies volumes, not one solid"
    val join = step("finding the edge where the blocks meet") {
        dittocad.ui.Pickables(session.view.shown).edges.map { it.key }.firstOrNull { edge ->
            edge.faces.map { makerOf(it).value }.toSet() == setOf("F1", "F2")
        }
    } ?: return "no edge of the one solid where the blocks meet"
    val results = listOf(Commands.CHAMFER, Commands.FILLET).map { command ->
        step("picking the join") { session.view.select(Selection.Edges(listOf(join))) }
        if (!step("running $command") { workspace.runCommand(command) }) return@map "$command did not run on the join"
        settled(session, "$command made")
        val made = session.part.features.last()
        val outcome = session.evaluation.outcomes[made.id]
        key(KeyEvent.VK_ENTER, '\n', "Enter")
        settled(session, "$command kept")
        step("undoing $command") { session.undo() }
        settled(session, "$command undone")
        if (outcome is FeatureOutcome.Done) null else "$command on the join: $outcome"
    }
    val faces = step("the solid's faces") { session.evaluation.bodies.values.single().solid.faces.size }
    val repeats = listOf(Commands.PATTERN, Commands.MIRROR).map { command ->
        step("picking the composite's row") { session.view.select(Selection.Element(session.part.elements.single().id)) }
        if (!step("running $command") { workspace.runCommand(command) }) return@map "$command is not offered on the composite"
        settled(session, "$command made")
        val made = session.part.features.last()
        val copies = step("the copies") { session.evaluation.bodies.values.map { it.solid.faces.size } }
        key(KeyEvent.VK_ESCAPE, '\u001b', "Escape")
        settled(session, "$command left")
        step("undoing $command") { if (made.id in session.part.featurePlaces) session.undo() }
        settled(session, "$command undone")
        when {
            session.evaluation.outcomes[made.id].let { it != null && it !is FeatureOutcome.Done } -> "$command of the composite failed"
            copies.size < 2 || copies.any { it != faces } -> "$command of the composite made solids of $copies faces, not the whole $faces"
            else -> null
        }
    }
    return (results + repeats).filterNotNull().joinToString("; ").ifEmpty { null }
}

private const val PATH = 30.0

/** Delete on a part picked takes it away and Ctrl+Z brings it back, in a new document of two parts. */
internal fun UiRun.deletesAndUndoesBuilt(): String? {
    val session = step("a new document of two parts") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val document = session.document.updatingPart(session.active) { it.adding("block", block).first }
            .addingPart("Second").let { (d, p) -> d.updatingPart(p) { it.adding("block", block).first } }
        session.changeDocument(document)
        session.view.enterPart(null)
        session
    }
    settled(session, "the document made")
    return deletesAndUndoes(session)
}

/**
 * Tree carries in a document made for it: two assemblies, each holding a part, and two parts beside them; an assembly's
 * row and a part's row each carried up a row and onto an assembly ([treeCarries]).
 */
internal fun UiRun.treeCarriesBuilt(tag: String): String? {
    val session = step("a new document of two assemblies and two parts") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val document = (1..2).fold(session.document.updatingPart(session.active) { it.adding("block", block).first }) { doc, n ->
            val (withAssembly, assembly) = doc.addingAssembly("Assembly $n")
            val (withPart, part) = withAssembly.addingPart("Held $n")
            withPart.movingPart(part, assembly).updatingPart(part) { it.adding("block", block).first }
        }.let { doc -> doc.addingPart("Loose").let { (d, p) -> d.updatingPart(p) { it.adding("block", block).first } } }
        session.changeDocument(document)
        session.view.enterPart(null)
        session
    }
    settled(session, "the document made")
    return treeCarries(session, tag)
}
