// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Plane
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.LOCK_MARK
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.holdsPick
import dittocad.ui.newDocument
import dittocad.ui.runKeys
import dittocad.ui.setContentsLocked
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent

internal const val COMPOSITE_ONE_VOLUME_CHECK = "composite-one-volume"
internal const val LOCK_ROWS_CHECK = "lock-rows"
internal const val PASTE_INSTANCE_COPY_CHECK = "paste-instance-copy"

/**
 * `composite-one-volume`: two overlapping blocks in a composite "pair", the side of the first
 * picked. The composite's row holds the pick, neither block's does; the inspector says the face is of "pair"; dragging
 * the face's arrow changes the block that made it, not the other, and adds nothing. Its contents locked, the same drag
 * adds a face move after the composite and changes neither block.
 */
internal fun UiRun.compositeOneVolume(): String {
    val session = pairDocument()
    val side = step("picking the first block's side") {
        val face = sideOf(session)
        session.view.select(face)
        face
    }
    val lit = step("the rows holding the pick") {
        listOf(Selection.Element(session.part.elements.single().id)) + session.part.features.map { Selection.Feature(it.id) }
    }.filter { step("asking $it") { session.holdsPick(it) } }
    if (lit != listOf(Selection.Element(session.part.elements.single().id))) fail("$name: the rows holding the face are $lit")
    if (!settles("the inspector says the face is of $PAIR") { PAIR in inspectorTexts() }) {
        fail("$name: the inspector does not say the face is of $PAIR: ${inspectorTexts()}")
    }
    val made = step("the blocks") { session.part.features.map { it.definition } }
    dragSide(session, "the side")
    val sized = step("the blocks dragged") { session.part.features.map { it.definition } }
    val wrong = listOfNotNull(
        "${sized.size - made.size} elements added".takeIf { sized.size != made.size },
        "the block that made it stayed as it was".takeIf { sized.first() == made.first() },
        "the other block changed".takeIf { sized[1] != made[1] },
    )
    if (wrong.isNotEmpty()) fail("$name: dragging the composite's side ($side): ${wrong.joinToString("; ")}")
    step("undoing it, the contents locked") {
        session.undo()
        session.setContentsLocked(session.part.elements.single().id, true)
        session.view.select(sideOf(session))
    }
    settled(session, "the contents locked").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    dragSide(session, "the locked side")
    val moved = step("what the locked drag made") { session.part.features.filter { it.definition is FaceMoveFeature } }
    val broken = listOfNotNull(
        "no face move made".takeIf { moved.size != 1 },
        "the face move stands inside ${moved.firstOrNull()?.element}".takeIf { moved.firstOrNull()?.element != null },
        "a block changed".takeIf { session.part.features.filter { it.definition !is FaceMoveFeature }.map { it.definition } != made },
    )
    if (broken.isNotEmpty()) fail("$name: dragging the side with the contents locked: ${broken.joinToString("; ")}")
    return "a face of a composite lights the composite's row alone, is said to be of $PAIR, and drags what made it; " +
        "with its contents locked, as a face move after it"
}

/** Drags the arrow of the face picked, [what], out from the composite, and waits until it is made. */
private fun UiRun.dragSide(session: Session, what: String) {
    val arrow = step("the arrow of $what") { nodesTagged(DRAG_HANDLE, prefix = true).singleOrNull()?.boundsInRoot?.center }
        ?: fail("$name: $what of the composite shows no single arrow")
    clickAt(arrow, "the arrow of $what", dragTo = arrow + Offset(-DRAG_OUT, DRAG_OUT / 2))
    settled(session, "$what dragged").takeIf { it.isNotEmpty() }?.let { fail("$name: $what dragged: ${it.joinToString("; ")}") }
}

/**
 * `lock-rows`: a block picked keeps its row's size, with no lock button on it; Ctrl+L locks it and
 * its row is marked locked; Ctrl+L again unlocks it. The part picked locks the same way.
 */
