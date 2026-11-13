package dittocad.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import dittocad.model.document.BlendFeature
import dittocad.render.Offscreen
import dittocad.render.ReadbackImage
import dittocad.ui.App
import dittocad.ui.DesktopFiles
import dittocad.ui.FileRequest
import dittocad.ui.ModelDrawing
import dittocad.ui.Workspace
import dittocad.ui.chamferPickedEdge
import dittocad.ui.dragPickedFace
import dittocad.ui.update
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.EventQueue
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val UI_WIDTH = 1443
private const val UI_HEIGHT = 900

/** One frame's worth of time, as the scene is told it passes. */
private const val FRAME_NANOS = 16_000_000L

/** The longest one step may take: a frame, a click, a hover or a drag step. Longer is a freeze. */
private const val STEP_SECONDS = 10L

/** The longest opening a file may take. */
private const val OPEN_SECONDS = 120L

/** The longest the GPU's first frame of the model may take to show. */
private const val SHOW_SECONDS = 30L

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

/** Every this many pixels across and down of the window's middle half, one is looked at. */
private const val LOOK_STEP = 4
private const val DRAG_STEPS = 12

// The edits after the orbit: steps of each, how far a face is dragged each step and a chamfer's sizes, in millimetres,
// and how long one may take, its evaluation run where the check runs.
private const val EDIT_STEPS = 4
private const val EDIT_DRAG = 0.2
private const val CHAMFER_SIZE = "0.2 mm"
private const val CHAMFER_STEP = 0.1
private const val EDIT_SECONDS = 60L

/**
 * `--ui-check <png> <file> [file ...]`: the app as the window shows it, off-screen and driven by pointer events, for
 * each file in turn: it opens, the GPU's drawing of its model shows in the viewport, a click on the model, a hover
 * across it and an orbit drag each answer within [STEP_SECONDS], and the model is still drawn after. The window's
 * last frame of each file is written beside [picture]. Ends 0 where every step passed, 1 with the step and file that
 * failed. The GPU draws as the app does, a frame made off the window's thread and shown when ready. No window opens,
 * no dialog shows and the system's pointer is never moved.
 */
fun uiCheck(picture: String, files: List<String>): Nothing {
    require(files.isNotEmpty()) { "--ui-check needs a file to open" }
    val worker = Executors.newSingleThreadExecutor { Thread(it, "ui check").apply { isDaemon = true } }
    val code = try {
        Offscreen.start()
        val gpu = ReadbackImage()
        val drawing = ModelDrawing(gpu::drawMade)
        files.forEachIndexed { at, file -> UiRun(worker, drawing, file).check(File(picture).numbered(at, files.size)) }
        0
    } catch (failed: UiCheckFailed) {
        System.err.println("UI check failed: ${failed.message}")
        1
    } catch (failed: IllegalStateException) {
        System.err.println("UI check failed: ${failed.message ?: failed::class.simpleName}")
        1
    }
    // A frozen step still holds the worker: the process ends without waiting for it.
    Runtime.getRuntime().halt(code)
    error("unreachable")
}

private fun File.numbered(at: Int, of: Int) = if (of == 1) this else resolveSibling("$nameWithoutExtension-${at + 1}.$extension")

private class UiCheckFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

private fun fail(message: String): Nothing = throw UiCheckFailed(message)

@OptIn(ExperimentalComposeUiApi::class)
private class UiRun(private val worker: java.util.concurrent.ExecutorService, drawing: ModelDrawing, private val file: String) {
    private val name = File(file).name
    private val workspace = Workspace(documentFiles = DesktopFiles { null }, modelDrawing = drawing)
    private lateinit var scene: ImageComposeScene
    private var time = 0L

