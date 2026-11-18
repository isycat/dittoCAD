package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.ToolHandle
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.turnPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import java.awt.event.KeyEvent
import kotlin.math.abs

/** The test volume both checks build: a box this long, wide and high, in millimetres, its three sizes apart. */
private const val BOX_X = 60.0
private const val BOX_Y = 40.0
private const val BOX_Z = 20.0
internal const val BOX = "Box"

/** The angle typed for the rotation, in degrees, as the user types it. */
private const val ROTATE_BY = "90"

/** How near, in millimetres, a size of the box turned must be to the one it should be. */
internal const val NEAR = 1e-6

/** How near to one a direction's share along an axis must be for it to lie along it. */
internal const val ALONG = 1e-9

/** The face turns, in degrees, by the first ring and then the second. */
private const val FIRST_TURN = 8.0
private const val SECOND_TURN = 6.0

/** What the tree's rows are named after a face turned by its own Turn, as RelationEdits names it. */
private const val TURN_ROW = "Turn"

/** How long a rotation or a face turn may take to show what it made. */
internal const val TURN_SECONDS = 30L

/** A frame's time, waited between frames while the GPU draws. */
private const val FRAME_MILLIS = 16L

/** Places along an edge, as shares of it, a click to pick it is tried at: clear of its corners and the rings between. */
internal val ALONG_EDGE = listOf(0.5, 0.3, 0.7, 0.2, 0.8)

/**
 * `rotate-volume`: a new document, a box made in it and looked at from the side as the view's iso button shows it; the
 * box's row clicked in the tree, R pressed, an edge of the box clicked, 90 typed and Enter pressed, all as the window's
 * pointer and keyboard give them. The box must turn a quarter about the edge: its size along the edge as it was, the two
 * others swapped, its volume as it was.
 */
internal fun UiRun.rotateVolume(): String {
    val (session, box) = boxDocument()
    val made = step("the box as made") { boundsOf(session, box) }
    rotateFromRow(session)
    val (edge, axis) = clickAnEdge(session, box)
    if (!settles("the size editor open on the angle", TURN_SECONDS) { session.view.editingSize != null }) {
        fail("$name: an edge clicked with Rotate open showed no angle to type")
    }
    type(ROTATE_BY)
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    val turned = settled(session, "the box turned").let { problems ->
        if (problems.isNotEmpty()) fail("$name: rotating the box about an edge: ${problems.joinToString("; ")}")
        step("the box turned") { boundsOf(session, box) }
    }
    val (was, now) = sizes(made) to sizes(turned)
    val others = (0..2).filter { it != axis }
    val swapped = abs(now[axis] - was[axis]) <= NEAR && abs(now[others[0]] - was[others[1]]) <= NEAR &&
        abs(now[others[1]] - was[others[0]]) <= NEAR
    if (!swapped) {
        fail("$name: $ROTATE_BY typed for a turn about the edge at $edge did not turn the box a quarter: ${was.sizes()} to ${now.sizes()}")
    }
    val volume = step("measuring the box") { MassProperties.of(bodyOf(session, box)).volume }
    if (abs(volume - BOX_X * BOX_Y * BOX_Z) > NEAR * volume) fail("$name: the box turned has a volume of $volume mm³")
    return "rotated a box ${was.sizes()} by $ROTATE_BY typed about an edge clicked along ${"XYZ"[axis]}: ${now.sizes()}"
}

/**
 * `turn-face-twice`: a new document, a box made in it; its top face clicked and R pressed, a ring of it turned, then the
 * face clicked again, R again, and the other ring turned. However often a face is turned it holds one turn, folded into
 * the box that made it (owner report 616): the tree shows no Turn row, the part holds no Turn, the box holds one, and the
 * face is tilted.
 */
