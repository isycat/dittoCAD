package dittocad.desktop

import dittocad.render.Offscreen
import dittocad.render.ReadbackImage
import dittocad.ui.ModelDrawing
import javax.swing.JOptionPane
import kotlin.system.exitProcess

/**
 * The GPU's drawing of the model, off-screen on WebGPU and off the window's thread, read back into the window
 * (`--gpu-readback`; without it the GPU presents on the window's own surface, [surfaceDrawing]). Where
 * this machine cannot start WebGPU, a dialog names the cause and the app ends: the desktop app draws the model only on
 * the GPU.
 */
fun gpuDrawing(): ModelDrawing = try {
    Offscreen.start()
    ReadbackImage().let { image -> ModelDrawing(image::drawMade) }
} catch (failed: IllegalStateException) {
    noGpu(failed)
} catch (failed: LinkageError) {
    noGpu(failed)
}

private fun noGpu(cause: Throwable): Nothing {
    val reason = "dittoCAD draws the model with WebGPU, which could not start on this machine: ${cause.message ?: cause::class.simpleName}"
    System.err.println(reason)
    JOptionPane.showMessageDialog(null, reason, "dittoCAD cannot start", JOptionPane.ERROR_MESSAGE)
    exitProcess(1)
}