    fun check(picture: File) {
        val asked = System.nanoTime()
        workspace.opened = { println("UI check: $it") }
        step("opening", OPEN_SECONDS) {
            val parts = checkNotNull(workspace.files) { "The desktop opens files" }
            runBlocking { parts.perform(FileRequest.OpenAt(File(file).absolutePath)) }
            parts.failure?.let { fail("$name did not open: $it") }
            scene = ImageComposeScene(UI_WIDTH, UI_HEIGHT, Density(1f)) { App(workspace, PictureWindow, rememberAppIcon()) }
        }
        val shown = shows("the model's first frame", SHOW_SECONDS)
        println("UI check: $name showed its model ${(System.nanoTime() - asked) / NANOS_PER_MILLI} ms after it was asked to open")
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
        step("the orbit's press") { press(at) }
        repeat(DRAG_STEPS) { i ->
            step("orbit step ${i + 1} of $DRAG_STEPS") { move(at + Offset(DRAG_X * (i + 1), DRAG_Y * (i + 1)), pressed = true) }
            frame("the frame after orbit step ${i + 1}")
        }
        step("the orbit's release") { release(at + Offset(DRAG_X * DRAG_STEPS, DRAG_Y * DRAG_STEPS)) }
        // The window shows the frame made last until the orbit's own is made, off its thread: on a large model that
        // is several window frames later.
        val after = shows("the model after the orbit", SHOW_SECONDS, differingFrom = before)
            ?: fail("$name: the view did not change when orbited")
        picture.parentFile?.mkdirs()
        picture.writeBytes(checkNotNull(after.encodeToData(EncodedImageFormat.PNG)) { "no PNG encoder" }.bytes)
        val edited = edits()
        println("UI check: $name opened, drew ${"%.1f".format(covered(after) * PERCENT)}% coloured, clicked, hovered, orbited$edited")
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
            step("face drag step $i of $EDIT_STEPS", EDIT_SECONDS) {
                session.dragPickedFace(EDIT_DRAG)
            }.also { if (it) frame("the frame after face drag step $i") }
        }
        if (dragged > 0) said += ", dragged a face"
        val chamfer = step("a chamfer on a picked edge", EDIT_SECONDS) { session.chamferPickedEdge(CHAMFER_SIZE) }
        if (chamfer != null) {
            frame("the frame after the chamfer")
            repeat(EDIT_STEPS) { i ->
                step("chamfer size ${i + 1} of $EDIT_STEPS", EDIT_SECONDS) {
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

    private fun press(at: Offset) = scene.sendPointerEvent(
        PointerEventType.Press,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(isPrimaryPressed = true),
        button = PointerButton.Primary,
    )

    private fun release(at: Offset) = scene.sendPointerEvent(
        PointerEventType.Release,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(),
        button = PointerButton.Primary,
    )

    private fun move(at: Offset, pressed: Boolean) = scene.sendPointerEvent(
        PointerEventType.Move,
        at,
        timeMillis = time / NANOS_PER_MILLI,
        buttons = PointerButtons(isPrimaryPressed = pressed),
    )

    /** One frame, as the window would draw it next, within [STEP_SECONDS]. */
    private fun frame(what: String): Image = step(what) {
        time += FRAME_NANOS
        scene.render(time)
    }

    /** Frames until the model shows in the middle of the window, within [seconds]. */
    private fun shows(what: String, seconds: Long): Image = checkNotNull(shows(what, seconds, differingFrom = null))

    /**
     * Frames until the model shows in the middle of the window and, where [differingFrom] is given, the window differs
     * from it, within [seconds]; null where the model shows and the window stayed as [differingFrom] has it.
     */
    private fun shows(what: String, seconds: Long, differingFrom: Image?): Image? {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (true) {
            val image = frame(what)
            val showing = covered(image) >= COVERED
            if (showing && (differingFrom == null || !sameImage(differingFrom, image))) return image
            if (System.nanoTime() > until) {
                if (showing) return null
                fail("$name: $what did not show within ${seconds}s (the viewport stays blank)")
            }
            Thread.sleep(FRAME_NANOS / NANOS_PER_MILLI)
        }
    }

    /**
     * Runs [action] within [seconds], on the window's own thread once the scene is made, as the app runs everything the
     * window does: what the engine and the work aside hand back comes on that thread too, so it never lands while a
     * frame is being made (a frame and a handed-back result at once broke the scene's layout).
     */
    private fun <T> step(what: String, seconds: Long = STEP_SECONDS, action: () -> T): T = try {
        worker.submit<T> { if (::scene.isInitialized) onWindowThread(action) else action() }.get(seconds, TimeUnit.SECONDS)
    } catch (frozen: TimeoutException) {
        throw UiCheckFailed("$name: $what took over ${seconds}s (frozen)", frozen)
    } catch (failed: ExecutionException) {
        throw failed.cause as? UiCheckFailed ?: UiCheckFailed("$name: $what failed: ${failed.cause}", failed)
    }
}

/** [action]'s result, run on the window's thread, its failure raised as it was. */
private fun <T> onWindowThread(action: () -> T): T {
    var result: Result<T>? = null
    EventQueue.invokeAndWait { result = runCatching(action) }
    return checkNotNull(result).getOrThrow()
}

private fun pixelsOf(image: Image) = Bitmap.makeFromImage(image)

private fun coloured(argb: Int): Boolean {
    val r = argb shr 16 and 0xFF
    val g = argb shr 8 and 0xFF
    val b = argb and 0xFF
    return maxOf(r, g, b) - minOf(r, g, b) > COLOURED || maxOf(r, g, b) > BRIGHT
}

/** The middle half of the window, every [LOOK_STEP]th pixel. */
private fun middle() = (UI_HEIGHT / QUARTER until UI_HEIGHT - UI_HEIGHT / QUARTER step LOOK_STEP).flatMap { y ->
    (UI_WIDTH / QUARTER until UI_WIDTH - UI_WIDTH / QUARTER step LOOK_STEP).map { x -> x to y }
}

private const val QUARTER = 4

private const val PERCENT = 100

private fun covered(image: Image): Double {
    val pixels = pixelsOf(image)
    val looked = middle()
    return looked.count { (x, y) -> coloured(pixels.getColor(x, y)) }.toDouble() / looked.size
}

/** A pixel of the model nearest the window's middle. */
private fun modelPoint(image: Image): Offset? {
    val pixels = pixelsOf(image)
    val centre = Offset(UI_WIDTH / 2f, UI_HEIGHT / 2f)
    return middle().filter { (x, y) -> coloured(pixels.getColor(x, y)) }
        .map { (x, y) -> Offset(x.toFloat(), y.toFloat()) }
        .minByOrNull { (it - centre).getDistanceSquared() }
}

private fun sameImage(a: Image, b: Image): Boolean {
    val (pa, pb) = pixelsOf(a) to pixelsOf(b)
    return middle().all { (x, y) -> pa.getColor(x, y) == pb.getColor(x, y) }
}
