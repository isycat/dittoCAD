// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.RotationAxis
import dittocad.model.document.rotatingFace
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.change
import dittocad.ui.dragMoveArrow
import dittocad.ui.turnPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent
import kotlin.math.abs

/** The top's tilt before it is made parallel, and the bottom's after, in degrees. */
private const val TOP_TILT = 10.0
private const val BOTTOM_TILT = "6 deg"

/** How far the face is carried up by Move, in millimetres. */
private const val LIFT = 5.0

/** The handle a parallel link drives: the face's rotation. */
private const val FACING = "Facing"

/**
 * `parallel-link`: a new document, a box made in it; its top clicked, R, an edge clicked and the top tilted by the
 * ring; then the bottom and the top picked and Make parallel run. The top is level again, by a parallel link of its
 * rotation to the bottom, and no element is added for it; the bottom then tilted, the top turns with it, parallel still.
 */
internal fun UiRun.parallelLink(): String {
    val (session, box) = boxDocument()
    val top = step("finding the box's top") { topOf(session, box) } ?: fail("$name: the box has no flat face on top")
    clickAt(faceMiddle(session, top) ?: fail("$name: the box's top is not in view"), "the box's top")
    key(KeyEvent.VK_R, 'r', "R, Rotate on the face")
    clickAnEdgeOf(session, top)
    if (!step("tilting the top") { session.turnPickedFace(0, TOP_TILT) }) fail("$name: no ring to tilt the box's top by")
    settled(session, "the top tilted").takeIf { it.isNotEmpty() }?.let { fail("$name: tilting the top: ${it.joinToString("; ")}") }
    key(KeyEvent.VK_ESCAPE, '\u001b', "Escape")
    val (bottom, tilted) = step("the box's bottom and top") { faceFacing(session, -Vec3.Z) to topOf(session, box, upright = false) }
    if (bottom == null || tilted == null) fail("$name: the box has no bottom, or no top")
    step("picking the bottom, then the top") { session.view.select(Selection.Faces(listOf(bottom, tilted))) }
    if (!step("Make parallel") {
            workspace.runCommand(Commands.MAKE_PARALLEL)
        }
    ) {
        fail("$name: Make parallel is not offered for the bottom and the top")
    }
    settled(session, "the top made parallel").takeIf { it.isNotEmpty() }?.let { fail("$name: Make parallel: ${it.joinToString("; ")}") }
    val made = step("what holds it") {
        session.part.features.count { it.definition is FaceConstraintFeature } to
            session.document.snapLinks.count { it.handle.names == listOf(FACING) }
    }
    if (made != 0 to 1) fail("$name: Make parallel left ${made.first} rows of its own and ${made.second} parallel links, not none and one")
    parallelTo(session, bottom, tilted, "made parallel")
    val edge = bottom.face.edges.first { it.curve is Line }
    val (start, end) = edge.startVertex.position to edge.endVertex.position
    val about = RotationAxis.Fixed(listOf(start.x, start.y, start.z), (end - start).normalized().let { listOf(it.x, it.y, it.z) })
    step("tilting the bottom about its edge") {
        session.change(session.part.rotatingFace(FaceRotation(FaceReference(bottom.face.name.value), about, BOTTOM_TILT), null))
    }
    settled(session, "the bottom tilted").takeIf { it.isNotEmpty() }?.let { fail("$name: tilting the bottom: ${it.joinToString("; ")}") }
    val leaning = step("the bottom") { faceNamed(session, bottom) } ?: fail("$name: the bottom is gone")
    if (abs((leaning.face.surface as Plane).frame.z.z) >= 1 - ALONG) fail("$name: the bottom does not lean after its rotation")
    parallelTo(session, leaning, tilted, "the bottom tilted")
    return "tilted a box's top $TOP_TILT° by its ring, made it parallel to the bottom: level again by one parallel link and no row; " +
        "the bottom tilted $BOTTOM_TILT, the top turned with it"
}

/**
 * `move-face`: a new document, a box made in it; its top clicked, M pressed: the move tool opens on the face; its arrow
 * along Z dragged and Enter. The top stands higher by as much, its location an attribute of the box: nothing added.
 */
internal fun UiRun.moveFace(): String {
    val (session, box) = boxDocument()
    val top = step("finding the box's top") { topOf(session, box) } ?: fail("$name: the box has no flat face on top")
    val before = step("the box as made") { bodyOf(session, box).bounds }
    clickAt(faceMiddle(session, top) ?: fail("$name: the box's top is not in view"), "the box's top")
    key(KeyEvent.VK_M, 'm', "M, Move")
    val movers = step("Move open") { session.view.tool?.movers.orEmpty().map { it::class.simpleName } }
    if (movers != listOf("Face")) fail("$name: M on the box's top opened the move tool on $movers, not on the face")
    if (!step("dragging the arrow along Z") { session.dragMoveArrow(Vec3.Z, LIFT) }) fail("$name: Move on the face shows no arrow along Z")
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    settled(session, "the face moved").takeIf { it.isNotEmpty() }?.let { fail("$name: moving the face: ${it.joinToString("; ")}") }
    val after = step("the box after") { bodyOf(session, box).bounds }
    if (abs(after.max.z - before.max.z - LIFT) > NEAR) fail("$name: the top moved ${after.max.z - before.max.z} mm up, not $LIFT")
    val held = step("the box's features") { session.part.features.size to session.part.feature(box.creator).faceLocations.size }
    if (held != 1 to 1) fail("$name: the face moved left ${held.first} features and ${held.second} face locations in the box, not 1 and 1")
    return "moved a box's top $LIFT mm up with the move tool on the face: the box's own face location, nothing added"
}

private fun UiRun.parallelTo(session: Session, bottom: FaceKey, top: FaceKey, what: String) {
    val (under, over) = step("the bottom's and the top's planes") {
        (faceNamed(session, bottom)?.face?.surface as? Plane)?.frame?.z to (faceNamed(session, top)?.face?.surface as? Plane)?.frame?.z
    }
    if (under == null || over == null || abs(abs(under.normalized() dot over.normalized()) - 1.0) > NEAR) {
        fail("$name: $what, the top's normal $over is not parallel to the bottom's $under")
    }
}

private fun faceFacing(session: Session, normal: Vec3): FaceKey? = session.view.drawing.scene.faces.firstOrNull { key ->
    (key.face.surface as? Plane)?.let { key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < NEAR } == true
}

private fun faceNamed(session: Session, face: FaceKey): FaceKey? = session.view.drawing.scene.keyNamed(face.body, face.face.name)