internal fun UiRun.turnFaceTwice(): String {
    val (session, box) = boxDocument()
    val before = step("measuring the box") { MassProperties.of(bodyOf(session, box)).volume }
    listOf(FIRST_TURN, SECOND_TURN).forEachIndexed { ring, degrees ->
        val top = step("finding the box's top") { topOf(session, box, upright = ring == 0) }
            ?: fail("$name: the box has no flat face on top before turn ${ring + 1}")
        val at = faceMiddle(session, top) ?: fail("$name: the box's top is not in view before turn ${ring + 1}")
        clickAt(at, "the box's top")
        val picked = step("what the click picked") { session.view.selection }
        if ((picked as? Selection.Faces)?.faces?.singleOrNull()?.face?.name != top.face.name) {
            fail("$name: a click on the box's top picked $picked before turn ${ring + 1}")
        }
        key(KeyEvent.VK_R, 'r', "R, Rotate on the face")
        if (!step("turning the face by ring ${ring + 1}") { session.turnPickedFace(ring, degrees) }) {
            fail("$name: R on the box's top showed no ring ${ring + 1} to turn it by")
        }
        settled(session, "the face turned ${ring + 1} times").takeIf { it.isNotEmpty() }
            ?.let { fail("$name: turning the box's top ${ring + 1} times: ${it.joinToString("; ")}") }
        frame("the frame after turn ${ring + 1}")
        step("letting go of the face") { session.view.select(Selection.Empty) }
        frame("the frame with nothing picked")
    }
    val rows = step("reading the tree") { textsUnder(ELEMENTS_LIST) }
    if (BOX !in rows) fail("$name: the tree shows no row $BOX: $rows")
    rows.filter {
        it.startsWith(TURN_ROW)
    }.takeIf { it.isNotEmpty() }?.let { fail("$name: a face turned twice shows rows $it in the tree") }
    val turns = step("the part's features") {
        session.part.features.map { it.name }.filter { it != BOX } to session.part.feature(box.creator).faceRotations.size
    }
    if (turns.first.isNotEmpty()) fail("$name: a face rotated twice made elements ${turns.first}")
    if (turns.second == 0) fail("$name: a face rotated twice holds no rotations in the box")
    val tilted = step("the box's top") { topOf(session, box, upright = false) }
    val normal = (tilted?.face?.surface as? Plane)?.frame?.z?.normalized()
    if (normal == null || abs(normal.z) >= 1 - ALONG) fail("$name: the box's top is not tilted after two turns: $normal")
    val after = step("measuring the box") { MassProperties.of(bodyOf(session, box)).volume }
    return "turned a box's top twice by its rings ($FIRST_TURN° and $SECOND_TURN°): one turn folded into the box, no Turn row " +
        "in the tree ($rows), volume ${"%.1f".format(before)} to ${"%.1f".format(after)} mm³"
}

/** The box's row clicked in the tree and R pressed: Rotate open on the box, as the window's pointer and keyboard give them. */
internal fun UiRun.rotateFromRow(session: Session) {
    val row = step("finding the box's row in the tree") { boundsOfText(ELEMENTS_LIST, BOX) }
        ?: fail("$name: the tree shows no row $BOX: ${step("reading the tree") { textsUnder(ELEMENTS_LIST) }}")
    clickAt(row.center, "the box's row in the tree")
    if (!step("the box picked") { session.view.selection.let { it is Selection.Feature || it is Selection.Body } }) {
        fail("$name: a click on the box's row picked ${session.view.selection}")
    }
    key(KeyEvent.VK_R, 'r', "R, Rotate")
    if (step("Rotate open") { session.view.tool?.handle } != ToolHandle.ROTATE) {
        fail("$name: R on the box picked opened ${session.view.tool?.handle ?: "no tool"}")
    }
}

/**
 * A new document, as File > New makes one, with a box made in it, looked at from the iso view and framed, nothing
 * picked: the test model both checks work on (no file of one is needed).
 */
internal fun UiRun.boxDocument(): Pair<Session, BodyId> {
    val session = step("a new document with a box") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        val (part, _) = session.part.adding(
            BOX,
            ExtrudeFeature(ProfileDefinition.Rectangle("${BOX_X.toInt()} mm", "${BOX_Y.toInt()} mm"), "${BOX_Z.toInt()} mm"),
        )
        session.change(part)
        session
    }
    settled(session, "the box made").takeIf { it.isNotEmpty() }?.let { fail("$name: the box made: ${it.joinToString("; ")}") }
    val box = step("finding the box's volume") {
        val made = session.part.features.firstOrNull { it.name == BOX }?.id
        session.evaluation.bodies.keys.firstOrNull { it.creator == made }
    } ?: fail("$name: the box made no volume")
    step("looking at the box from the iso view, framed") {
        session.view.select(Selection.Empty)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    val until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(TURN_SECONDS)
    while (!drawn(frame("the frame of the box"))) {
        if (System.nanoTime() > until) fail("$name: the box is not drawn within ${TURN_SECONDS}s")
        Thread.sleep(FRAME_MILLIS)
    }
    return session to box
}

