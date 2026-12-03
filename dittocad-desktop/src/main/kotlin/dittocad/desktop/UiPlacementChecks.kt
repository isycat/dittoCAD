// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.viewport.EdgeKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent

internal const val MADE_IN_PLACE_CHECK = "made-in-place"

/**
 * `made-in-place` (docs/ux-standards.md §15): a new document's box in an element, nothing open for editing. Its top
 * clicked and Shell chosen, Enter: the shell goes into the element, after the box, and the element stays closed. An
 * upright edge picked and Fillet chosen, Enter: the same for the fillet, never at the bottom of the part.
 */
internal fun UiRun.madeInPlace(): String {
    val (session, box) = boxDocument(HOLDER)
    val holder = step("the box's element") { session.part.elements.singleOrNull()?.id } ?: fail("$name: the box has no element")
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    val at = step("the top's middle") {
        top.face.edges.map { it.startVertex.position }.let { points -> points.reduce { a, b -> a + b } / points.size.toDouble() }
    }
    clickAt(pixelOf(session, at) ?: fail("$name: the top is out of view"), "the box's top")
    if (!settles("the top picked") {
            session.view.selection is Selection.Faces
        }
    ) {
        fail("$name: a click on the top picked ${session.view.selection}")
    }
    placed(session, holder, Commands.SHELL, "Shell")
    step("an upright edge picked") {
        val body = session.evaluation.solids.getValue(box)
        val faces = UPRIGHT.map { FaceName("${box.value}.$it") }
        val edge = Blends.edgesBetween(body, faces[0], faces[1]).single()
        session.view.select(Selection.Edges(listOf(EdgeKey(box.value, edge, faces.toSet()))))
    }
    placed(session, holder, Commands.FILLET, "Fillet")
    return "Shell on the top and Fillet on an upright edge of a box in an element each went into the element after " +
        "the box, the element left closed"
}

/** [command] run on what is picked and Enter: what it made lies in [holder], after the box, nothing left open. */
private fun UiRun.placed(session: Session, holder: dittocad.model.document.ElementId, command: String, what: String) {
    val count = step("the features") { session.part.features.size }
    if (!step(what) { workspace.runCommand(command) }) fail("$name: $what is not offered on what is picked")
    key(KeyEvent.VK_ENTER, '\n', "Enter, $what applied")
    if (!settles("$what made") { session.part.features.size == count + 1 && session.view.operation == null }) {
        fail("$name: $what and Enter left ${session.part.features.size} features, ${session.view.operation} open")
    }
    val made = step("what $what made") { session.part.features.last() }
    if (made.element != holder) fail("$name: $what went into ${made.element ?: "the part"}, not the box's element")
    if (session.view.editing != null) fail("$name: $what opened ${session.view.editing} for editing")
    // The order the evaluation of the part with it applied: read before that came, it was the one before, which does
    // not hold it at all (the deploy failed once so: "Shell applies before the box").
    settled(session, "$what evaluated")
    val order = step("the order applied") { session.evaluation.order }
    if (made.id !in order) fail("$name: $what is not applied: $order")
    val boxAt = order.indexOfFirst { id -> session.part.feature(id).name == BOX }
    if (order.indexOf(made.id) < boxAt) fail("$name: $what applies before the box")
}

private const val HOLDER = "Holder"
private val UPRIGHT = listOf("side0", "side1")
