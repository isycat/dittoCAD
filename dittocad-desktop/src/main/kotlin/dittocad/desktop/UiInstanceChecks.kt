// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ADD_ASSEMBLY_TITLE
import dittocad.ui.ADD_BUTTON
import dittocad.ui.ADD_MENU
import dittocad.ui.Commands
import dittocad.ui.INSTANCE
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.frame
import dittocad.ui.newDocument
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import java.awt.event.KeyEvent
import kotlin.math.abs

internal const val PART_INSTANCE_CHECK = "part-instance"

/**
 * `part-instance` (milestone M6, instances): a new document's box picked whole, Copy as instance and Enter: a second
 * part linked to the first. Grabbed on the window and dragged, the instance moves alone. The source's box made taller,
 * the instance is as tall; unlinked by Make independent, it keeps that height when the source grows again.
 */
internal fun UiRun.partInstance(): String {
    val (session, _) = boxDocument()
    val source = step("picking the box's part whole") {
        session.view.enterPart(null)
        session.part.id.also { session.view.select(Selection.Part(it)) }
    }
    if (!step("Copy as instance") { workspace.runCommand(INSTANCE) }) fail("$name: Copy as instance is not offered for a part picked")
    settled(session, "the instance made")
    val copy = step("the instance") { session.document.parts.firstOrNull { it.link == PartLink(source) }?.id }
        ?: fail("$name: Copy as instance made no part linked to ${source.value}")
    if (!settles("the instance's name open to type") { session.view.renaming == Selection.Part(copy) }) {
        fail("$name: the new instance's name is not open to type (${session.view.renaming})")
    }
    key(KeyEvent.VK_ENTER, '\n', "Enter, the instance's name kept")
    val after = step("after Enter") { Triple(session.view.renaming, session.view.inPart, session.view.selection) }
    if (after != Triple(null, false, Selection.Part(copy))) {
        fail("$name: Enter on the new instance's name left renaming ${after.first}, in a part ${after.second}, picked ${after.third}")
    }
    moveAlone(session, copy, source)
    heightOf(session, source, "40 mm")
    val linked = step("the instance's height") { height(session, copy) }
    if (abs(linked - TALLER) > CLOSE) fail("$name: the source made $TALLER mm tall, its instance is $linked mm")
    step("picking the instance") { session.view.select(Selection.Part(copy)) }
    if (!step("Make independent") {
            workspace.runCommand(Commands.MAKE_INDEPENDENT)
        }
    ) {
        fail("$name: Make independent is not offered for the instance")
    }
    settled(session, "the instance made independent")
    if (step("its link") { session.document.part(copy).link } != null) fail("$name: Make independent left the instance linked")
    heightOf(session, source, "60 mm")
    val own = step("the copy's height") { height(session, copy) }
    if (abs(own - TALLER) > CLOSE) fail("$name: made independent, the copy followed its source to $own mm")
    return "a box's part copied as an instance: dragged alone; taller with its source; made independent, it kept $TALLER mm"
}

/** [copy] grabbed on the window and dragged: it moves, [source] stays. */
private fun UiRun.moveAlone(session: Session, copy: PartId, source: PartId) {
    step("picking the instance") { session.view.select(Selection.Part(copy)) }
    step("framing both") { session.view.frame() }
    settles("the view framed on both") { session.view.turning == null }
    val (_, at) = runCatching { grabPoint(session, copy) }.getOrElse {
        fail(
            "$name: the instance is not under the view's middle: it stands over ${boundsOf(
                session,
                copy,
            )}, its source ${boundsOf(session, source)}",
        )
    }
    val before = step("where both stand") { boundsOf(session, copy) to boundsOf(session, source) }
    clickAt(at, "the instance, dragged", dragTo = at + androidx.compose.ui.geometry.Offset(DRAG_ACROSS, 0f))
    settled(session, "the instance dragged")
    val after = step("where both stand") { boundsOf(session, copy) to boundsOf(session, source) }
    if (after.first == before.first) {
        fail(
            "$name: the instance dragged did not move: picked ${session.view.selection}, in a part ${session.view.inPart}, it says ${session.view.partDragSays}, drawn over ${before.first} then ${after.first}",
        )
    }
    if (after.second != before.second) fail("$name: dragging the instance moved its source from ${before.second} to ${after.second}")
}

