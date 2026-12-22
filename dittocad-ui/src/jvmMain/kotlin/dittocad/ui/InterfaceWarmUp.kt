package dittocad.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dittocad.model.evaluation.makerOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing

/** The size the warm-up composes the window at, in pixels: the app's first window size. */
private const val WARM_WIDTH = 1440
private const val WARM_HEIGHT = 900

/** Frames composed for each pick: the panels follow a pick a frame later, and the action bar a frame after that. */
private const val FRAMES_EACH = 4
private const val FRAME_NANOS = 16_000_000L

/** How many times the warm-up shows the model's tab again, after the start page each time. */
private const val TAB_TURNS = 12

/** The sizes the warm-up's chamfer is made at, then edited to. */
private val CHAMFER_SIZES = listOf("1 mm", "1.5 mm", "2 mm")

/**
 * Composes the window's content for the sample model, never shown, with a face of each of its features picked in turn,
 * the feature that made the first, nothing, and from the document as a whole the part and nothing: the first face a user clicks then builds no inspector, sizes or action bar cold. The stall watch on the
 * owner's PC found a first click spending 204 ms on the window's thread, a third of it loading the inspector's classes
 * and the rest composing and laying out its text for the first time (2026-11-18). Then it shows the start page and
 * the model's tab in turn, [TAB_TURNS] times, the tab composing the whole part screen as a tab first shown does: a
 * second file's tab first shown held the window's thread 402 to 605 ms on her PC running that code cold (2026-11-26).
 *
 * It runs on the window's thread, a frame of it at a time with [between] waiting between them, so the window's own
 * frames go on: Compose hands a scene's layout callbacks to the window's thread whatever thread draws the scene, and a
 * scene drawn on a thread of its own had its layout changed by both at once and failed ("LayoutNode not found in
 * RectList"). Its model is evaluated by [evaluations], on the engine's thread in the app ([Evaluations.warming]), never
 * on the window's: evaluated there, the sample model held the window's thread for most of a second as the app opened,
 * and the first file opened waited for it to hand its model over. It stops where [stop] says the user has begun, and it
 * never fails what the user does: a failure of its own goes to the error log and ends it.
 */
class InterfaceWarmUp(evaluations: Evaluations = EvaluateNow) {
    /** The sample model, being evaluated by the warm-up's evaluations from the moment the warm-up is made. */
    internal val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = evaluations)

    /** Waits for the model a frame at a time, then composes the warm-up's frames, [between] between each two. */
    suspend fun run(stop: () -> Boolean = { false }, between: suspend () -> Unit) {
        runCatching {
            while (session.evaluating && !stop()) between()
            if (stop()) return@runCatching
            WarmUp(session).use { warm ->
                while (!stop() && warm.next()) between()
            }
        }.onFailure { failed ->
            if (failed is kotlinx.coroutines.CancellationException) throw failed
            System.err.println("The interface warm-up stopped: ${failed.stackTraceToString()}")
        }
    }
}

/** Runs the warm-up as [InterfaceWarmUp.run] does until [workspace] opens a file, and not at all where it has one open. */
suspend fun InterfaceWarmUp.runUntilOpened(workspace: Workspace, between: suspend () -> Unit) =
    run(stop = { workspace.documents.isNotEmpty() || workspace.files?.opening == true }, between)

/** The warm-up ([InterfaceWarmUp]) of the sample model evaluated on the calling thread. */
suspend fun warmInterface(stop: () -> Boolean = { false }, between: suspend () -> Unit) = InterfaceWarmUp().run(stop, between)

/**
 * [warmInterface]'s work, all at once, as the app does it: on the window's thread, the changes made sent between frames
 * (drawn on another thread, a scene's layout races the window's thread, which Compose posts its callbacks to).
 */
internal fun warmInterfaceNow() {
    java.awt.EventQueue.invokeAndWait {
        kotlinx.coroutines.runBlocking { warmInterface { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() } }
    }
}

/** The warm-up's scene and the picks it frames in turn, a frame each [next]. */
private class WarmUp(private val session: Session) : AutoCloseable {
    private val workspace = Workspace(session)

