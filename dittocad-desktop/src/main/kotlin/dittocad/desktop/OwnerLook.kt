// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.graphics.toAwtImage
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BlendFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.FeatureOutcome
import dittocad.ui.CHECK_OVERLAPS
import dittocad.ui.FileRequest
import dittocad.ui.ModelSurface
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.featureShownFor
import dittocad.ui.holdPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.Window
import java.io.File
import javax.imageio.ImageIO

internal const val OWNER_LOOK = "owner-look"

/** The system property naming the file [ownerLook] opens: the Wabeco, whose Plateau rond holds the file's fillets. */
internal const val OWNER_LOOK_FILE = "dittocad.windowCheck.file"

/**
 * `owner-look` (owner, 2026-12-01): the file [OWNER_LOOK_FILE] names opened in the real window and a picture of the
 * window taken at each step, for a person to look at: the bar while it opens; a part's fillet read from the file
 * selected, then its round picked on the model; a face dragged past where the part builds and back in one drag; a
 * failure's card with its fixes beside the inspector's buttons; the overlap switches of the document, of a part and
 * of the settings. Pictures go where `dittocad.windowCheck.pictures` names, as `owner-look-<step>.png`.
 */
internal fun ownerLook(
    workspace: Workspace,
    window: Window,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    val file = System.getProperty(OWNER_LOOK_FILE)?.let(::File)?.takeIf { it.isFile } ?: stop("-D$OWNER_LOOK_FILE names no file")
    val surface = workspace.modelDrawing as? ModelSurface
    val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
    fun picture(step: String) {
        val taken = pictureOf(window) { surface?.picture() }.getOrElse { stop("$step: the window's picture: ${it.message}") }
        val saved = folder.resolve("$OWNER_LOOK-$step.png")
        check(ImageIO.write(taken.toAwtImage(), "png", saved)) { "No PNG writer" }
        println("Window check: $OWNER_LOOK: $step: ${saved.absolutePath}")
    }
    fun settled(session: Session, what: String) {
        val before = surface?.presented ?: 0
        waitUntil(what) { !session.evaluating }
        surface?.let { drawn -> waitUntil("$what, drawn") { drawn.presented > before } }
    }

    opening(workspace, file, ::picture, onWindow, stop)
    val session = checkNotNull(workspace.front)
    waitUntil("${file.name} made") { !session.evaluating && session.loading == null }
    picture("opened")

    // A part with a fillet read from the file, the Plateau rond where there is one.
    var fillet: Pair<Part, dittocad.model.document.FeatureId>? = null
    onWindow { fillet = heldFillet(session) }
    val (part, blend) = fillet ?: stop("no part of ${file.name} holds a fillet read from the file")
    onWindow { session.view.enterPart(part.id) }
    settled(session, "${part.name} entered")
    onWindow { session.view.select(Selection.Feature(blend)) }
    settled(session, "the fillet selected")
    picture("fillet-selected")
    var round: FaceKey? = null
    onWindow { round = roundOf(session) }
    val rounded = round ?: stop("the fillet of ${part.name} has no round on the model")
    var shown: Any? = null
    onWindow {
        session.view.select(rounded)
        shown = session.featureShownFor(session.view.selection)
    }
    settled(session, "its round picked")
    println("Window check: $OWNER_LOOK: the round picked shows ${if (shown == blend) "its Fillet" else "$shown, not its Fillet $blend"}")
    picture("round-picked")

    dragBack(session, ::picture, onWindow, waitUntil, stop)
    failureCard(session, blend, ::picture, onWindow, waitUntil)

    onWindow { session.view.enterPart(null) }
    onWindow { session.view.select(Selection.Empty) }
    settled(session, "the document with nothing picked")
    picture("overlaps-document")
    onWindow { session.view.select(Selection.Part(part.id)) }
    settled(session, "${part.name} picked whole")
    picture("overlaps-part")
    onWindow { workspace.openSettings(CHECK_OVERLAPS) }
    Thread.sleep(SHOW_MILLIS)
    picture("overlaps-settings")
}

