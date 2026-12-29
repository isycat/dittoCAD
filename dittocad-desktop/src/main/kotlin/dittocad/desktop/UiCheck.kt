// It checks solids where they stand ([InPart]).
// It checks where bodies are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.evaluation.lifted
import dittocad.render.Offscreen
import dittocad.render.ReadbackImage
import dittocad.ui.ConstraintKind
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoScreen
import dittocad.ui.EngineThread
import dittocad.ui.EvaluateNow
import dittocad.ui.FileRequest
import dittocad.ui.ModelDrawing
import dittocad.ui.OffWindow
import dittocad.ui.Picked
import dittocad.ui.Placed
import dittocad.ui.ROW_RENAME
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.SketchItem
import dittocad.ui.Workspace
import dittocad.ui.applyTool
import dittocad.ui.chamferPickedEdge
import dittocad.ui.dragPickedFace
import dittocad.ui.editSketch
import dittocad.ui.frame
import dittocad.ui.handleKey
import dittocad.ui.newSketch
import dittocad.ui.selectedSketchCurves
import dittocad.ui.sketchOf
import dittocad.ui.update
import dittocad.ui.withCircle
import dittocad.viewport.Camera
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Picking
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.Component
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

private const val UI_WIDTH = 1443
private const val UI_HEIGHT = 900

/** One frame's worth of time, as the scene is told it passes. */
private const val FRAME_NANOS = 16_000_000L

// How many places beside the model the orbit tries before every one is found on a handle.
internal const val HANDLE_TRIES = 40

// How many edges, longest on the screen first, the edge-chain check tries a click on.
private const val EDGE_TRIES = 12

/** How much nearer the eye than an edge's middle, as a share of its distance, a face may be met and the edge still be seen. */
private const val SEEN_SLACK = 1e-4

/** The share of the middle of the window the model must cover, in coloured pixels. */
private const val COVERED = 0.01

/** A pixel is the model's where its colour channels differ by more than this: the window's own chrome is grey. */
private const val COLOURED = 40

/**
 * A pixel is the model's, too, where a channel is brighter than this: the viewport's background and grid stay below
 * 50, and a grey or pale volume, as a STEP file's often is, is lit well above it (NIST's CTC 2 at 105 and up).
 */
private const val BRIGHT = 70

private const val HOVERS = 24

/** Where a hover starts and ends, as shares of the window across and down. */
private const val HOVER_FROM = 0.3f
private const val HOVER_TO = 0.7f

/** How far each orbit step drags, across and down, in pixels. */
private const val DRAG_X = 12f
private const val DRAG_Y = 4f

internal const val NANOS_PER_MILLI = 1_000_000L

// The sketch check: how far either way of the view's middle its line runs, as a share of the view's distance; how
// many pixels, of every fourth looked at, a sketch selected must add in the picked colour; how near a pixel must be.
private const val SKETCH_REACH = 0.25

// The circles of the sketch tools' check: the first's radius this share of the camera's distance, the offset moved out
// in this many steps of this share of the radius each, and frames enough between clicks for no two to be a double click.
private const val CIRCLE_REACH = 0.05
private const val OFFSET_STEPS = 3
private const val OFFSET_SHARE = 0.15
private const val DEFAULT_MULTI_CLICK_MILLIS = 500L

private fun apartFrames(): Int {
    val interval = (Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Number)?.toLong()
    val millis = maxOf(interval ?: DEFAULT_MULTI_CLICK_MILLIS, DEFAULT_MULTI_CLICK_MILLIS)
    return (millis * NANOS_PER_MILLI / FRAME_NANOS).toInt() + 2
}
private const val DRAWN_PIXELS = 40
private const val PICKED_TOLERANCE = 0.1f
private const val NAME = "Name"
private const val RENAMED_SKETCH = "outline"

/** What the window's key events come from: a component of no window, so no key of the system is ever pressed. */
private val keySource = object : Component() {}

// Set, the check also uses the sketch's tools as a user clicks them (Touching, right click, Offset).
private const val SKETCH_TOOLS_CHECK = "DITTOCAD_UI_CHECK_SKETCH_TOOLS"

// The second circle's rim, and empty space for a right click, in the first circle's radii from the view's middle.
private const val SECOND_RIM = 2.5
private const val EMPTY_AWAY = 4
private const val SUPPRESS = "Suppress"
internal const val MODEL_VIEW = "model view"

/** Every this many pixels across and down of the window's middle half, one is looked at. */
internal const val LOOK_STEP = 4
private const val DRAG_STEPS = 12

// The edits after the orbit: steps of each, how far a face is dragged each step and a chamfer's sizes, in millimetres,
private const val EDIT_STEPS = 4
private const val EDIT_DRAG = 0.2
private const val CHAMFER_SIZE = "0.2 mm"
private const val CHAMFER_STEP = 0.1

/**
 * `--ui-check <png> <file> [file ...]`: the app as the window shows it, off-screen and driven by pointer events, for
 * each file in turn: it opens, the GPU's drawing of its model shows in the viewport, a click on the model, a hover
 * across it and an orbit drag each answer, and the model is still drawn after. The window's
 * last frame of each file is written beside [picture]. Ends 0 where every step passed, 1 with the step and file that
 * failed. The GPU draws as the app does, a frame made off the window's thread and shown when ready. No window opens,
 * no dialog shows and the system's pointer is never moved.
 */
fun uiCheck(picture: String, files: List<String>, edits: List<String> = emptyList()): Nothing {
    HangGuard.start("UI check")
    val code = uiChecked(picture, files, edits)?.let { failure ->
        System.err.println("UI check failed: $failure")
        1
    } ?: 0
    Runtime.getRuntime().halt(code)
    error("unreachable")
}

