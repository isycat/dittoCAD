package dittocad.desktop

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.DocumentFormat
import dittocad.ui.Evaluations
import dittocad.ui.Notice
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.Workspace
import dittocad.ui.faultWords
import dittocad.ui.open
import dittocad.ui.recoveryState
import dittocad.ui.restoreRecovery
import dittocad.viewport.Camera
import dittocad.viewport.Projection
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The window made again after a failure in its composition, which stops the window for good (Compose keeps no way to
 * start it again): every document open is written to [folder], each as it is and as it was last saved, with the view of
 * its tab, its whole history to undo and redo, what was hidden, the element open and what was picked, and the app is
 * started again on them ([relaunch]), its window where it was. Reopened ([restore]), each document is as it was, still
 * to save where it was saved, and undo and redo walk the same steps as before. Failing again within
 * [AGAIN_WITHIN_MILLIS], the documents are written but the app is not started again: it would only fail again.
 */
internal class Recovery(private val folder: Path, private val now: () -> Long = System::currentTimeMillis) {
    /**
     * Writes [workspace]'s documents and what [fault] was, and starts the app again on them through [relaunch], given
     * the manifest to open; false where it failed too recently to start again, the documents written all the same.
     */
    fun recover(workspace: Workspace, fault: Throwable, relaunch: (Path) -> Unit): Boolean {
        Files.createDirectories(folder)
        val manifest = write(workspace, fault)
        val last = folder.resolve(LAST).takeIf(Files::exists)?.readText()?.toLongOrNull()
        if (last != null && now() - last < AGAIN_WITHIN_MILLIS) return false
        folder.resolve(LAST).writeText(now().toString())
        relaunch(manifest)
        return true
    }

    /** Writes every document of [workspace] and the manifest naming them, with the view of each tab; the manifest. */
    fun write(workspace: Workspace, fault: Throwable): Path {
        val kept = Properties()
        kept[FAULT] = faultWords(fault)
        workspace.documents.forEachIndexed { index, session ->
            val now = folder.resolve("$index-now.dittocad").also { it.writeText(DocumentFormat.encode(session.document)) }
            val saved = folder.resolve("$index-saved.dittocad").also { it.writeText(DocumentFormat.encode(session.savedDocument)) }
            kept["$index.$NOW"] = now.toString()
            kept["$index.$SAVED"] = saved.toString()
            kept["$index.$TITLE"] = session.title
            session.place?.let { kept["$index.$PLACE"] = it }
            kept["$index.$CAMERA"] = cameraWords(session.view.camera)
            val state = folder.resolve("$index-state.json").also { it.writeText(session.recoveryState()) }
            kept["$index.$STATE"] = state.toString()
        }
        kept[COUNT] = workspace.documents.size.toString()
        workspace.front?.let { front -> kept[FRONT] = workspace.documents.indexOf(front).toString() }
        return folder.resolve(MANIFEST).also { path -> Files.newOutputStream(path).use { kept.store(it, null) } }
    }

    companion object {
        /**
         * Opens in [workspace] each document [manifest] names, evaluated by [evaluations]: as it was, still to save
         * where it was saved, with its history, its view and its picks as they were; and says in the front tab what failed.
         */
        fun restore(workspace: Workspace, manifest: Path, evaluations: Evaluations) {
            val kept = Properties().apply { Files.newInputStream(manifest).use(::load) }
            val count = kept.getProperty(COUNT)?.toIntOrNull() ?: 0
            val sessions = (0 until count).mapNotNull { index ->
                val saved =
                    kept.getProperty("$index.$SAVED")?.let { DocumentFormat.decode(Path.of(it).readText()) } ?: return@mapNotNull null
                val now = kept.getProperty("$index.$NOW")?.let { DocumentFormat.decode(Path.of(it).readText()) } ?: saved
                Session(
                    saved,
                    kept.getProperty("$index.$TITLE").orEmpty(),
                    kept.getProperty("$index.$PLACE"),
                    evaluations,
                ).also { session ->
                    if (now != saved) session.changeDocument(now)
                    kept.getProperty("$index.$STATE")?.let { session.restoreRecovery(Path.of(it).readText()) }
                    kept.getProperty("$index.$CAMERA")?.let(::cameraOf)?.let { session.view.camera = it }
                }
            }
            sessions.forEach(workspace::open)
            val front = kept.getProperty(FRONT)?.toIntOrNull()?.let(sessions::getOrNull) ?: sessions.lastOrNull()
            front?.let { session ->
                workspace.open(session)
                workspace.notices.notify(
                    Tab.Part(session),
                    Notice(
                        "${kept.getProperty(
                            FAULT,
                        ).orEmpty()} The window was made again with every document as it was, its undo and redo too.",
                        failed = true,
                    ),
                )
            }
        }

        private fun cameraWords(camera: Camera) = listOf(
            camera.target.x,
            camera.target.y,
            camera.target.z,
            camera.distance,
            camera.yaw,
            camera.pitch,
            camera.fieldOfView,
        ).plus(listOf(camera.turn.row0, camera.turn.row1, camera.turn.row2).flatMap { listOf(it.x, it.y, it.z) })
            .joinToString(",") + ",${camera.projection.name}"

        private fun cameraOf(words: String): Camera? {
            val parts = words.split(",")
            // The turn into the frame the model is drawn in follows, kept since a part placed turned in its assembly opened
            // upside down again once recovered (Support Wabeco); a manifest kept before it has none, and is drawn unturned.
            val numbers = parts.dropLast(1).mapNotNull { it.toDoubleOrNull() }
                .takeIf { it.size == CAMERA_NUMBERS || it.size == CAMERA_NUMBERS + TURN_NUMBERS }
            val projection = Projection.entries.firstOrNull { it.name == parts.last() }
            return if (numbers == null || projection == null) {
                null
            } else {
                val (x, y, z, distance) = numbers
                val turn = numbers.drop(CAMERA_NUMBERS).chunked(SPACE).map { (a, b, c) -> Vec3(a, b, c) }.takeIf { it.size == SPACE }
                    ?.let { (row0, row1, row2) -> Transform(row0, row1, row2, Vec3.ZERO) } ?: Transform.IDENTITY
                Camera(Vec3(x, y, z), distance, numbers[YAW], numbers[PITCH], numbers[FIELD_OF_VIEW], projection, turn = turn)
            }
        }

        private const val MANIFEST = "recovery.properties"
        private const val LAST = "relaunched-at"
        private const val COUNT = "count"
        private const val FRONT = "front"
        private const val FAULT = "fault"
        private const val NOW = "now"
        private const val SAVED = "saved"
        private const val TITLE = "title"
        private const val PLACE = "place"
        private const val CAMERA = "camera"
        private const val STATE = "state"
        private const val CAMERA_NUMBERS = 7
        private const val TURN_NUMBERS = 9
        private const val SPACE = 3
        private const val YAW = 4
        private const val PITCH = 5
        private const val FIELD_OF_VIEW = 6
        private const val AGAIN_WITHIN_MILLIS = 60_000L
    }
}

/** Whether this, or what caused it, failed in the making of a composition: Compose's own composer is in its trace. */
internal fun Throwable.inComposition(): Boolean = generateSequence(this) { it.cause }.any { fault ->
    fault.stackTrace.any { frame ->
        frame.className.startsWith(COMPOSE_RUNTIME) && COMPOSING.any { it in frame.className }
    }
}

private const val COMPOSE_RUNTIME = "androidx.compose.runtime."
private val COMPOSING = listOf("Composer", "Recomposer", "CompositionImpl")
