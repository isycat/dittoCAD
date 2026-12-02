// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.RotationAxis
import dittocad.ui.PICK_PIVOT
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Waiting
import dittocad.ui.turnMoveRing
import dittocad.ui.turnPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Picking
import java.awt.event.KeyEvent
import kotlin.math.abs

/** The face's rotation about the edge clicked, in degrees. */
private const val FACE_TURN = 10.0

/** The rotation about the pivot, in degrees: a quarter, so the box lies across the other way. */
private const val QUARTER_TURN = 90.0

/**
 * `rotate-face-about-edge`: a new document, a box made in it; its top clicked, R pressed, then an edge of the top
 * clicked, and the one ring that shows turned. The face's rotation is about the edge clicked, kept as that edge, an
 * attribute of the box: no element is added, and the top tilts about the edge.
 */
internal fun UiRun.rotateFaceAboutEdge(): String {
    val (session, box) = boxDocument()
    val top = step("finding the box's top") { topOf(session, box) } ?: fail("$name: the box has no flat face on top")
    val at = faceMiddle(session, top) ?: fail("$name: the box's top is not in view")
    clickAt(at, "the box's top")
    if ((step("what the click picked") { session.view.selection } as? Selection.Faces)?.faces?.size != 1) {
        fail("$name: a click on the box's top picked ${session.view.selection}")
    }
    key(KeyEvent.VK_R, 'r', "R, Rotate on the face")
    if (!step("the face's rings shown") { session.view.faceRings }) fail("$name: R on the box's top showed no rings")
    val along = clickAnEdgeOf(session, top)
    if (!step("turning the face about the edge") { session.turnPickedFace(0, FACE_TURN) }) {
        fail("$name: an edge clicked with the face's rings shown left no ring to turn it by")
    }
    settled(session, "the face rotated").takeIf { it.isNotEmpty() }
        ?.let { fail("$name: rotating the box's top about an edge: ${it.joinToString("; ")}") }
    val held = step("the box's features") {
        session.part.features.map { it.name }.filter { it != BOX } to session.part.feature(box.creator).faceRotations
    }
    if (held.first.isNotEmpty()) fail("$name: a face rotated about an edge made elements ${held.first}")
    val about = held.second.singleOrNull()?.about
    if (about !is RotationAxis.Edge) fail("$name: the box holds rotations ${held.second}, not one about the edge clicked")
    val normal = step("the box's top") { (topOf(session, box, upright = false)?.face?.surface as? Plane)?.frame?.z?.normalized() }
    if (normal == null || abs(normal.z) >= 1 - ALONG || abs(normal dot along) > NEAR) {
        fail("$name: the box's top does not tilt about the edge along $along: its normal is $normal")
    }
    return "rotated a box's top $FACE_TURN° about an edge clicked along $along: one rotation about the edge in the box, " +
        "no element added"
}

/**
 * `rotate-about-pivot`: a new document, a box made in it; its row clicked, R pressed, Pick pivot clicked in the
 * inspector and a top corner of the box clicked, its ring about Z turned a quarter, and Enter. The corner picked stays
 * where it is, the box lies across the other way, its rotation says so, and nothing is added: the pivot is the tool's.
 */
internal fun UiRun.rotateAboutPivot(): String {
    val (session, box) = boxDocument()
    val count = step("the part's features") { session.part.features.size }
    val before = step("the box as made") { bodyOf(session, box).bounds }
    rotateFromRow(session)
    val button =
        step("finding $PICK_PIVOT") { nodesTagged(PICK_PIVOT).firstOrNull()?.boundsInRoot } ?: fail("$name: Rotate shows no $PICK_PIVOT")
    clickAt(button.center, PICK_PIVOT)
    if (step("the pivot waited for") { session.view.tool?.waitingFor } != Waiting.PIVOT) {
        fail("$name: $PICK_PIVOT clicked waits for ${session.view.tool?.waitingFor}")
    }
    val (corner, place) = cornerInView(session, box) ?: fail("$name: no top corner of the box is in view")
    clickAt(place, "the box's corner at $corner")
    val pivot = step("the pivot") { session.view.tool?.pivot }
    if (pivot == null || (pivot - corner).length > NEAR) fail("$name: a click on the corner at $corner set the pivot at $pivot")
    if (!step("turning a quarter about the pivot") { session.turnMoveRing(Vec3.Z, QUARTER_TURN) }) {
        fail("$name: Rotate shows no ring about Z at the pivot")
    }
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    settled(session, "the box rotated").takeIf { it.isNotEmpty() }
        ?.let { fail("$name: rotating the box about a pivot: ${it.joinToString("; ")}") }
    val after = step("the box rotated") { bodyOf(session, box).bounds }
    val (was, now) = sizes(before) to sizes(after)
    if (abs(now[0] - was[1]) > NEAR || abs(now[1] - was[0]) > NEAR) {
        fail("$name: a quarter about Z did not lay the box across: ${was.sizes()} to ${now.sizes()}")
    }
    val corners = listOf(after.min.x, after.max.x).flatMap { x -> listOf(after.min.y, after.max.y).map { y -> Vec3(x, y, corner.z) } }
    if (corners.none { (it - corner).length <= NEAR }) fail("$name: the corner picked at $corner moved: the box is now $after")
    if (step("the part's features") { session.part.features.size } != count) fail("$name: rotating about a pivot added an element")
    if (step("the box's tool") { session.view.tool } != null) fail("$name: Enter left Rotate open")
    return "rotated a box a quarter about a pivot picked at its corner $corner: ${was.sizes()} to ${now.sizes()}, " +
        "the corner kept, nothing added"
}

/**
 * A click on a straight edge of [face] the view shows, tried along each until one is what the face's rings rotate
 * about; the direction of the edge picked.
 */
internal fun UiRun.clickAnEdgeOf(session: Session, face: FaceKey): Vec3 {
    val bounds = modelViewBounds()
    val places = step("finding the face's edges in view") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        face.face.edges.filter { it.curve is Line }.flatMap { edge ->
            val (start, end) = edge.startVertex.position to edge.endVertex.position
            ALONG_EDGE.map { share -> start + (end - start) * share to (end - start).normalized() }
        }.filter { (point, _) -> seen(picking, camera, point) }.mapNotNull { (point, along) ->
            camera.project(point, bounds.width.toInt(), bounds.height.toInt())?.pixel
                ?.let { along to bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()) }
        }
    }
    places.forEach { (along, at) ->
        clickAt(at, "an edge of the face along $along")
        if (step("the axis the rings rotate about") { session.view.faceAxis } != null) return along
    }
    fail("$name: with the face's rings shown, a click on none of ${places.size} places along its edges set their axis")
}

/** A top corner of [box] the view shows, and where it is on the window; null where none is seen. */
private fun UiRun.cornerInView(session: Session, box: BodyId): Pair<Vec3, Offset>? {
    val bounds = modelViewBounds()
    return step("finding a corner of the box in view") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        val made = bodyOf(session, box).bounds
        listOf(made.min.x, made.max.x).flatMap { x -> listOf(made.min.y, made.max.y).map { y -> Vec3(x, y, made.max.z) } }
            .filter { seen(picking, camera, it) }
            .firstNotNullOfOrNull { corner ->
                camera.project(corner, bounds.width.toInt(), bounds.height.toInt())?.pixel
                    ?.let { corner to bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()) }
            }
    }
}