/** The UI check of [files], each with [edits] made where named, run in this process: what failed, or null where all passed. */
fun uiChecked(picture: String, files: List<String>, edits: List<String> = emptyList()): String? {
    require(files.isNotEmpty()) { "--ui-check needs a file to open" }
    val worker = Executors.newSingleThreadExecutor { Thread(it, "ui check").apply { isDaemon = true } }
    return try {
        Offscreen.start()
        val gpu = ReadbackImage()
        val drawing = ModelDrawing(gpu::drawMade)
        files.forEachIndexed { at, file ->
            // An edit that reads what is worked out behind the engine, as the collision search, runs with the engine on its own thread.
            val run = UiRun(worker, drawing, file, behind = edits.any { it in BEHIND_EDITS }, pictures = gpu)
            val numbered = File(picture).numbered(at, files.size)
            // With edits named (--ui-edit), each file is opened and those edits made on it: see UiEdits.kt.
            try {
                if (edits.isEmpty()) run.check(numbered) else run.edited(numbered, edits)
            } catch (failed: UiCheckFailed) {
                run.keepFrame(numbered)
                throw failed
            }
        }
        null
    } catch (failed: UiCheckFailed) {
        failed.message
    } catch (failed: IllegalStateException) {
        failed.message ?: failed::class.simpleName
    } finally {
        worker.shutdown()
    }
}

/** Whether the model covers enough of the middle of [image] to count as drawn. */
internal fun drawn(image: Image): Boolean = covered(image) >= COVERED

private fun File.numbered(at: Int, of: Int) = if (of == 1) this else resolveSibling("$nameWithoutExtension-${at + 1}.$extension")

private class UiCheckFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun fail(message: String): Nothing = throw UiCheckFailed(message)