/** [part]'s box given the distance [distance]. */
private fun UiRun.heightOf(session: Session, part: PartId, distance: String) {
    step("the source's box made $distance") {
        session.changeDocument(
            session.document.updatingPart(part) { p ->
                p.updating(p.features.first().id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = distance)) }
            },
        )
    }
    settled(session, "the source made $distance").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
}

private fun boundsOf(session: Session, part: PartId) =
    session.view.drawing.scene.bodies.filter { session.view.drawing.partOf(it.id) == part }.map { it.placed(it.body.bounds) }

/** How tall [part]'s volumes are drawn. */
private fun height(session: Session, part: PartId): Double {
    val points = session.view.drawing.scene.bodies.filter { session.view.drawing.partOf(it.id) == part }
        .flatMap { body -> body.body.vertices.map { body.placed(it.position) } }
    return points.maxOf { it.z } - points.minOf { it.z }
}

private const val TALLER = 40.0
private const val CLOSE = 1e-6
private const val DRAG_ACROSS = 120f

internal const val ASSEMBLY_INSTANCE_CHECK = "assembly-instance"

/**
 * `assembly-instance` (milestone M6, nested assemblies): a new document, Add assembly from the hierarchy's plus, and
 * Add part, which it holds; a box made in that part. The assembly picked whole, Copy as instance: a second assembly
 * linked to the first, holding an instance of its part. Made independent, it and its part are linked to nothing.
 */
internal fun UiRun.assemblyInstance(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    plusMenu(ADD_ASSEMBLY_TITLE)
    val assembly = step("the assembly") { session.document.assemblies.singleOrNull()?.id } ?: fail("$name: Add assembly made no assembly")
    if (!step("Add part") { workspace.runCommand(Commands.ADD_PART) }) fail("$name: Add part is not offered with the assembly added")
    settled(session, "the part added")
    val held = step("the part it holds") { session.document.parts.firstOrNull { it.assembly == assembly }?.id }
        ?: fail("$name: Add part made no part in the assembly")
    step("a box in the held part") {
        session.changeDocument(
            session.document.updatingPart(held) {
                it.adding("Box", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "10 mm")).first
            },
        )
        session.view.enterPart(null)
        session.view.select(Selection.Assembly(assembly))
    }
    settled(session, "the box made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    if (!step("Copy as instance") { workspace.runCommand(INSTANCE) }) fail("$name: Copy as instance is not offered for an assembly picked")
    settled(session, "the assembly's instance made")
    val copy = step("the instance") { session.document.assemblies.firstOrNull { it.link?.source == assembly }?.id }
        ?: fail("$name: Copy as instance made no assembly linked to the first")
    val inner = step("what it holds") { session.document.parts.filter { it.assembly == copy } }
    if (inner.map { it.link } !=
        listOf(PartLink(held))
    ) {
        fail("$name: the assembly's instance holds ${inner.map { it.link }}, not an instance of its part")
    }
    step("picking the instance") { session.view.select(Selection.Assembly(copy)) }
    if (!step("Make independent") { workspace.runCommand(Commands.MAKE_INDEPENDENT) }) fail("$name: Make independent is not offered for it")
    settled(session, "the instance made independent")
    val links = step("its links") {
        session.document.assembliesById.getValue(copy).link to
            session.document.parts.filter { it.assembly == copy }.map { it.link }
    }
    if (links != (null to listOf(null))) fail("$name: made independent, it and its part are linked to $links")
    if (!drawn(pictured("the frame of both assemblies"))) fail("$name: the assemblies are not drawn")
    return "an assembly added from the plus, holding a part, copied as an instance holding an instance of its part; " +
        "made independent, both unlinked"
}

/** The hierarchy's plus clicked, and its row [row]. */
internal fun UiRun.plusMenu(row: String) {
    val plus =
        step("finding the plus") { nodesTagged(ADD_BUTTON).firstOrNull()?.boundsInRoot } ?: fail("$name: the hierarchy shows no plus")
    clickAt(plus.center, "the plus")
    val found = { nodesTagged(ADD_MENU).firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == row } == true } }
    if (!settles("the plus's menu") { found() != null }) fail("$name: the plus's menu does not list $row")
    clickAt(step("finding $row") { found()!!.boundsInRoot.center }, row)
}