/**
 * A click on an edge of [box] the view shows, with Rotate open waiting for one, tried along the edges longest on the
 * screen until one is what the volume turns about; where it was clicked and the axis the edge runs along.
 */
private fun UiRun.clickAnEdge(session: Session, box: BodyId): Pair<Vec3, Int> {
    val bounds = modelViewBounds()
    val places = step("finding the box's edges in view") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        val (width, height) = bounds.width.toInt() to bounds.height.toInt()
        bodyOf(session, box).edges.filter { it.curve is Line }.mapNotNull { edge ->
            val (start, end) = edge.startVertex.position to edge.endVertex.position
            val ends = listOf(start, end).map { camera.project(it, width, height)?.pixel ?: return@mapNotNull null }
            Triple(edge, start to end, ends[0].distanceTo(ends[1]))
        }.sortedByDescending { it.third }.flatMap { (_, line, _) ->
            ALONG_EDGE.map { share -> line.first + (line.second - line.first) * share to (line.second - line.first) }
        }.filter { (point, _) -> seen(picking, camera, point) }.mapNotNull { (point, along) ->
            camera.project(point, width, height)?.pixel?.let {
                Triple(point, along, bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()))
            }
        }
    }
    places.forEach { (point, along, at) ->
        clickAt(at, "an edge of the box at $point")
        if (step("the line Rotate turns about") { session.view.tool?.about } != null) {
            val axis = (0..2).firstOrNull { abs(abs(along.normalized()[it]) - 1) <= ALONG } ?: fail("$name: the box's edge runs $along")
            return point to axis
        }
    }
    fail("$name: with Rotate open, a click on none of ${places.size} places along the box's edges set what it turns about")
}

/** The middle of [face] on the window, where the view shows it, nothing in front; null where it does not. */
internal fun UiRun.faceMiddle(session: Session, face: FaceKey): Offset? {
    val bounds = modelViewBounds()
    return step("finding the face's middle on the window") {
        val corners = face.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
        val middle = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size)
        val camera = session.view.camera
        middle.takeIf { seen(Picking(session.view.drawing.scene), camera, it) }
            ?.let { camera.project(it, bounds.width.toInt(), bounds.height.toInt())?.pixel }
            ?.let { bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()) }
    }
}

/** The box's top as the view draws it: its flat face highest up, facing up where [upright], however tilted otherwise. */
internal fun topOf(session: Session, box: BodyId, upright: Boolean = true): FaceKey? = session.view.drawing.scene.faces
    .filter { it.body == box.value && it.face.surface is Plane }
    .filter { !upright || ((it.face.surface as Plane).frame.z.normalized().z) > 1 - ALONG }
    .maxByOrNull { face -> face.face.edges.sumOf { it.startVertex.position.z + it.endVertex.position.z } }

/** The texts shown under the node tagged [tag], to be read within a [UiRun.step]: on the tree's list, its rows' names. */
private fun UiRun.textsUnder(tag: String): List<String> =
    nodesTagged(tag).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }

/** Where the first node under the node tagged [tag] that shows [text] is, to be read within a [UiRun.step]; null where none does. */
private fun UiRun.boundsOfText(tag: String, text: String) = nodesTagged(tag)
    .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { shown -> shown.text == text } }
    ?.boundsInRoot

/** [text] typed on the window's keyboard, each character pressed, typed and let go, with frames between. */
private fun UiRun.type(text: String) = text.forEach { char -> key(KeyEvent.getExtendedKeyCodeForChar(char.code), char, "typing $char") }

private fun UiRun.boundsOf(session: Session, box: BodyId): Aabb = bodyOf(session, box).bounds

internal fun sizes(box: Aabb) = listOf(box.max.x - box.min.x, box.max.y - box.min.y, box.max.z - box.min.z)

internal fun List<Double>.sizes() = joinToString(" x ") { "%.1f".format(it) }

internal operator fun Vec3.get(axis: Int) = when (axis) {
    0 -> x
    1 -> y
    else -> z
}