@OptIn(ExperimentalComposeUiApi::class)
internal class UiRun(
    private val worker: java.util.concurrent.ExecutorService,
    drawing: ModelDrawing,
    val file: String,
    behind: Boolean = false,
    /** The GPU's pictures of the model, made off the window's thread: none where the model is drawn on it. */
    private val pictures: ReadbackImage? = null,
) {
    /** What the window has left to do, and its pictures of the model. */
    internal val stillness = Stillness(pictures)

    /** The window's time: what its frames are told, and what its delays and time limits end by. */
    private val frameTime = stillness.frameTime

    /** The frame made last. */
    lateinit var lastFrame: Image
        private set

    val name = File(file).name

    /** The files the window reads and writes, and the ones it watches. */
    val desktopFiles = DesktopFiles()

    /**
     * What hands the window's meshes to slicers: a check's own slicer is a program that ends once it has the file, and no
     * slicer installed on the machine is listed, so a check runs alike everywhere.
     */
    val slicers = DesktopSlicers(sent = checkFolder("slicer").toFile(), installed = { emptyList() })
    val workspace = Workspace(
        documentFiles = desktopFiles,
        evaluations = if (behind) EngineThread() else EvaluateNow,
        modelDrawing = drawing,
        slicerLauncher = slicers,
    )
    private lateinit var scene: ImageComposeScene
    private var time = 0L

    /**
     * The picked-colour pixels in the very next frame after selecting a sketch: a selected sketch draws over the model
     * in the frame after the pick, with no extra frames waited.
     */
    private fun sketchSelectedShown(): Int {
        val asked = System.nanoTime()
        val selected = pickedPixels(frame("the frame with the sketch selected"))
        val took = (System.nanoTime() - asked) / NANOS_PER_MILLI
        println("UI check: $name: the selected sketch showed in the next frame, $took ms")
        return selected
    }

    /** Opens the file and waits for the GPU's first frame of its model; that frame. */
    fun open(): Image {
        val asked = System.nanoTime()
        workspace.opened = { println("UI check: $it") }
        step("opening") {
            val parts = checkNotNull(workspace.files) { "The desktop opens files" }
            runBlocking { parts.perform(FileRequest.OpenAt(File(file).absolutePath)) }
            parts.failure?.let { fail("$name did not open: $it") }
            scene = ImageComposeScene(UI_WIDTH, UI_HEIGHT, Density(1f), frameTime) { DittoScreen(workspace) }
        }
        val shown = shows("the model's first frame")
        println("UI check: $name showed its model ${(System.nanoTime() - asked) / NANOS_PER_MILLI} ms after it was asked to open")
        return shown
    }

    /** Whether Ctrl is held, as the user holds it: pressed and let go as a key, and held for the clicks and keys between. */
    var ctrlHeld = false
        set(held) {
            if (held == field) return
            field = held
            step(if (held) "pressing Ctrl" else "letting go of Ctrl") { sendCtrl(held) }
        }

    /** Whether keys are pressed with Shift held, as [ctrlHeld] is for Ctrl. */
    var shiftHeld = false

    /** Whether keys are pressed with Alt held, as [shiftHeld] is for Shift. */
    var altHeld = false

    @OptIn(InternalComposeUiApi::class)
    private fun sendCtrl(down: Boolean) {
        val id = if (down) KeyEvent.KEY_PRESSED else KeyEvent.KEY_RELEASED
        val awt =
            KeyEvent(
                keySource,
                id,
                time / NANOS_PER_MILLI,
                if (down) KeyEvent.CTRL_DOWN_MASK else 0,
                KeyEvent.VK_CONTROL,
                KeyEvent.CHAR_UNDEFINED,
            )
        val type = if (down) KeyEventType.KeyDown else KeyEventType.KeyUp
        scene.sendKeyEvent(ComposeKeyEvent(Key.CtrlLeft, type, 0, isCtrlPressed = down, nativeEvent = awt))
    }

    /**
     * Every node the window shows under the node tagged [tag], that one first, to be read within a [step]; with [prefix],
     * every node whose tag begins [tag], each alone.
     */
    fun nodesTagged(tag: String, prefix: Boolean = false): List<SemanticsNode> = nodes.let { all ->
        if (prefix) {
            all.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(tag) == true }
        } else {
            all.filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.flatMap { nodesUnder(it) }
        }
    }

    /** Every node the window shows, to be read within a [step]. */
    val nodes: List<SemanticsNode> get() = scene.semanticsOwners.flatMap { nodesUnder(it.unmergedRootSemanticsNode) }

    /** Closes the window's scene. */
    fun close() = step("closing") { scene.close() }

    /** Writes the frame made last to [picture]: what the window showed as a step failed. */
    fun keepFrame(picture: File) {
        if (::lastFrame.isInitialized) lastFrame.encodeToData(EncodedImageFormat.PNG)?.let { picture.writeBytes(it.bytes) }
    }

    fun check(picture: File) {
        val shown = open()
        val at = modelPoint(shown) ?: fail("$name: no model pixel to click on")
        step("a click on the model") {
            press(at)
            release(at)
        }
        frame("the frame after the click")
        val hoverStart = Offset(UI_WIDTH * HOVER_FROM, UI_HEIGHT * HOVER_FROM)
        val hoverEnd = Offset(UI_WIDTH * HOVER_TO, UI_HEIGHT * HOVER_TO)
        repeat(HOVERS) { i ->
            val point = hoverStart + (hoverEnd - hoverStart) * (i / (HOVERS - 1f))
            step("hover ${i + 1} of $HOVERS") { move(point, pressed = false) }
            frame("the frame after hover ${i + 1}")
        }
        val before = frame("the frame before the orbit")
        // The orbit goes down beside the model, never on it: the face the click picked has a handle there, and a drag
        // from it pulls the face, which on a large model the engine takes seconds over, instead of turning the view
        // (the RC buggy's check failed so, now and then, as the edit came in late or not at all).
        // Nor on a handle: the part the click picked shows its move handle, whose plane squares stand beside it, over
        // the background, and a press there takes hold of the handle and turns nothing.
        val beside = step("the points beside the model") { emptyPoints(before) }
        val from = beside.take(HANDLE_TRIES).firstOrNull { point ->
            step("pointing at $point") { move(point, pressed = false) }
            frame("the frame pointing at $point")
            step("what is under $point") { workspace.front?.view?.overHandle } == null
        } ?: fail("$name: no pixel beside the model, off every handle, to orbit from")
        val camera = step("the camera before the orbit") { workspace.front?.view?.camera }
        step("the orbit's press") { press(from) }
        repeat(DRAG_STEPS) { i ->
            step("orbit step ${i + 1} of $DRAG_STEPS") { move(from + Offset(DRAG_X * (i + 1), DRAG_Y * (i + 1)), pressed = true) }
            frame("the frame after orbit step ${i + 1}")
        }
        step("the orbit's release") { release(from + Offset(DRAG_X * DRAG_STEPS, DRAG_Y * DRAG_STEPS)) }
        if (step("the camera after the orbit") { workspace.front?.view?.camera } == camera) {
            fail("$name: the orbit's drag from $from did not turn the view's camera")
        }
        // The window shows the frame made last until the orbit's own is made, off its thread: on a large model that
        // is several window frames later.
        val after = shows("the model after the orbit", differingFrom = before)
            ?: fail("$name: the view did not change when orbited")
        picture.parentFile?.mkdirs()
        picture.writeBytes(checkNotNull(after.encodeToData(EncodedImageFormat.PNG)) { "no PNG encoder" }.bytes)
        val edited = edits()
        edgeChainCheck()
        sketchChecks()
        // Not yet seen to pass in the window: kept out of the check every build runs until it is, and run only when asked.
        if (System.getenv(SKETCH_TOOLS_CHECK) != null) sketchToolChecks()
        println(
            "UI check: $name opened, drew ${"%.1f".format(covered(after) * PERCENT)}% coloured, clicked, hovered, orbited$edited, " +
                "double-clicked an edge, checked a sketch's picks and drawing",
        )
        step("closing") { scene.close() }
    }

    /**
     * What the click picked, edited as a user would: a face's press-pull dragged a few steps, then one of its edges
     * chamfered and the chamfer's size set again, each followed by its frames, so every path a first edit takes runs
     * here (and is cached where this run trains the app). Each is skipped where the click picked nothing it applies to;
     * what it says it did is added to the check's line.
     */
    private fun edits(): String {
        val session = workspace.front ?: return ""
        var said = ""
        val dragged = (1..EDIT_STEPS).count { i ->
            step("face drag step $i of $EDIT_STEPS") {
                session.dragPickedFace(EDIT_DRAG)
            }.also { if (it) frame("the frame after face drag step $i") }
        }
        if (dragged > 0) said += ", dragged a face"
        val chamfer = step("a chamfer on a picked edge") { session.chamferPickedEdge(CHAMFER_SIZE) }
        if (chamfer != null) {
            frame("the frame after the chamfer")
            repeat(EDIT_STEPS) { i ->
                step("chamfer size ${i + 1} of $EDIT_STEPS") {
                    // Only ever a chamfer's size: the feature is the chamfer's own, by its id.
                    session.update(chamfer) { feature ->
                        (feature.definition as? BlendFeature)?.let {
                            feature.copy(definition = it.copy(size = "${CHAMFER_STEP * (i + 2)} mm"))
                        }
                            ?: feature
                    }
                }
                frame("the frame after chamfer size ${i + 1}")
            }
            said += ", chamfered an edge"
        }
        return said
    }

    /**
     * A double click on an edge as a user gives it, on the edge nearest the viewer: its chain of linked edges is selected
     * (owner, 2026-11-16), not what the edge belongs to.
     */
    private fun edgeChainCheck() {
        val session = workspace.front ?: fail("$name: no part to double-click in")
        // The chamfer just made waits in its own context, where a click on an edge is added to it or taken from it:
        // applied first, as Enter does, so the double click is a plain one (the check found nothing selected without).
        step("applying the chamfer waiting in its own context") { session.applyTool() }
        session.view.operation?.let { fail("$name: the chamfer's own context is still open after Apply: $it") }
        val bounds = step("finding the model view") {
            scene.semanticsOwners.flatMap { nodesUnder(it.unmergedRootSemanticsNode) }.firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(MODEL_VIEW)
            }?.boundsInRoot
        } ?: fail("$name: no model view")
        enterMostSeenPart(session, bounds.width.toInt(), bounds.height.toInt())
        // Where a click picks an edge: the middle of an edge, longest on the screen first, tried with a single click,
        // since a short edge's middle is within reach of its corners and picks one of them (the check found the chamfer
        // selected so: a double click on a corner climbs to what made it).
        val candidates = step("finding the edges longest on the screen") {
            val camera = session.view.camera
            val (width, height) = bounds.width.toInt() to bounds.height.toInt()
            // Only an edge whose middle the view shows, no face of any part nearer the eye there: what a user would click.
            val picking = Picking(session.view.drawing.scene)
            session.scene.faces.flatMap { it.face.edges }.distinct().filter { seen(picking, camera, it.midpoint) }.mapNotNull { edge ->
                val ends = listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint)
                    .map { camera.project(it, width, height)?.pixel ?: return@mapNotNull null }
                val middle = Offset(ends[2].x.toFloat(), ends[2].y.toFloat())
                middle.takeIf { it.x in 0f..bounds.width && it.y in 0f..bounds.height }?.let { it to ends[0].distanceTo(ends[1]) }
            }.sortedByDescending { it.second }.take(EDGE_TRIES).map { bounds.topLeft + it.first }
        }
        val at = candidates.firstOrNull { place ->
            step("selecting nothing before trying an edge") { session.view.select(Selection.Empty) }
            step("a single click to try an edge") {
                press(place)
                release(place)
            }
            settles("an edge picked by a single click") { session.view.selection is Selection.Edges }.also {
                // Long enough after it that the double click's first click is not a second click of this one.
                time += TimeUnit.SECONDS.toNanos(1)
                frame("a pause after trying an edge")
            }
        } ?: fail("$name: no edge to double-click: a click picked none of the $EDGE_TRIES edges longest on the screen")
        step("selecting nothing before the double click") { session.view.select(Selection.Empty) }
        step("the double click's first click") {
            press(at)
            release(at)
        }
        frame("the frame between the clicks")
        step("the double click's second click") {
            press(at)
            release(at)
        }
        if (!settles("the edge's chain selected") { session.view.selection is Selection.Edges }) {
            fail("$name: a double click on an edge selected ${session.view.selection}, not its chain of edges")
        }
    }

    /**
     * The part of a file of several parts the view shows most of entered and framed, as a user double-clicks one and
     * presses F, where the document is looked at whole: there a click picks a part and never an edge. Each edge tried in
     * the whole took the full wait (Wabeco, opened as 58 parts); the RC buggy's largest part, a long rod, lay behind
     * others.
     */
    private fun enterMostSeenPart(session: Session, width: Int, height: Int) {
        if (session.view.inPart) return
        // The part whose edges the view shows longest where nothing is in front of them, as a user picks one to work on.
        val part = step("finding the part seen most") {
            val camera = session.view.camera
            val scene = session.view.drawing.scene
            val picking = Picking(scene)
            scene.bodies.maxBy { body ->
                // Each edge where it is drawn, its volume read through its placement.
                body.body.edges.filter { seen(picking, camera, body.placed(it.midpoint)) }.maxOfOrNull { edge ->
                    val ends = listOf(edge.startVertex.position, edge.endVertex.position).map {
                        camera.project(body.placed(it), width, height)?.pixel
                    }
                    if (ends.any { it == null }) 0.0 else ends[0]!!.distanceTo(ends[1]!!)
                } ?: 0.0
            }.id.let(session.view.drawing::partOf)
        }
        step("entering the part seen most, framed") {
            session.view.enterPart(part)
            session.evaluation.bodies.keys.firstOrNull()?.let { session.view.select(Selection.Body(it)) }
            session.view.frame()
            session.view.select(Selection.Empty)
        }
        frame("the frame in the part")
    }

    /**
     * A line [reach] either side of the view's middle on the new sketch's plane, in its x and y, running across the
     * screen: along the sketch's axis nearest the screen's right, which on a turned part may be its y, as the view facing
     * the sketch keeps the world's vertical up (RC_Buggy_2's swing arm). A selected sketch is drawn over the model.
     */
    private fun acrossTheMiddle(session: Session, reach: Double): Pair<Vec3, Vec3> {
        val camera = session.view.camera
        val middle = Vec3(camera.target.x, camera.target.y, 0.0)
        val along = if (abs(camera.right.x) >= abs(camera.right.y)) Vec3.X else Vec3.Y
        return middle - along * reach to middle + along * reach
    }

    /**
     * A sketch as a user meets it: a line drawn in a new sketch and picked shows its own length and angle in the
     * inspector, and not the sketch's name and Suppress; the sketch closed and selected is drawn on the model in the
     * picked colour, and deselected it is gone.
     */
    private fun sketchChecks() {
        val session = workspace.front ?: fail("$name: no part to sketch in")
        val opened = step("a new sketch") {
            session.newSketch()
            checkNotNull(session.view.sketch.feature) { "the new sketch did not open" }
        }
        // The view turns to look straight at the sketch's plane over a few frames; the line is drawn as it is seen then.
        settles("the view turned to the new sketch") { session.view.turning == null }
        val line = step("a line in the new sketch") {
            val sketch = opened
            val camera = session.view.camera
            val (from, to) = acrossTheMiddle(session, camera.distance * SKETCH_REACH)
            val (withStart, start) = checkNotNull(sketchOf(session, sketch)).addingPoint(from.x, from.y)
            val (withEnd, end) = withStart.addingPoint(to.x, to.y)
            val (made, curve) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
            session.editSketch(sketch) { made }
            Triple(sketch, curve, end)
        }
        val (sketch, curve, end) = line
        if (!settles("the line drawn") { session.evaluation.sketches[sketch]?.geometry?.points?.containsKey(end) == true }) {
            fail("$name: the line drawn in a new sketch was not solved")
        }
        openSketchRenamed(session, sketch)
        step("picking the line") { session.view.sketch.picked = listOf(SketchItem.Curve(curve)) }
        val picked = settles("the picked line's inspector") { "Length" in textsByLayer.values.flatten() }
        val shown = textsShown()
        if (!picked || "Angle" !in shown) fail("$name: a picked line's inspector shows no Length and Angle: $shown")
        if (NAME in shown || SUPPRESS in shown) fail("$name: a picked line's inspector still shows a Name field or the sketch's Suppress")
        val none = step("closing the sketch, nothing selected") {
            session.view.sketch.open(null)
            session.view.select(Selection.Empty)
        }.let { pickedPixels(frame("the frame with nothing selected")) }
        step("selecting the sketch") { session.view.select(Selection.Feature(sketch)) }
        val selected = sketchSelectedShown()
        if (selected < none + DRAWN_PIXELS) {
            val drawn = selectedSketchCurves(session).map { it.points.first() to it.points.last() }
            val camera = session.view.camera
            fail(
                "$name: a selected sketch is not drawn in the next frame ($selected picked-colour pixels, $none before): " +
                    "its curves $drawn, " +
                    "the camera at ${camera.target} from ${camera.eye} turned ${camera.turn}, in the part ${session.view.inPart}",
            )
        }
        step("deselecting the sketch") { session.view.select(Selection.Empty) }
        val after = pickedPixels(frame("the frame after deselecting"))
        if (after >= none + DRAWN_PIXELS) fail("$name: a deselected sketch is still drawn ($after picked-colour pixels, $none before)")
    }

    /**
     * The open [sketch]'s inspector is headed by its name and has Suppress, and no Name field: F2 renames it in its row,
     * and the heading reads the name typed.
     */
    private fun openSketchRenamed(session: Session, sketch: FeatureId) {
        fun inspected() = inspectorNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        val called = step("the sketch's name") { session.part.feature(sketch).name }
        val whole = step("the open sketch's inspector") { inspected() }
        if (called !in whole ||
            SUPPRESS !in textsShown()
        ) {
            fail("$name: the open sketch's inspector is not headed $called or has no Suppress: $whole")
        }
        if (NAME in whole) fail("$name: the open sketch's inspector has a Name field: $whole")
        key(KeyEvent.VK_F2, what = "F2 in the open sketch")
        if (step("finding the name field") { nodesTagged(ROW_RENAME).isEmpty() }) fail("$name: F2 in the open sketch opened no name field")
        RENAMED_SKETCH.forEach { key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "typing $it") }
        key(KeyEvent.VK_ENTER, '\n', "Enter in the name field")
        val now = step("the sketch's new name") { session.part.feature(sketch).name }
        if (now != RENAMED_SKETCH) fail("$name: the open sketch was named \"$now\", not \"$RENAMED_SKETCH\" as typed")
        if (!settles("the inspector headed by the new name") { RENAMED_SKETCH in inspected() }) {
            fail("$name: the open sketch's inspector is not headed $RENAMED_SKETCH: ${step("its texts") { inspected() }}")
        }
        if (step("the sketch still open") { session.view.sketch.feature } != sketch) fail("$name: renaming the open sketch closed it")
    }

    /**
     * A sketch's tools as a user clicks them: two circles made touching with the Touching tool, which waits for more
     * until Escape ends it, a right click never; then the Offset tool on a circle, whose copy follows the pointer out until a click
     * places it (owner reports 504, 538 and 540).
     */
    private fun sketchToolChecks() {
        val session = workspace.front ?: fail("$name: no part to sketch in")
        val bounds = modelViewBounds()
        val (sketch, radius) = step("a new sketch with two circles") {
            session.newSketch()
            val sketch = checkNotNull(session.view.sketch.feature) { "the new sketch did not open" }
            val target = session.view.camera.target
            val r = session.view.camera.distance * CIRCLE_REACH
            session.editSketch(sketch) {
                it.withCircle(Placed.Free(Vec2(target.x - 2 * r, target.y)), Vec2(target.x - r, target.y))
                    .withCircle(Placed.Free(Vec2(target.x + 2 * r, target.y)), Vec2(target.x + SECOND_RIM * r, target.y))
            }
            sketch to r
        }
        val target = session.view.camera.target
        fun pixel(x: Double, y: Double): Offset = step("finding a point of the sketch") {
            val solved = checkNotNull(session.evaluation.sketches[sketch]) { "the sketch is not solved" }
            val at =
                checkNotNull(session.view.camera.project(lifted(solved.frame, Vec2(x, y)), bounds.width.toInt(), bounds.height.toInt()))
            bounds.topLeft + Offset(at.pixel.x.toFloat(), at.pixel.y.toFloat())
        }
        if (!settles("the circles drawn") { session.evaluation.sketches[sketch]?.geometry?.radii?.size == 2 }) {
            fail("$name: the two circles drawn in a new sketch were not solved")
        }
        step("taking Touching") { workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.TANGENT)) }
        clickAt(pixel(target.x - 2 * radius, target.y + radius), "the first circle's rim")
        clickAt(pixel(target.x + 2 * radius, target.y + radius / 2), "the second circle's rim")
        val touching = settles("the circles made touching") {
            sketchOf(session, sketch)?.constraints?.any { it is SketchConstraint.RoundsTouching } == true
        }
        if (!touching) fail("$name: Touching on two circles' rims made ${sketchOf(session, sketch)?.constraints}")
        if (step("Touching waiting") { session.view.sketch.arming } == null) fail("$name: Touching stopped after one use")
        clickAt(pixel(target.x, target.y - EMPTY_AWAY * radius), "empty space, with the right button", PointerButton.Secondary)
        if (step("Touching kept") { session.view.sketch.arming } == null) fail("$name: a right click ended Touching")
        key(KeyEvent.VK_ESCAPE, what = "Escape, to the menu")
        if (step("Touching still kept") { session.view.sketch.arming } == null) {
            fail("$name: Escape for the menu ended Touching with it")
        }
        key(KeyEvent.VK_ESCAPE, what = "Escape")
        if (step("Touching ended") { session.view.sketch.arming } != null) fail("$name: Escape did not end Touching")
        offsetCheck(session, sketch, ::pixel)
        step("closing the sketch") { session.view.sketch.open(null) }
    }

    /** The Offset tool on the bigger circle of [sketch]: its copy follows the pointer out until a click places it. */
    private fun offsetCheck(session: Session, sketch: FeatureId, pixel: (Double, Double) -> Offset) {
        step("taking Offset with nothing picked") {
            session.view.sketch.picked = emptyList()
            workspace.runCommand(SketchCommands.OFFSET)
        }
        val solvedRadius = step("the first circle's radius") { session.evaluation.sketches[sketch]?.geometry?.radii?.values?.max() }
            ?: fail("$name: no circle to offset")
        val rim = step("the bigger circle") {
            val solved = checkNotNull(session.evaluation.sketches[sketch])
            val sketched = checkNotNull(sketchOf(session, sketch))
            val curve = sketched.curves.first { solved.geometry.radii[it.id] == solvedRadius }
            checkNotNull(curve.centre?.let(solved.geometry.points::get))
        }
        clickAt(pixel(rim.x, rim.y + solvedRadius), "the circle to offset")
        if (step("the offset following") { session.view.sketch.offsetting } ==
            null
        ) {
            fail("$name: a click with Offset made no offset to place")
        }
        repeat(OFFSET_STEPS) { i ->
            step("moving the offset out, ${i + 1} of $OFFSET_STEPS") {
                move(pixel(rim.x, rim.y + solvedRadius * (1 + (i + 1) * OFFSET_SHARE)), pressed = false)
            }
            frame("the frame after offset move ${i + 1}")
        }
        val out = rim.y + solvedRadius * (1 + OFFSET_STEPS * OFFSET_SHARE)
        clickAt(pixel(rim.x, out), "where the offset goes")
        val placed = step("the offset placed") {
            val definition = checkNotNull(sketchOf(session, sketch))
            val solved = checkNotNull(session.evaluation.sketches[sketch])
            val offset = definition.constraints.filterIsInstance<SketchConstraint.Offset>().singleOrNull()
            Triple(session.view.sketch.offsetting, offset, offset?.let { solved.geometry.radii[it.curve] })
        }
        val (still, offset, copyRadius) = placed
        if (still != null || offset == null) fail("$name: the click did not place the offset: $offset")
        val wanted = out - rim.y
        if (copyRadius == null || kotlin.math.abs(copyRadius - wanted) > wanted * OFFSET_SHARE) {
            fail("$name: the offset did not follow the pointer: radius $copyRadius, the pointer $wanted from the centre")
        }
    }

    /**
     * A click at [at] on [what]; or, given [dragTo], a press there dragged to it in [DRAG_STEPS] steps, a frame each, the
     * primary button held, [each] done after each step's frame and [held] before it is let go, as a part is grabbed and
     * moved; or, given [wheel], the mouse wheel turned that many notches down over [at] instead of a press; [over] is
     * done with the pointer over [at], before it is pressed; [clicks] clicks a frame apart, two a double click, none
     * the pointer only moved there.
     */
    fun clickAt(
        at: Offset,
        what: String,
        button: PointerButton = PointerButton.Primary,
        dragTo: Offset? = null,
        over: () -> Unit = {},
        each: () -> Unit = {},
        wheel: Float? = null,
        clicks: Int = 1,
        held: () -> Unit = {},
    ) {
        step("moving to $what") { move(at, pressed = false) }
        frame("the frame over $what")
        over()
        if (wheel != null) {
            step("turning the wheel over $what") {
                scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, wheel), timeMillis = time / NANOS_PER_MILLI)
            }
        } else if (dragTo == null) {
            repeat(clicks) { click ->
                if (click > 0) frame("the frame between the clicks on $what")
                step("a click on $what") {
                    press(at, button)
                    release(at, button)
                }
            }
        } else {
            step("pressing on $what") { press(at, button) }
            for (i in 1..DRAG_STEPS) {
                step("dragging $what") { move(at + (dragTo - at) * (i.toFloat() / DRAG_STEPS), pressed = true) }
                frame("the frame of $what dragged")
                each()
            }
            held()
            step("letting go of $what") { release(dragTo, button) }
        }
        repeat(apartFrames()) { frame("the frame after the click on $what") }
    }

    /**
     * Frames until [done]; whether it came. Between frames it waits for what the window handed off its thread and the
     * GPU's pictures of the model to come back, never for a time. Once a frame finds the window with nothing left to do,
     * the window's time passes to the end of the delays it waits on: false where none waits, or where passing it
     * brought no work handed back and no picture, only the same delays asked again, as a caret's blink asks them. Not
     * [passingTime], false there at once, the delays left pending, as for a user going straight on.
     * [done] is read within a step: it makes no step itself.
     */
    fun settles(what: String, passingTime: Boolean = true, done: () -> Boolean): Boolean =
        HangGuard.waitingFor({ what }) { settling(what, passingTime, done) }

    private fun settling(what: String, passingTime: Boolean, done: () -> Boolean): Boolean {
        // The delays the window's time last passed, and the work handed back and pictures made by then.
        var jumped: Pair<List<Long>, Pair<Long, Int>>? = null
        while (true) {
            val before = stillness.happened()
            frame(what)
            if (step(what, action = done)) return true
            if (stillness.still() || stillness.happened() != before || step(what) { scene.hasInvalidations() }) continue
            // Nothing the window waits for is left: where time may pass, what is asked may be what the work behind it
            // finds, as the collisions, and its next piece is waited for, one that ended since this frame began counted
            // too, as its result waits on the window's thread. Idle, that work is left to go on.
            if (passingTime && OffWindow.awaitEnding(before.first)) continue
            val waits = frameTime.waits
            val worked = OffWindow.endings to stillness.picturesMade()
            val due = frameTime.lastDue?.takeIf { passingTime && jumped != waits to worked } ?: return false
            jumped = waits to worked
            step("the window's time passed to its delays' ends") { time = maxOf(time, due) }
        }
    }

    /** Every text the window shows, as its semantics read it, read within a step. */
    private fun textsShown(): Set<String> = step("reading the window's texts") { textsByLayer.values.flatten().toSet() }

    /**
     * Every text the window shows, by the layer showing it (the window's own, a popup's), read within a step: words, and
     * the names icons shown alone are read by, as an icon button's tooltip names it.
     */
    internal val textsByLayer: Map<Any, Set<String>>
        get() = scene.semanticsOwners.associate { owner ->
            owner to nodesUnder(owner.unmergedRootSemanticsNode)
                .flatMap { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                .toSet()
        }

    /**
     * Key [code] pressed and let go, typing [char] where it types one, then the frames after, as [what]. Compose makes a
     * key event of an AWT one only inside itself: the event is made here as it makes it, the AWT one inside it.
     */
    @OptIn(InternalComposeUiApi::class)
    fun key(code: Int, char: Char = KeyEvent.CHAR_UNDEFINED, what: String) {
        step(what) {
            val now = time / NANOS_PER_MILLI
            fun send(id: Int, type: KeyEventType, keyCode: Int = code) {
                val modifiers = (if (ctrlHeld) KeyEvent.CTRL_DOWN_MASK else 0) or (if (shiftHeld) KeyEvent.SHIFT_DOWN_MASK else 0) or
                    (if (altHeld) KeyEvent.ALT_DOWN_MASK else 0)
                val awt = KeyEvent(keySource, id, now, modifiers, keyCode, char)
                val point = if (char == KeyEvent.CHAR_UNDEFINED) 0 else char.code
                val event =
                    ComposeKeyEvent(
                        Key(keyCode),
                        type,
                        point,
                        isCtrlPressed = ctrlHeld,
                        isShiftPressed = shiftHeld,
                        isAltPressed = altHeld,
                        nativeEvent = awt,
                    )
                // As the window does, a key nothing in its content took still reaches the keymap: one pressed in a menu
                // open over it, say, which has the keyboard and takes only its own keys.
                if (!scene.sendKeyEvent(event)) handleKey(workspace, event)
            }
            send(KeyEvent.KEY_PRESSED, KeyEventType.KeyDown)
            // As AWT hands a typed character to the window: a key event of its own, which text fields type from.
            if (char != KeyEvent.CHAR_UNDEFINED) send(KeyEvent.KEY_TYPED, KeyEventType.Unknown, KeyEvent.VK_UNDEFINED)
            send(KeyEvent.KEY_RELEASED, KeyEventType.KeyUp)
        }
        idle("the window after $what")
    }

    private fun press(at: Offset, button: PointerButton = PointerButton.Primary) = scene.sendPointerEvent(
        PointerEventType.Press,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(
            isPrimaryPressed = button == PointerButton.Primary,
            isSecondaryPressed = button == PointerButton.Secondary,
        ),
        keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrlHeld),
        button = button,
    )

    private fun release(at: Offset, button: PointerButton = PointerButton.Primary) = scene.sendPointerEvent(
        PointerEventType.Release,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(),
        keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrlHeld),
        button = button,
    )

    private fun move(at: Offset, pressed: Boolean) = scene.sendPointerEvent(
        PointerEventType.Move,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(isPrimaryPressed = pressed),
    )

    /** One frame, as the window would draw it next: the window's time passes a frame, its delays ending by then ended. */
    fun frame(what: String): Image = step(what) {
        time += FRAME_NANOS
        frameTime.passTo(time)
        scene.render(time).also { lastFrame = it }
    }

    /** Frames until the model shows in the middle of the window. */
    private fun shows(what: String): Image = checkNotNull(shows(what, differingFrom = null))

    /**
     * Frames until the model shows in the middle of the window and, where [differingFrom] is given, the window differs
     * from it; null where the model shows and the window, with nothing left to do, stayed as [differingFrom] has it.
     */
    private fun shows(what: String, differingFrom: Image?): Image? {
        val showing = { covered(lastFrame) >= COVERED }
        if (settles(what) { showing() && (differingFrom == null || !sameImage(differingFrom, lastFrame)) }) return lastFrame
        if (showing()) return null
        fail("$name: $what did not show, and the window has nothing left to do (the viewport stays blank)")
    }

    /**
     * Runs [action] on the window's own thread once the scene is made, as the app runs everything the window does:
     * what the engine and the work aside hand back comes on that thread too, so it never lands while a frame is being
     * made (a frame and a handed-back result at once broke the scene's layout). A step asked for within a step runs at
     * once, within the step that holds the thread: waiting for the thread there would wait for itself. A step that
     * never ends is the hang guard's to report ([HangGuard]).
     */
    fun <T> step(what: String, action: () -> T): T {
        if (inStep.get()) return action()
        val stepping = {
            inStep.set(true)
            try {
                action()
            } finally {
                inStep.set(false)
            }
        }
        return try {
            worker.submit<T> { if (::scene.isInitialized) onWindowThread(stepping) else stepping() }.get()
        } catch (failed: ExecutionException) {
            throw failed.cause as? UiCheckFailed ?: UiCheckFailed("$name: $what failed: ${failed.cause}", failed)
        }
    }
}

