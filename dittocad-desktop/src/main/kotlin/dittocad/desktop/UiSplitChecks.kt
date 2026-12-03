package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.check.MassProperties
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.SketchPlane
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.VOLUME_ROW
import dittocad.ui.change
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val PLANE_SPLIT_CHECK = "plane-split"

/**
 * `plane-split` (M5, split): a new document's 60 by 40 by 20 mm box and a construction plane 10 mm up. The box's row
 * clicked and the plane's clicked with Ctrl, then Cut and Enter: the box in two pieces of 60 by 40 by 10 mm, the plane
 * itself the one cutting element, nothing wrong; one undo takes the box back whole.
 */
internal fun UiRun.planeSplit(): String {
    val (session, box) = boxDocument()
    step("a construction plane 10 mm up") {
        val plane = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "$HALF_HEIGHT mm")))
        session.change(session.part.adding(PLANE, plane).first)
    }
    settled(session, "the plane made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val count = step("the features") { session.part.features.size }
    clickAt(featureRow(BOX).center, "$BOX's row")
    ctrlHeld = true
    try {
        clickAt(featureRow(PLANE).center, "$PLANE's row, with Ctrl")
    } finally {
        ctrlHeld = false
    }
    if (!settles("the box and the plane picked") { (session.view.selection as? Selection.Rows)?.rows?.size == 2 }) {
        fail("$name: the box's row and the plane's with Ctrl picked ${session.view.selection}")
    }
    if (!step("Cut") { workspace.runCommand(Commands.CUT) }) fail("$name: Cut is not offered for a box and a plane picked")
    key(KeyEvent.VK_ENTER, '\n', "Enter, the cut made")
    if (!settles("the cut made") { session.view.cut == null }) fail("$name: Enter left the cut tool open")
    settled(session, "the box cut").takeIf { it.isNotEmpty() }?.let { fail("$name: the cut: ${it.joinToString("; ")}") }
    if (step("the features") { session.part.features.size } != count) fail("$name: cutting with a plane added an element")
    val pieces = step("the pieces") {
        session.evaluation.solids.filterKeys { it != box }.values.map { MassProperties.of(it).volume }
    }
    if (box in session.evaluation.bodies || pieces.size != 2 || pieces.any { abs(it - PIECE_VOLUME) > CLOSE }) {
        fail("$name: the box cut at half its height left pieces of $pieces mm³, not two of $PIECE_VOLUME")
    }
    step("one undo") { session.undo() }
    if (!settles("the box whole again") { session.evaluation.bodies.keys == setOf(box) }) {
        fail("$name: one undo left ${session.evaluation.bodies.keys.map { it.value }}, not the box whole")
    }
    return "a box's row and a plane's picked with Ctrl, Cut and Enter: two pieces of $PIECE_VOLUME mm³, no element " +
        "added; one undo made it whole"
}

/** The elements panel's row of the feature named [text]. */
internal fun UiRun.featureRow(text: String): Rect = step("finding $text's row") {
    nodesTagged(VOLUME_ROW, prefix = true).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.TestTag) == VOLUME_ROW && within(node).any { textIn(it) == text }
    }?.boundsInRoot
} ?: fail("$name: no row $text in the elements panel")

/** [node] and every node under it. */
internal fun within(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::within)

/** The text [node] shows, if any: its words, or for an icon alone the name it is read by, as its tooltip gives it. */
internal fun textIn(node: SemanticsNode): String? = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

private const val PLANE = "middle"
private const val HALF_HEIGHT = 10
private const val PIECE_VOLUME = 60.0 * 40.0 * 10.0
private const val CLOSE = 1e-6
