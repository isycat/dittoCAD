package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.render.ReadbackImage
import dittocad.ui.Commands
import dittocad.ui.FREEDOM_MARK
import dittocad.ui.INHERITED_MARK
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.OVERLAP_THRESHOLD
import dittocad.ui.PICK_LINK
import dittocad.ui.SKIP_OVERLAP_CHECK
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.WARNINGS
import dittocad.ui.WARNING_ROW
import dittocad.ui.change
import dittocad.ui.question
import dittocad.ui.workingBehind
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import org.jetbrains.skia.Bitmap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val ASSEMBLY_REPORTS = "assembly-reports"
internal const val SUPPRESS_SEVERAL = "suppress-several"
internal const val DELETE_SEVERAL = "delete-several"

/** How long the collision search of an assembly may take to show its first warnings. */
private const val WARNINGS_SECONDS = 300L

/** How long the inspector may take to show what a pick shows. */
private const val INSPECTOR_SECONDS = 30L

/**
 * `assembly-reports`: on an assembly with collisions, instances and assemblies (the RC buggy), the window as reports
 * 618–625 and 639 left it, each read from what the window shows: the warning sign and its list's rows (618, 619); a
 * part picked has its freedom as a mark beside its name (622) and the document's overlap warning threshold with the
 * document's settings (639); an instance picked has the inherited-value mark (621); two parts picked are listed as
 * links with the settings they share (620, 623); an assembly picked has Ignore overlaps (624); and a part picked with a
 * face of another added by Ctrl picks both parts whole (625).
 */
internal fun UiRun.assemblyReports(session: Session): String {
    step("looking at the document whole") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
    }
    if (!settles("the warning sign", WARNINGS_SECONDS) { nodesTagged(WARNINGS).isNotEmpty() }) {
        fail("$name: no warning sign within ${WARNINGS_SECONDS}s, though its parts collide")
    }
    val sign = step("the warning sign") { nodesTagged(WARNINGS).first().boundsInRoot }
    clickAt(sign.center, "the warning sign")
    if (!settles("the warnings' rows", INSPECTOR_SECONDS) { nodesTagged(WARNING_ROW).isNotEmpty() }) {
        fail("$name: the warning sign opened no rows")
    }
    // Each row once: the nodes under a row are listed with it.
    val rows = step("counting the warnings' rows") {
        nodesTagged(WARNING_ROW).count { it.config.getOrNull(SemanticsProperties.TestTag) == WARNING_ROW }
    }
    clickAt(sign.center, "the warning sign again, to close its list")
    // What follows reads the window once nothing works behind it: the search for collisions ending, not the clock, says so.
    if (!settles("the search for collisions ends", WARNINGS_SECONDS) { !session.workingBehind() }) {
        fail("$name: the search for collisions did not end within ${WARNINGS_SECONDS}s")
    }
    val parts = step("the document's parts") { session.document.parts }
    val own = parts.first { it.link == null }
    shows(session, Selection.Part(own.id), "a part", FREEDOM_MARK)
    parts.firstOrNull { it.link != null }?.let { instance ->
        shows(session, Selection.Part(instance.id), "an instance", INHERITED_MARK)
    }
    val two = parts.filter { it.link == null }.take(2).map { Selection.Part(it.id) }
    step("picking two parts") { session.view.select(Selection.Rows(two)) }
    val linked = settles("the two parts as links", INSPECTOR_SECONDS) {
        nodesTagged(PICK_LINK).size >= 2 && nodesTagged(SKIP_OVERLAP_CHECK).isNotEmpty()
    }
    if (!linked) {
        fail(
            "$name: two parts picked show ${step("counting links") {
                nodesTagged(PICK_LINK).size
            }} links or no $SKIP_OVERLAP_CHECK",
        )
    }
    val assembly = step("the document's assemblies") { session.document.assemblies.firstOrNull() }
    assembly?.let { shows(session, Selection.Assembly(it.id), "an assembly", SKIP_OVERLAP_CHECK) }
    shows(session, Selection.Part(own.id), "a part, for the document's threshold", "$NUMBER_FIELD:$OVERLAP_THRESHOLD")
    val both = ctrlFaceAddsAPart(session)
    return "$rows warnings listed; a part's freedom mark, an instance's inherited mark, two parts as links with " +
        "$SKIP_OVERLAP_CHECK${if (assembly != null) ", an assembly's $SKIP_OVERLAP_CHECK" else ""}, the document's " +
        "$OVERLAP_THRESHOLD beside a part; Ctrl and a face picked ${both.joinToString(" and ")} whole"
}