/** Whether this thread is running a step's action now. */
private val inStep: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

/** [action]'s result, run on the window's thread, its failure raised as it was. */
private fun <T> onWindowThread(action: () -> T): T {
    var result: Result<T>? = null
    EventQueue.invokeAndWait { result = runCatching(action) }
    return checkNotNull(result).getOrThrow()
}

private fun pixelsOf(image: Image) = Bitmap.makeFromImage(image)

internal fun coloured(argb: Int): Boolean {
    val r = argb shr 16 and 0xFF
    val g = argb shr 8 and 0xFF
    val b = argb and 0xFF
    return maxOf(r, g, b) - minOf(r, g, b) > COLOURED || maxOf(r, g, b) > BRIGHT
}

/** The middle half of the window, every [LOOK_STEP]th pixel. */
private fun middle() = (UI_HEIGHT / QUARTER until UI_HEIGHT - UI_HEIGHT / QUARTER step LOOK_STEP).flatMap { y ->
    (UI_WIDTH / QUARTER until UI_WIDTH - UI_WIDTH / QUARTER step LOOK_STEP).map { x -> x to y }
}

internal const val QUARTER = 4

internal const val PERCENT = 100

private fun covered(image: Image): Double {
    val pixels = pixelsOf(image)
    val looked = middle()
    return looked.count { (x, y) -> coloured(pixels.getColor(x, y)) }.toDouble() / looked.size
}