internal fun UiRun.lockRows(): String {
    val (session, _) = boxDocument()
    val block = step("the block") { session.part.features.first().id }
    step("picking the block") { session.view.select(Selection.Feature(block)) }
    if (step("a lock on the row") { nodesTagged(LOCK_MARK).isNotEmpty() }) fail("$name: picked, the block's row shows a lock")
    step("Ctrl+L, the block locked") { workspace.runKeys("Ctrl+L") }
    if (!settles("the block locked") { session.part.feature(block).locked && nodesTagged(LOCK_MARK).isNotEmpty() }) {
        fail("$name: Ctrl+L did not lock the block and mark its row")
    }
    step("Ctrl+L, the block unlocked") { workspace.runKeys("Ctrl+L") }
    if (!settles("the block unlocked") { !session.part.feature(block).locked }) fail("$name: Ctrl+L again did not unlock the block")
    step("picking the part") { session.view.select(Selection.Part(session.active)) }
    step("Ctrl+L, the part locked") { workspace.runKeys("Ctrl+L") }
    if (!settles("the part locked") { session.document.partsById.getValue(session.active).locked }) {
        fail("$name: Ctrl+L did not lock the part")
    }
    return "Ctrl+L locks and unlocks a block and a part; a picked row shows no lock button"
}

/**
 * `paste-instance-copy`: the composite "pair" picked, Ctrl+C then Ctrl+V pastes a linked instance
 * of it, its name open to type; Enter takes the name, and Ctrl+Shift+V pastes a copy of its own, linked to nothing.
 */
internal fun UiRun.pasteInstanceCopy(): String {
    val session = pairDocument()
    val pair = step("the composite") { session.part.elements.single().id }
    step("picking the composite") { session.view.select(Selection.Element(pair)) }
    ctrlHeld = true
    try {
        key(KeyEvent.VK_C, what = "Ctrl+C")
        key(KeyEvent.VK_V, what = "Ctrl+V")
        if (!settles("an instance pasted") { session.part.elements.size == 2 }) fail("$name: Ctrl+V pasted nothing")
        val instance = step("what Ctrl+V pasted") { session.part.elements.last() }
        if (instance.link?.source != pair) fail("$name: Ctrl+V pasted ${instance.name}, not an instance of $PAIR")
        // A new instance opens with its name open to type, as anything new does; Enter takes the name as it is.
        if (!settles("the instance's name open") { workspace.typing }) fail("$name: the instance's name is not open to type")
        ctrlHeld = false
        key(KeyEvent.VK_ENTER, '\n', "Enter, the name taken")
        if (!settles("the name closed") { !workspace.typing }) fail("$name: Enter left the instance's name open")
        ctrlHeld = true
        shiftHeld = true
        key(KeyEvent.VK_V, what = "Ctrl+Shift+V")
    } finally {
        ctrlHeld = false
        shiftHeld = false
    }
    val pasted = settles("a copy pasted") { session.part.elements.count { it.parent == null } == PASTED }
    if (!pasted) fail("$name: Ctrl+Shift+V pasted nothing")
    val copy = step("what Ctrl+Shift+V pasted") { session.part.elements.filter { it.parent == null }.last() }
    if (copy.link != null) fail("$name: Ctrl+Shift+V pasted an instance, ${copy.name}, not a copy")
    settled(session, "the pastes made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    return "Ctrl+V pasted an instance of $PAIR, Ctrl+Shift+V a copy of its own"
}

/** A new document of two overlapping blocks in a composite [PAIR], seen from the iso view, framed. */
private fun UiRun.pairDocument(): Session {
    val session = step("a new document of two blocks in $PAIR") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (start, holder) = session.part.addingElement(PAIR)
        val (first, _) = start.adding(FIRST, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm"), element = holder)
        val narrow = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "30 mm"), "10 mm", origin = listOf("30 mm", "20 mm", "0 mm"))
        session.change(first.adding(SECOND, narrow, element = holder).first)
        session
    }
    settled(session, "the blocks made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("looking from the iso view, framed") {
        session.view.select(Selection.Empty)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    return session
}

/** The first block's side at its least X, square to X, which only it makes. */
private fun UiRun.sideOf(session: Session): FaceKey = session.scene.faces.firstOrNull { face ->
    makerOf(face.face.name) == session.part.features.first().id && face.face.surface is Plane &&
        face.face.normalAt(face.face.edges.first().startVertex.position).x < -SQUARE_TO
} ?: fail("$name: the first block has no side square to X")

private const val PAIR = "pair"
private const val FIRST = "blockz"
private const val SECOND = "block 2"
private const val SQUARE_TO = 0.99
private const val DRAG_OUT = 40f
private const val PASTED = 3