    // Its work posted to the window's thread, where it is drawn: a state another thread reads (the edit warm-up's) sends
    // its notices from that thread, and run where they came, they read the scene's layout off the window's thread.
    private val scene = ImageComposeScene(WARM_WIDTH, WARM_HEIGHT, Density(1f), coroutineContext = Dispatchers.Swing) {
        DittoScreen(workspace)
    }

    // A face of each feature: a face its maker sizes, and one no size of its maker moves, which a pick shows the handle
    // of a face move for (the code block's), so a first pick of either kind composes nothing cold.
    private val faces = session.scene.faces.distinctBy { makerOf(it.name) }
    private val part = session.document.parts.first().id

    // Then, from the document as a whole, the part picked, as a click on it there picks it, and nothing: a first part
    // clicked on an assembly's model held the window's thread 58 ms on her PC after the warm-up, composing the part's
    // inspector and its action bar cold (2026-11-26). Then back into the part, for the tabs shown after.
    private val picks: List<() -> Unit> = faces.map { face -> { session.view.select(Selection.Faces(listOf(face))) } } +
        chamfered(faces.first()) +
        session.scene.faces.filter(::isRound).take(1).flatMap(::chamfered) +
        listOf(Selection.Feature(makerOf(faces.first().name)), Selection.Empty).map { { session.view.select(it) } } +
        listOf(
            { session.view.enterPart(null) },
            { session.view.select(Selection.Part(part)) },
            { session.view.select(Selection.Empty) },
            { session.view.enterPart(part) },
        )
    private var frame = 0
    private var time = 0L

    // A chamfer made on an edge of a flat face and on one of a round face, each size edited as a drag of its handle
    // edits it, then undone: a first chamfer on the RC buggy held the window's thread 78 ms a frame for three frames,
    // composing its inspector and handles cold (2026-12-03).
    private var chamfer: dittocad.model.document.FeatureId? = null

    private fun chamfered(face: dittocad.viewport.FaceKey): List<() -> Unit> = listOf(
        { session.view.select(Selection.Faces(listOf(face))) },
        { chamfer = session.chamferPickedEdge(CHAMFER_SIZES.first()) },
        { session.beginGesture() },
    ) + CHAMFER_SIZES.drop(1).map { size -> { sized(size) } } +
        listOf(
            { session.endGesture() },
            { if (chamfer != null) session.undo() },
        )

    // Only the kind of surface is read, the same wherever the solid stands.
    @OptIn(dittocad.viewport.InPart::class)
    private fun isRound(face: dittocad.viewport.FaceKey) = face.face.surface is dittocad.kernel.geometry.Cylinder

    private fun sized(size: String) {
        val id = chamfer ?: return
        session.update(id) { feature ->
            (feature.definition as? dittocad.model.document.BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) }
                ?: feature
        }
    }

    /** Draws the next frame, picking the next pick at the first of its frames; false once all are drawn. */
    fun next(): Boolean {
        val step = frame / FRAMES_EACH
        if (step >= picks.size + 2 * TAB_TURNS) return false
        // Each pick waits for the model the one before it changed: a pick of a face is of the face as evaluated.
        if (frame % FRAMES_EACH == 0 && session.evaluating) {
            time += FRAME_NANOS
            scene.render(time)
            return true
        }
        if (frame % FRAMES_EACH == 0) {
            val pick = picks.getOrNull(step)
            // Then the start page and the part's tab in turn, the window's content composed anew for the tab each time:
            // the part's whole screen is then composed as a tab first shown composes it, with no second model for the
            // engine to evaluate ahead of a file opened. Shown again in the same content, a part's screen kept while
            // the start page showed would compose nothing.
            when {
                pick != null -> pick()
                step % 2 == 0 -> workspace.open(Tab.Start)
                else -> {
                    workspace.open(Tab.Part(session))
                    scene.setContent { DittoScreen(workspace) }
                }
            }
        }
        time += FRAME_NANOS
        scene.render(time)
        frame++
        return true
    }

    override fun close() = scene.close()
}