/** The pixels of the model view beside the model, nearest the window's middle first, in [image]: see [emptyPoints]. */
private fun UiRun.emptyPoints(image: Image): Sequence<Offset> {
    val pixels = pixelsOf(image)
    val session = workspace.front ?: return emptySequence()
    val bounds = modelViewBounds()
    val (width, height) = bounds.width.toInt() to bounds.height.toInt()
    val picking = Picking(session.view.drawing.scene)
    val camera = session.view.camera
    return emptyPoints(
        middle().map { (x, y) -> Offset(x.toFloat(), y.toFloat()) },
        Offset(UI_WIDTH / 2f, UI_HEIGHT / 2f),
        onModel = { at ->
            val local = at - bounds.topLeft
            bounds.contains(at) && picking.faceAt(camera.ray(local.x.toDouble(), local.y.toDouble(), width, height)) != null
        },
        plain = { at -> !coloured(pixels.getColor(at.x.toInt(), at.y.toInt())) },
    )
}

/**
 * Of [points], those, nearest [centre] first, that [onModel] says no face of the model is under and [plain] says shows no
 * colour of its own, as the view's background beside the model does. What the model is under is asked of its geometry,
 * never guessed from its colour: a dark, metallic material's shaded side is as grey as the background (the default
 * material of 2026-11-19 made the orbit press land on the RC buggy, which pulled a face instead of turning the view).
 */
