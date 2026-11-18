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
import dittocad.ui.IGNORE_OVERLAPS
import dittocad.ui.INHERITED_MARK
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.OVERLAP_THRESHOLD
import dittocad.ui.PICK_LINK
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.WARNINGS
import dittocad.ui.WARNING_ROW
import dittocad.ui.change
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
internal const val EDGE_CONTRAST = "edge-contrast"
internal const val SUPPRESS_SEVERAL = "suppress-several"

/** How long the clash search of an assembly may take to show its first warnings. */
private const val WARNINGS_SECONDS = 300L

/** How long the inspector may take to show what a pick shows. */
private const val INSPECTOR_SECONDS = 30L

/** The least WCAG contrast an edge's pixel must have with the face beside it, as drawn (report 617). */
private const val EDGE_LEAST = 3.0

/** The picture the edge contrast is measured in, in pixels, and the places along an edge it is measured at. */
private const val EDGE_WIDE = 400
private const val EDGE_HIGH = 300
private const val EDGE_ALONG = 40
private const val EDGE_ACROSS = 3

/**
 * `assembly-reports`: on an assembly with clashes, instances and assemblies (the RC buggy), the window as reports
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
        fail("$name: no warning sign within ${WARNINGS_SECONDS}s, though its parts clash")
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
    val parts = step("the document's parts") { session.document.parts }
    val own = parts.first { it.link == null }
    shows(session, Selection.Part(own.id), "a part", FREEDOM_MARK)
    parts.firstOrNull { it.link != null }?.let { instance ->
        shows(session, Selection.Part(instance.id), "an instance", INHERITED_MARK)
    }
    val two = parts.filter { it.link == null }.take(2).map { Selection.Part(it.id) }
    step("picking two parts") { session.view.select(Selection.Rows(two)) }
    val linked = settles("the two parts as links", INSPECTOR_SECONDS) {
        nodesTagged(PICK_LINK).size >= 2 && nodesTagged(IGNORE_OVERLAPS).isNotEmpty()
    }
    if (!linked) fail("$name: two parts picked show ${step("counting links") { nodesTagged(PICK_LINK).size }} links or no $IGNORE_OVERLAPS")
    val assembly = step("the document's assemblies") { session.document.assemblies.firstOrNull() }
    assembly?.let { shows(session, Selection.Assembly(it.id), "an assembly", IGNORE_OVERLAPS) }
    shows(session, Selection.Part(own.id), "a part, for the document's threshold", "$NUMBER_FIELD:$OVERLAP_THRESHOLD")
    val both = ctrlFaceAddsAPart(session)
    return "$rows warnings listed; a part's freedom mark, an instance's inherited mark, two parts as links with " +
        "$IGNORE_OVERLAPS${if (assembly != null) ", an assembly's $IGNORE_OVERLAPS" else ""}, the document's " +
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
 * `edge-contrast`: boxes of black, dark grey, mid-grey and white drawn by the app's own GPU drawing, seen from the corner
 * and from nearly in front, with the smoothing the window has: the pixel across the edge nearest the eye most unlike the
 * face beside it contrasts with it by [EDGE_LEAST] or more wherever along the edge it is measured (report 617).
 */
internal fun UiRun.edgeContrast(): String {
    val smoothing = step("the window's smoothing") { workspace.front?.view?.smoothing ?: Smoothing.FAST }
    val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
    val mesh = Tessellator(0.02).mesh(box).orThrow()
    val cameras = listOf(Camera.framing(box.bounds), Camera.framing(box.bounds, yaw = -PI / 2 + 0.02, pitch = 0.3))
    val greys = listOf(12, 100, 128, 240)
    val least = greys.flatMap { grey ->
        cameras.map { camera ->
            step("the edge on grey $grey") { grey to leastContrast(box, mesh, Rgb(grey, grey, grey), camera, smoothing) }
        }
    }.minBy { it.second }
    val said = "%.2f".format(least.second)
    if (least.second < EDGE_LEAST) fail("$name: an edge on grey ${least.first} contrasts by $said, under $EDGE_LEAST")
    return "edges on ${greys.joinToString()} greys with $smoothing: the least contrast $said (on ${least.first})"
}

private fun leastContrast(
    box: dittocad.kernel.topology.Body,
    mesh: dittocad.kernel.mesh.BodyMesh,
    colour: Rgb,
    camera: Camera,
    smoothing: Smoothing,
): Double {
    val scene = Scene(listOf(SceneBody("box", box, mesh, colour)))
    val frame = ModelFrame(
        scene,
        emptyList(),
        Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(camera, EDGE_WIDE, EDGE_HIGH),
        Backdrop(Rgb(70, 74, 82), null),
        emptyList(),
        smoothing,
    )
    val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
    fun luminance(x: Int, y: Int): Double = (BYTES_PER_PIXEL * (y * EDGE_WIDE + x)).let { at ->
        wcagLuminance(bytes[at + 2].toInt() and BYTE, bytes[at + 1].toInt() and BYTE, bytes[at].toInt() and BYTE)
    }
    val face = checkNotNull(camera.project(Vec3(5.0, 5.0, 10.0), EDGE_WIDE, EDGE_HIGH)).pixel
    val beside = luminance(face.x.roundToInt(), face.y.roundToInt())
    return (1 until EDGE_ALONG).minOf { step ->
        val edge = checkNotNull(camera.project(Vec3(10.0 * step / EDGE_ALONG, 0.0, 10.0), EDGE_WIDE, EDGE_HIGH)).pixel
        (-EDGE_ACROSS..EDGE_ACROSS).maxOf { dy ->
            val on = luminance(edge.x.roundToInt(), edge.y.roundToInt() + dy)
            (max(on, beside) + WCAG_FLARE) / (min(on, beside) + WCAG_FLARE)
        }
    }
}

/** A colour's relative luminance, as WCAG works it from its sRGB channels. */
private fun wcagLuminance(red: Int, green: Int, blue: Int): Double {
    fun linear(channel: Int) = (channel / CHANNEL_MOST).let {
        if (it <= SRGB_KNEE) it / SRGB_SLOPE else ((it + SRGB_OFFSET) / (1 + SRGB_OFFSET)).pow(SRGB_POWER)
    }
    return LUMA_RED * linear(red) + LUMA_GREEN * linear(green) + LUMA_BLUE * linear(blue)
}

// The sRGB transfer and Rec. 709's weights, as WCAG works luminance, and the flare it adds to both sides of a ratio.
private const val CHANNEL_MOST = 255.0
private const val SRGB_KNEE = 0.03928
private const val SRGB_SLOPE = 12.92
private const val SRGB_OFFSET = 0.055
private const val SRGB_POWER = 2.4
private const val LUMA_RED = 0.2126
private const val LUMA_GREEN = 0.7152
private const val LUMA_BLUE = 0.0722
private const val WCAG_FLARE = 0.05
private const val BYTES_PER_PIXEL = 4
private const val BYTE = 0xff

private fun partName(session: Session, part: PartId) = session.document.parts.firstOrNull { it.id == part }?.name ?: part.value