/** Opens [file], taking the window's picture each time the bar has moved on by a [BAR_STEP], and says each share seen. */
private fun opening(
    workspace: Workspace,
    file: File,
    picture: (String) -> Unit,
    onWindow: (() -> Unit) -> Unit,
    stop: (String) -> Nothing,
) {
    workspace.files?.request(FileRequest.OpenAt(file.absolutePath)) ?: stop("the desktop opens no files")
    val seen = mutableListOf<Float>()
    var next = 0f
    val until = System.nanoTime() + OPEN_NANOS
    while (System.nanoTime() < until) {
        var bar: Float? = null
        var done = false
        onWindow {
            val front = workspace.front?.takeIf { it.title == file.nameWithoutExtension }
            done = front != null && front.loading == null
            bar = front?.loading?.share ?: 0f.takeIf { workspace.files?.openingName != null }
        }
        if (done) break
        bar?.let { now ->
            if (seen.lastOrNull() != now) seen += now
            if (now >= next) {
                picture("loading-%03d".format((now * PERCENT).toInt()))
                next = now + BAR_STEP
            }
        }
        Thread.sleep(POLL_MILLIS)
    }
    val back = seen.zipWithNext().firstOrNull { (was, now) -> now < was }
    println(
        "Window check: $OWNER_LOOK: the bar's shares as it opened: ${seen.joinToString { "%.2f".format(it) }}" +
            (back?.let { " - it went back from ${it.first} to ${it.second}" } ?: " - never back"),
    )
}

/** The first part, the Plateau rond first, with a Fillet that holds a round read from the file, and that Fillet. */
private fun heldFillet(session: Session): Pair<Part, dittocad.model.document.FeatureId>? =
    session.document.parts.sortedByDescending { PLATEAU in it.name.lowercase() }.firstNotNullOfOrNull { part ->
        val outcomes = session.resultOf(part.id).evaluation.outcomes
        part.features.firstOrNull { feature ->
            feature.definition is BlendFeature && (outcomes[feature.id] as? FeatureOutcome.Done)?.held?.isNotEmpty() == true
        }?.let { part to it.id }
    }

/** A round of the fillet selected, as the model draws it. */
private fun roundOf(session: Session): FaceKey? {
    val blend = (session.view.selection as? Selection.Feature)?.id ?: return null
    val held = session.evaluation.heldBlends.filterValues { it == blend }.keys
    return session.scene.faces.firstOrNull { it.face.name in held }
}

/** The part's highest upward face pushed down through the part where it no longer builds, then pulled a little above where it was. */
private fun dragBack(
    session: Session,
    picture: (String) -> Unit,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    var top: FaceKey? = null
    var height = 0.0
    onWindow {
        top = session.scene.faces.filter { key ->
            key.face.surface is Plane && key.face.normalAt(key.face.edges.first().startVertex.position).z > UPWARD
        }.maxByOrNull { key -> key.face.edges.first().startVertex.position.z }
        height = session.scene.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } } -
            session.scene.bodies.minOf { shown -> shown.body.vertices.minOf { it.position.z } }
    }
    val face = top ?: stop("no face of the part faces up to drag")
    onWindow { session.view.select(face) }
    waitUntil("its top picked") { !session.evaluating }
    var held: dittocad.ui.HeldFace? = null
    onWindow { held = session.holdPickedFace() }
    val drag = held ?: stop("the top picked shows no handle to drag")
    listOf("drag-past" to -height * 2, "drag-back" to BACK_UP).forEach { (step, by) ->
        onWindow { drag.to(by) }
        waitUntil("$step made") { !session.evaluating }
        Thread.sleep(SHOW_MILLIS)
        picture(step)
        var problems = 0
        onWindow { problems = session.evaluation.problems.size }
        println("Window check: $OWNER_LOOK: $step by $by mm: $problems problems")
    }
    onWindow { drag.end() }
    waitUntil("the drag let go") { !session.evaluating }
    picture("drag-let-go")
    onWindow { session.undo() }
    waitUntil("the drag undone") { !session.evaluating }
}

/** The fillet made far too large, its failure's card shown beside the inspector's buttons, then undone. */
private fun failureCard(
    session: Session,
    blend: dittocad.model.document.FeatureId,
    picture: (String) -> Unit,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
) {
    onWindow {
        session.change(session.part.updating(blend) { it.copy(definition = (it.definition as BlendFeature).copy(size = TOO_LARGE)) })
        session.view.select(Selection.Feature(blend))
    }
    waitUntil("the fillet too large made") { !session.evaluating }
    Thread.sleep(SHOW_MILLIS)
    picture("failure-card")
    onWindow { session.undo() }
    waitUntil("the fillet as it was") { !session.evaluating }
}

private const val PLATEAU = "plateau"
private const val TOO_LARGE = "500 mm"
private const val UPWARD = 0.99
private const val BACK_UP = 5.0
private const val BAR_STEP = 0.2f
private const val POLL_MILLIS = 20L
private const val SHOW_MILLIS = 700L
private const val OPEN_NANOS = 180_000_000_000L