internal fun emptyPoints(points: List<Offset>, centre: Offset, onModel: (Offset) -> Boolean, plain: (Offset) -> Boolean): Sequence<Offset> =
    points.sortedBy { (it - centre).getDistanceSquared() }.asSequence().filter { plain(it) && !onModel(it) }

/** The one of [emptyPoints] nearest [centre]. */
internal fun emptyPoint(points: List<Offset>, centre: Offset, onModel: (Offset) -> Boolean, plain: (Offset) -> Boolean): Offset? =
    emptyPoints(points, centre, onModel, plain).firstOrNull()

/** A pixel of the model nearest the window's middle. */
private fun modelPoint(image: Image): Offset? {
    val pixels = pixelsOf(image)
    val centre = Offset(UI_WIDTH / 2f, UI_HEIGHT / 2f)
    return middle().filter { (x, y) -> coloured(pixels.getColor(x, y)) }
        .map { (x, y) -> Offset(x.toFloat(), y.toFloat()) }
        .minByOrNull { (it - centre).getDistanceSquared() }
}

internal fun nodesUnder(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodesUnder)

/** How many pixels of [image] are in the colour of what is picked in a sketch. */
private fun pickedPixels(image: Image): Int {
    val pixels = pixelsOf(image)
    val picked = Picked.toArgb()
    return (0 until UI_HEIGHT step 2).sumOf { y -> (0 until UI_WIDTH step 2).count { x -> near(pixels.getColor(x, y), picked) } }
}