/** [picked] picked: the window shows a node tagged [tag] within [INSPECTOR_SECONDS]. */
private fun UiRun.shows(session: Session, picked: Selection, what: String, tag: String) {
    step("picking $what") { session.view.select(picked) }
    if (!settles("$what's $tag", INSPECTOR_SECONDS) { nodesTagged(tag).isNotEmpty() }) fail("$name: $what picked shows no $tag")
}

/** A part picked whole, then a face of another part with Ctrl, as the view takes a Ctrl-click: both parts picked whole (report 625). */
private fun UiRun.ctrlFaceAddsAPart(session: Session): List<String> {
    val (first, face) = step("a face of each of two parts") {
        val drawing = session.view.drawing
        val faces = drawing.scene.faces
        val first = drawing.partOf(faces.first().body)
        first to (faces.firstOrNull { drawing.partOf(it.body) != first } ?: fail("$name: one part drawn alone"))
    }
    step("picking a part, then a face of another with Ctrl") {
        session.view.select(Selection.Part(first))
        session.view.select(face, adding = true)
    }
    val picked = step("what is picked") { session.view.selection }
    val parts = (picked as? Selection.Rows)?.rows?.map { (it as? Selection.Part)?.id }
    val second = step("the face's part") { session.view.drawing.partOf(face.body) }
    if (parts == null || parts.toSet() != setOf(first, second)) fail("$name: a part and a Ctrl-clicked face of another picked $picked")
    return listOf(first, second).map { partName(session, it) }
}

/**
 * `suppress-several`: a new document with two boxes, both rows picked, Suppress: both suppressed in one step named
 * "Suppress 2 elements"; again: both unsuppressed, "Unsuppress 2 elements" (report 643).
 */
internal fun UiRun.suppressSeveral(): String {
    val (session, _) = boxDocument()
    step("a second box") {
        val (part, _) = session.part.adding("Second box", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "50 mm"))
        session.change(part)
    }
    settled(session, "the second box made").takeIf { it.isNotEmpty() }?.let { fail("$name: the second box: ${it.joinToString("; ")}") }
    val picked = step("picking both boxes' rows") {
        val rows = session.part.features.map { Selection.Feature(it.id) }
        session.view.select(Selection.Rows(rows))
        rows.map { it.id }
    }
    listOf(true to "Suppress 2 elements", false to "Unsuppress 2 elements").forEach { (suppressed, said) ->
        step("picking both boxes' rows") { session.view.select(Selection.Rows(picked.map(Selection::Feature))) }
        if (!step(said) { workspace.runCommand(Commands.SUPPRESS_FEATURE) }) fail("$name: Suppress did not run on two rows picked")
        settled(session, said)
        val states = step("the boxes' states") { picked.map { session.part.feature(it).suppressed } }
        if (states.any { it != suppressed }) fail("$name: after \"$said\" the boxes are suppressed $states")
        val step = step("the undo step") { session.undoSteps.first() }
        if (step != said) fail("$name: the undo step is \"$step\", not \"$said\"")
    }
    return "two boxes picked, Suppress and Suppress again: \"Suppress 2 elements\", \"Unsuppress 2 elements\", each one step"
}

/**
 * `delete-several`: two volumes picked together on the model are both deleted by Delete, as one step to undo, and one
 * undo brings both back (every action takes the whole selection, docs/ux-standards.md section 14).
 */
internal fun UiRun.deleteSeveral(): String {
    val (session, _) = boxDocument()
    step("a second box") {
        val (part, _) = session.part.adding("Second box", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "50 mm"))
        session.change(part)
    }
    settled(session, "the second box made").takeIf { it.isNotEmpty() }?.let { fail("$name: the second box: ${it.joinToString("; ")}") }
    val before = step("the document") { session.document }
    val bodies = step("picking both volumes on the model") {
        session.evaluation.bodies.keys.toList().also { session.view.select(Selection.Bodies(it)) }
    }
    if (bodies.size < 2) fail("$name: ${bodies.size} volumes to pick, not 2")
    if (!step("Delete") { workspace.runCommand(Commands.DELETE) }) fail("$name: Delete did not run on two volumes picked")
    step("deleting what builds on them too, where asked") {
        session.question()?.answers?.firstOrNull { it.default }?.give()
    }
    settled(session, "deleted")
    val left = step("the volumes left") { session.evaluation.bodies.keys.filter { it in bodies } }
    if (left.isNotEmpty()) fail("$name: Delete left $left of the volumes picked")
    step("one undo") { session.undo() }
    settled(session, "undone")
    if (step("the document after undo") { session.document } != before) fail("$name: one undo did not bring both volumes back")
    return "two volumes picked on the model, Delete: both gone as one step, one undo brings both back"
}

private fun partName(session: Session, part: PartId) = session.document.partsById[part]?.name ?: part.value
