package dittocad.desktop

import com.isycat.editormodule.host.DocumentRecovery
import com.isycat.editormodule.host.SessionHome
import com.isycat.editormodule.host.systemRuns
import dittocad.kernel.math.Vec3
import dittocad.model.document.DocumentFormat
import dittocad.ui.DocumentType
import dittocad.ui.Evaluations
import dittocad.ui.FileForm
import dittocad.ui.Notice
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.Workspace
import dittocad.ui.faultWords
import dittocad.ui.open
import dittocad.ui.projectRootOf
import dittocad.ui.recoveryState
import dittocad.ui.rejoinsProject
import dittocad.ui.restoreRecovery
import dittocad.viewport.Camera
import dittocad.viewport.Projection
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val DocumentRecovery.Kept.inManifest: Boolean
    get() = type?.let { it == DocumentType.ID } ?: (copy.extension.lowercase() in FileForm.SAVED_AS_EXTENSIONS)

// Claim and release move whole directories. Leave mixed ones for the host to offer the other editors' work.
internal suspend fun DocumentRecovery.claimRestored(run: String): List<DocumentRecovery.Kept> =
    claim(leftBy(run).groupBy { it.copy.parent }.values.filter { group -> group.all { it.inManifest } }.flatten())

internal fun SessionHome.afterRestoring(run: String?): SessionHome {
    val copies = recovery ?: return this
    if (run == null) return this
    val offered = object : DocumentRecovery by copies {
        override suspend fun left(): List<DocumentRecovery.Kept> {
            val other = copies.leftBy(run).filterNot { it.inManifest }
            val mixed = other.mapTo(hashSetOf()) { it.copy.parent }
            return copies.left().filterNot { it.copy.parent in mixed } + other
        }
    }
    return SessionHome(preferences, offered, log)
}

/**
 * The window made again after a failure that ended it, in its composition, an effect or a scope (Compose keeps no way
 * to start it again): every document open is written to [folder], each as it is and as it was last saved, with the view of
 * its tab, its whole history to undo and redo, what was hidden, the element open and what was picked, and the app is
 * started again on them ([relaunch]), its window where it was. Reopened ([restore]), each document is as it was, still
 * to save where it was saved, and undo and redo walk the same steps as before. Failing again within
 * [AGAIN_WITHIN_MILLIS], or after [RESTARTS_MOST] such starts within [RESTARTS_WITHIN_MILLIS], as where a document fails each
 * time once it is worked out, the documents are written but the app is not started again: it would only fail again.
 */
internal class Recovery(private val folder: Path, private val now: () -> Long = System::currentTimeMillis) {
    /**
     * Recovers ([recover]) from a [fault] the window does not outlive: any that [ended] it, wherever it was thrown, or
     * one in its composition. False too for one it does outlive, which writes nothing.
     */
    fun recoverAfter(workspace: Workspace, fault: Throwable, ended: Boolean, relaunch: (Path) -> Unit): Boolean =
        (ended || fault.inComposition()) && recover(workspace, fault, relaunch)

    /**
     * Writes [workspace]'s documents and what [fault] was, and starts the app again on them through [relaunch], given
     * the manifest to open; false where it failed too recently to start again, the documents written all the same.
     */
    fun recover(workspace: Workspace, fault: Throwable, relaunch: (Path) -> Unit): Boolean {
        val manifest = keep(workspace, fault)
        written = null
        val at = now()
        val restarts = folder.resolve(RESTARTS).takeIf(Files::exists)?.readText().orEmpty().lines()
            .mapNotNull(String::toLongOrNull).filter { at - it < RESTARTS_WITHIN_MILLIS }
        if (restarts.size >= RESTARTS_MOST || restarts.any { at - it < AGAIN_WITHIN_MILLIS }) return false
        folder.resolve(RESTARTS).writeText((restarts + at).joinToString("\n"))
        relaunch(manifest)
        return true
    }

    /** The manifest [keep] wrote, until the app is started again on it. */
    private var written: Path? = null

