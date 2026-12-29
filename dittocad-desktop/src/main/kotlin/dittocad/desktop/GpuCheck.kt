// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import dittocad.render.Offscreen
import dittocad.render.ReadbackImage
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.InPart
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.system.exitProcess

/** Not a multiple of 64: a readback's rows are padded to 256 bytes, and a frame of such a width once overran them. */
private const val WIDTH = 1283
private const val HEIGHT = 800

/** The background the check draws on: a pixel of any other colour is the model. */
private val BACKDROP = Rgb(14, 15, 18)

/** The share of the frame the model must cover for the check to pass: a frame of background alone fails. */
private const val COVERED = 0.02

/** Every this many pixels across and down, one is looked at. */
private const val STEP = 4

/**
 * `--gpu-check <png> <file>`: opens [files], draws the front document's model once on the GPU as the window's view does
 * (WebGPU off-screen, read back), writes the frame to [picture] and ends: 0 where the model was drawn, 1 with the cause
 * on the error stream where the GPU could not start or drew nothing. No window opens and no dialog shows.
 */
fun gpuCheck(picture: String, files: List<String>): Nothing {
    val code = try {
        Offscreen.start()
        val scene = checkNotNull(openedWorkspace(files).front) { "--gpu-check needs a file to open" }.scene
        check(scene.bodies.isNotEmpty()) { "the file opened has no bodies to draw" }
        val camera = Camera.framing(scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(scene.faceCount + 1) { null }, Rgb(30, 32, 36), 1.5)
        val frame = ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKDROP, null), emptyList())
        val image = ReadbackImage().pictureOf(frame)
        File(picture).writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "no PNG encoder" }.bytes)
        val pixels = Bitmap.makeFromImage(image)
        val background = (0xFF shl 24) or (BACKDROP.red shl 16) or (BACKDROP.green shl 8) or BACKDROP.blue
        val looked = (0 until HEIGHT step STEP).flatMap { y -> (0 until WIDTH step STEP).map { x -> pixels.getColor(x, y) } }
        val model = looked.count { it != background }.toDouble() / looked.size
        check(model >= COVERED) { "the GPU drew ${"%.1f".format(model * 100)}% of the frame, under ${COVERED * 100}%" }
        println("GPU check: the model covers ${"%.1f".format(model * 100)}% of a ${WIDTH}x$HEIGHT frame drawn on the GPU")
        0
    } catch (failed: IllegalStateException) {
        System.err.println("GPU check failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: java.io.IOException) {
        System.err.println("GPU check failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: LinkageError) {
        System.err.println("GPU check failed: ${failed.message ?: failed::class.simpleName}")
        1
    }
    exitProcess(code)
}