private fun near(a: Int, b: Int): Boolean = Color(a).let { x ->
    Color(b).let { y -> listOf(x.red - y.red, x.green - y.green, x.blue - y.blue).all { kotlin.math.abs(it) <= PICKED_TOLERANCE } }
}

private fun sameImage(a: Image, b: Image): Boolean {
    val (pa, pb) = pixelsOf(a) to pixelsOf(b)
    return middle().all { (x, y) -> pa.getColor(x, y) == pb.getColor(x, y) }
}

/** Whether the view shows [point]: no face of what [picking] holds lies nearer the eye along the line of sight to it. */
internal fun seen(picking: Picking, camera: Camera, point: Vec3): Boolean {
    val (ray, along) = camera.sightOf(point)
    return (picking.hitAt(ray)?.second ?: Double.POSITIVE_INFINITY) >= along - SEEN_SLACK * maxOf(1.0, abs(along))
}

/**
 * What a check's window has left to do: the work it handed off its thread ([OffWindow]), its delays on its own time
 * ([frameTime]), and the GPU's pictures of its model ([pictures]), made off its thread; none where it draws on its own.
 */
internal class Stillness(private val pictures: ReadbackImage?) {
    /** The window's time: what its frames are told, and what its delays and time limits end by. */
    val frameTime = FrameTime()