    /**
     * Writes [workspace]'s documents before the window goes, for [recover] to start the app on; written once, however
     * often asked. Asked while they are being written, as where the host waited no longer for it, it waits for that.
     */
    @Synchronized
    fun keep(workspace: Workspace, fault: Throwable): Path = written ?: run {
        Files.createDirectories(folder)
        write(workspace, fault).also { written = it }
    }

    /** Writes every document of [workspace] and the manifest naming them, with the view of each tab; the manifest. */
    fun write(workspace: Workspace, fault: Throwable): Path {
        val kept = Properties()
        kept[FAULT] = faultWords(fault)
        kept[RUN] = systemRuns.own
        workspace.documents.forEachIndexed { index, session ->
            val now = folder.resolve("$index-now.dittocad").also { it.writeText(DocumentFormat.encode(session.document)) }
            val saved = folder.resolve("$index-saved.dittocad").also { it.writeText(DocumentFormat.encode(session.savedDocument)) }
            kept["$index.$NOW"] = now.toString()
            kept["$index.$SAVED"] = saved.toString()
            kept["$index.$TITLE"] = session.title
            session.place?.let { kept["$index.$PLACE"] = it }
            kept["$index.$PROJECT"] = (workspace.files?.projectRootOf(session.place) != null).toString()
            kept["$index.$CAMERA"] = cameraWords(session.view.worldCamera)
            val state = folder.resolve("$index-state.yaml").also { it.writeText(session.recoveryState()) }
            kept["$index.$STATE"] = state.toString()
        }
        kept[COUNT] = workspace.documents.size.toString()
        workspace.front?.let { front -> kept[FRONT] = workspace.documents.indexOf(front).toString() }
        return folder.resolve(MANIFEST).also { path -> Files.newOutputStream(path).use { kept.store(it, null) } }
    }

    companion object {
        /** The exact name the host gives the run that wrote [manifest]. */
        fun runOf(manifest: Path): String? = Properties().apply { Files.newInputStream(manifest).use(::load) }.getProperty(RUN)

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
                val inProject = kept.getProperty("$index.$PROJECT").toBoolean()
                // A project that cannot be read any more is saved where the user says, never over it as one file.
                val place = kept.getProperty("$index.$PLACE")
                    ?.takeIf { !inProject || runBlocking { workspace.files?.rejoinsProject(it) == true } }
                Session(
                    saved,
                    kept.getProperty("$index.$TITLE").orEmpty(),
                    place,
                    evaluations,
                ).also { session ->
                    if (now != saved) session.changeDocument(now)
                    kept.getProperty("$index.$STATE")?.let { session.restoreRecovery(Path.of(it).readText()) }
                    kept.getProperty("$index.$CAMERA")?.let(::cameraOf)?.let { session.view.worldCamera = it }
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
        ).joinToString(",") + ",${camera.projection.name}"

        private fun cameraOf(words: String): Camera? {
            val parts = words.split(",")
            // The world's camera: the frame the model is drawn in turns the camera it is drawn with, never this one.
            val numbers = parts.dropLast(1).mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == CAMERA_NUMBERS }
            val projection = Projection.entries.firstOrNull { it.name == parts.last() }
            return if (numbers == null || projection == null) {
                null
            } else {
                val (x, y, z, distance) = numbers
                Camera(Vec3(x, y, z), distance, numbers[YAW], numbers[PITCH], numbers[FIELD_OF_VIEW], projection)
            }
        }

        private const val MANIFEST = "recovery.properties"
        private const val RESTARTS = "relaunched-at"
        private const val RUN = "run"
        private const val COUNT = "count"
        private const val FRONT = "front"
        private const val FAULT = "fault"
        private const val NOW = "now"
        private const val SAVED = "saved"
        private const val TITLE = "title"
        private const val PLACE = "place"
        private const val PROJECT = "project"
        private const val CAMERA = "camera"
        private const val STATE = "state"
        private const val CAMERA_NUMBERS = 7
        private const val YAW = 4
        private const val PITCH = 5
        private const val FIELD_OF_VIEW = 6
        private const val AGAIN_WITHIN_MILLIS = 60_000L
        private const val RESTARTS_MOST = 3
        private const val RESTARTS_WITHIN_MILLIS = 1_800_000L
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
