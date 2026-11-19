package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.ROW_HELD
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.VOLUME_ROW
import dittocad.ui.change
import dittocad.ui.listed
import dittocad.viewport.EdgeKey
import java.awt.event.KeyEvent

internal const val ROW_PRIORITY_CHECK = "row-priority"

/**
 * `row-priority` (the brief's feature list, owner priority 2: priority set by dragging a row, refused with a reason where
 * a row it builds on would come after it): a block, a post and a fillet on the block, listed block, post, Fillet. The
 * Fillet's row carried above the block's says, while carried, that it comes after the block it builds on, and let go
 * there changes nothing; carried above the post's, it goes there, one step to undo, and the model has no problem.
 */
internal fun UiRun.rowPriority(): String {
    val session = blockPostAndFillet()
    if (names(session) != listOf(BLOCK, POST, FILLET)) fail("$name: the rows are listed ${names(session)}")
    val steps = step("the steps to undo") { session.undoSteps.size }
    var said: List<String> = emptyList()
    carry(FILLET, BLOCK) { said = step("what the held place says") { nodesTagged(ROW_HELD).mapNotNull(::textOf).distinct() } }
    if (said != listOf(HELD)) fail("$name: carried above the block, the Fillet's row said $said, not \"$HELD\"")
    if (step("after") { names(session) to session.undoSteps.size } != (listOf(BLOCK, POST, FILLET) to steps)) {
        fail("$name: let go above the block, the rows are ${names(session)} with ${session.undoSteps.size - steps} steps more")
    }
    carry(FILLET, POST) {}
    if (!settles("the Fillet above the post") { names(session) == listOf(BLOCK, FILLET, POST) }) {
        fail("$name: let go above the post, the rows are ${names(session)}")
    }
    if (step("the steps to undo") { session.undoSteps.size } !=
        steps + 1
    ) {
        fail("$name: the reorder made ${session.undoSteps.size - steps} steps")
    }
    if (step("the problems") { session.evaluation.problems }.isNotEmpty()) fail("$name: reordered, ${session.evaluation.problems}")
    return "the Fillet's row carried above the block it builds on said why and changed nothing; above the post it went there, one step"
}

/** A new document of a block, a post apart from it and a fillet on one of the block's upright edges, made by Fillet. */
private fun UiRun.blockPostAndFillet(): Session {
    val session = step("a new document with a block and a post") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(
            session.part.adding(BLOCK, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
                .adding(POST, ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm"))).first,
        )
        session
    }
    settled(session, "the block and post made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("an edge of the block picked") {
        val block = session.part.features.first { it.name == BLOCK }.id.value
        val faces = setOf(FaceName("$block.side0"), FaceName("$block.side1"))
        val body = session.evaluation.bodies.getValue(BodyId(block))
        val edge = Blends.edgesBetween(body, FaceName("$block.side0"), FaceName("$block.side1")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey(block, edge, faces))))
    }
    if (!step("Fillet") { workspace.runCommand(Commands.FILLET) }) fail("$name: Fillet is not offered for an edge picked")
    if (step("a tool open") { session.view.tool } != null) key(KeyEvent.VK_ENTER, '\n', "Enter, the fillet made")
    if (!settles("the fillet made") { session.part.features.any { it.name == FILLET } && session.view.tool == null }) {
        fail("$name: Fillet made no fillet: ${session.part.features.map { it.name }}")
    }
    settled(session, "the fillet made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    return session
}

/** [from]'s row pressed and carried to near the top of [onto]'s, [held] done there, and let go. */
private fun UiRun.carry(from: String, onto: String, held: () -> Unit) {
    val start = row(from)
    val target = row(onto)
    clickAt(
        start.center,
        "$from's row, carried to $onto's",
        dragTo = Offset(target.center.x, target.top + target.height * NEAR_TOP),
        held = held,
    )
}

private fun UiRun.row(text: String): Rect = step("finding $text's row") {
    nodesTagged(VOLUME_ROW, prefix = true).firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.TestTag) == VOLUME_ROW && nodesUnderNode(node).any { textOf(it)?.contains(text) == true }
    }?.boundsInRoot
} ?: fail("$name: no row $text in the elements panel")

private fun names(session: Session) =
    session.listed(null).mapNotNull { item -> (item as? Selection.Feature)?.let { session.part.feature(it.id).name } }

private fun nodesUnderNode(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
    listOf(node) + node.children.flatMap(::nodesUnderNode)

private fun textOf(node: androidx.compose.ui.semantics.SemanticsNode): String? =
    node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

private const val BLOCK = "block"
private const val POST = "post"
private const val FILLET = "Fillet"
private const val HELD = "\"Fillet\" comes after \"block\", which it builds on"
private const val NEAR_TOP = 0.15f