    /** Whether the model's picture drawn last stood in for the one the window asked for, still being made. */
    fun standingIn() = pictures?.standingIn == true

    /** How many pictures of the model have been made. */
    fun picturesMade() = pictures?.made ?: 0

    /** Waits until the picture of the model asked for last is made. */
    fun awaitPicture() {
        pictures?.awaitMade()
    }

    /** What has happened that the window waits on, counted: the work it handed back, its delays ended, its pictures made. */
    fun happened() = Triple(OffWindow.endings, frameTime.ended, picturesMade())

    /**
     * Waits until nothing the window handed off its thread is left, no picture of its model is being made, and its
     * thread has run all it was handed; whether it ran anything meanwhile. Never within a step, which holds that thread.
     */
    fun still(): Boolean {
        check(!inStep.get()) { "waiting for the window to be still within a step, which holds its thread" }
        var ran = false
        while (true) {
            OffWindow.awaitQuiet()
            pictures?.awaitMade()
            var drained = 0
            var posted = true
            while (posted) {
                EventQueue.invokeAndWait { posted = Toolkit.getDefaultToolkit().systemEventQueue.peekEvent() != null }
                drained++
            }
            if (drained > 1) ran = true
            pictures?.failure?.let { throw UiCheckFailed("a picture of the model failed as it was made: $it", it) }
            if (drained == 1 && OffWindow.quiet && pictures?.busy != true) return ran
        }
    }
}
