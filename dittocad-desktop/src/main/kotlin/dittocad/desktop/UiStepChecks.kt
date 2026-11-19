package dittocad.desktop

import dittocad.code.kotlin.KotlinScripts
import dittocad.kernel.check.MassProperties
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import dittocad.ui.CONFIRMATION
import dittocad.ui.FileRequest
import dittocad.ui.PartFiles
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.change
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import kotlin.math.PI

internal const val STEP_ROUND_TRIP_CHECK = "step-round-trip"

/**
 * `step-round-trip` (milestone M7: STEP read and written): a plain STEP file of a 40 × 30 × 10 mm plate with a 4 mm hole,
 * as another program writes one, opened: one solid of the plate's volume, in a tab of its own. Then the plate's STEP
 * file as dittoCAD writes one, carrying its document, opened: the window asks, and Open the document opens its plate and
 * hole. A box added and Ctrl+S: the file is written back. Opened again the same way, it holds the plate and the box,
 * each of its volume, and nothing is unsaved. The run's model is in front again.
 */
internal fun UiRun.stepRoundTrip(): String {
    val before = workspace.shown
    val files = checkNotNull(workspace.files) { "The desktop opens files" }
    val folder = Files.createTempDirectory("step-round-trip").toFile()
    val plain = File(folder, "$PLAIN.step")
    val kept = File(folder, "$KEPT.step")
    step("writing the plate's STEP files") {
        plain.writeText(StepDocuments.write(plate(), PLAIN, Evaluator(scripts = KotlinScripts()), STAMP, embed = false))
        kept.writeText(StepDocuments.write(plate(), KEPT, Evaluator(scripts = KotlinScripts()), STAMP, embed = true))
    }
    val solids = opened(files, plain, asked = false) { it.title == PLAIN }
    if (!settles("the plate drawn", OPEN_SECONDS) { volumes(solids) == listOf(PLATE) }) {
        fail("$name: the plate's plain STEP file opened as ${volumes(solids)} mm³, not one solid of $PLATE")
    }
    step("closing it") { workspace.close(Tab.Part(solids)) }
    val document = opened(files, kept, asked = true) { it.place == kept.absolutePath }
    if (step("its features") { document.part.features.map { it.name } } != listOf("plate", "hole")) {
        fail("$name: the STEP file's document opened with ${document.part.features.map { it.name }}")
    }
    step("a box added") {
        document.change(
            document.part.adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = BESIDE)).first,
        )
    }
    settled(document, "the box made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    ctrlHeld = true
    key(KeyEvent.VK_S, what = "Ctrl+S")
    ctrlHeld = false
    if (!settles("the tab saved", OPEN_SECONDS) {
            !document.dirty
        }
    ) {
        fail("$name: Ctrl+S left the STEP file's tab unsaved: ${files.failure}")
    }
    step("closing its tab") { workspace.close(Tab.Part(document)) }
    val again = opened(files, kept, asked = true) { it.place == kept.absolutePath }
    if (!settles("the plate and the box drawn", OPEN_SECONDS) { volumes(again) == listOf(ADDED_BOX, PLATE) }) {
        fail("$name: saved and opened again, the file holds ${volumes(again)} mm³, not the box's $ADDED_BOX and the plate's $PLATE")
    }
    if (step("unsaved") { again.dirty }) fail("$name: opened again, the tab is unsaved")
    step("closing it, the run's model in front") {
        workspace.close(Tab.Part(again))
        workspace.show(before)
    }
    return "a plain STEP plate opened as its solid; a STEP file carrying its document opened as the document, a box added " +
        "and saved back by Ctrl+S; opened again, the plate and the box, each whole"
}

/**
 * [file] opened as the window opens a recent file, Open the document answered where it is [asked] whether to open the
 * document it carries; the tab that is [it].
 */
private fun UiRun.opened(files: PartFiles, file: File, asked: Boolean, it: (Session) -> Boolean): Session {
    val open = step("the tabs open") { workspace.documents.toSet() }
    step("opening ${file.name}") { files.request(FileRequest.OpenAt(file.absolutePath)) }
    if (asked) {
        if (!settles("asked how to open ${file.name}", OPEN_SECONDS) { boundsOfText(CONFIRMATION, OPEN_DOCUMENT) != null }) {
            fail("$name: ${file.name}, which carries its document, opened without asking")
        }
        clickAt(step("finding $OPEN_DOCUMENT") { boundsOfText(CONFIRMATION, OPEN_DOCUMENT)!!.center }, OPEN_DOCUMENT)
    }
    if (!settles("${file.name} opened", OPEN_SECONDS) { workspace.documents.any { tab -> tab !in open && it(tab) } }) {
        fail("$name: ${file.name} opened no tab (${files.failure}): ${workspace.documents.map { tab -> tab.title to tab.place }}")
    }
    return step("its tab") { workspace.documents.first { tab -> tab !in open && it(tab) } }
}

/** Each solid's volume in [session], to a tenth of a cubic millimetre, smallest first. */
private fun UiRun.volumes(session: Session): List<Double> = step("measuring the solids") {
    session.document.parts.flatMap { part -> session.resultOf(part.id).evaluation.bodies.values }
        .map { Math.round(MassProperties.of(it).volume * TENTHS) / TENTHS }.sorted()
}

/** A 40 × 30 × 10 mm plate with a 4 mm hole through it. */
private fun plate() = Document().updatingPart(PartId("P1")) { part ->
    part.copy(name = "Plate").adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("2 mm"),
                "20 mm",
                origin = listOf("20 mm", "15 mm", "-5 mm"),
                operation = Operation.Cut(),
            ),
        ).first
}

private const val TENTHS = 10.0
private val PLATE = Math.round((40.0 * 30.0 * 10.0 - PI * 4.0 * 10.0) * TENTHS) / TENTHS
private const val ADDED_BOX = 1000.0
private val BESIDE = listOf("60 mm", "0 mm", "0 mm")
private const val PLAIN = "plate"
private const val KEPT = "kept"
private const val OPEN_DOCUMENT = "Open the document"
private const val STAMP = "2026-01-01T00:00:00Z"
private const val OPEN_SECONDS = 120L
