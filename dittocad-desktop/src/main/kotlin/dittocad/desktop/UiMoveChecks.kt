package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.ToolHandle
import dittocad.ui.change
import dittocad.ui.dragMoveArrow
import java.awt.event.KeyEvent
import kotlin.math.abs

/** The box's size, as [boxDocument] makes it. */
private const val BLOCK_X = 60.0
private const val BLOCK_Y = 40.0
private const val BLOCK_Z = 20.0

/** The cutter's radius, its axis upright on the box's right side. */
private const val CUTTER = 6.0

/** How far into the model view, from its top left corner, the click on nothing goes. */
private const val INTO_VOID = 12f

/** Volumes alike to this, in mm³. */
private const val VOLUME_NEAR = 1e-3

/**
 * `move-past-cutter`: a new document, a box made in it and an upright cylinder cut down through its right side; the
 * box's row clicked, M pressed, its arrow along X dragged the box's length to the left, then a click on nothing in the
 * view. The click confirms the move: the tool closes and the box stays moved. The cutter stays where it is, so the box,
 * clear of it now, has nothing cut from it (regression case 662).
 */
internal fun UiRun.movePastCutter(): String {
    val (session, box) = boxDocument()
    step("a cylinder cut down through the box's right side") {
        val (part, _) = session.part.adding(
            "cutter",
            ExtrudeFeature(
                ProfileDefinition.Circle("${CUTTER.toInt()} mm"),
                "-${(BLOCK_Z + 2 * CUTTER).toInt()} mm",
                origin = listOf("${BLOCK_X.toInt()} mm", "${(BLOCK_Y / 2).toInt()} mm", "${(BLOCK_Z + CUTTER).toInt()} mm"),
                operation = Operation.Cut(),
            ),
        )
        session.change(part)
    }
    settled(session, "the cut made").takeIf { it.isNotEmpty() }?.let { fail("$name: the cut made: ${it.joinToString("; ")}") }
    val whole = BLOCK_X * BLOCK_Y * BLOCK_Z
    val cut = step("the box as cut") { MassProperties.of(bodyOf(session, box)).volume }
    if (cut > whole - VOLUME_NEAR) fail("$name: the cylinder cut nothing from the box: $cut mm³")
    val row = step("finding the box's row") { boundsOfText(ELEMENTS_LIST, BOX) } ?: fail("$name: the tree shows no row $BOX")
    clickAt(row.center, "the box's row")
    key(KeyEvent.VK_M, 'm', "M, Move")
    if (step("Move open") { session.view.tool?.handle } != ToolHandle.MOVE) fail("$name: M on the box opened ${session.view.tool?.handle}")
    if (!step("dragging the arrow along X") { session.dragMoveArrow(Vec3.X, -BLOCK_X) }) fail("$name: Move shows no arrow along X")
    val view = modelViewBounds()
    clickAt(Offset(view.left + INTO_VOID, view.top + INTO_VOID), "nothing, in the view's corner")
    settled(session, "the box moved").takeIf { it.isNotEmpty() }?.let { fail("$name: moving the box: ${it.joinToString("; ")}") }
    if (step("the move tool") { session.view.tool } != null) fail("$name: a click on nothing left the move tool open")
    val left = step("where the box stands") { bodyOf(session, box).bounds.minX }
    if (abs(left + BLOCK_X) > NEAR) {
        val location = step("the box's location") { session.part.feature(box.creator).location }
        fail("$name: a click on nothing after the move left the box at x = $left, its location $location: the move was taken back")
    }
    val after = step("the box moved") { MassProperties.of(bodyOf(session, box)).volume }
    if (abs(after - whole) > VOLUME_NEAR) fail("$name: moved clear of the cutter, the box is $after mm³, not $whole: the cut went with it")
    return "moved a box clear of a cylinder cut through it, confirmed by a click on nothing: the box stays moved, nothing cut"
}
