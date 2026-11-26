package dittocad.render

import de.fabmax.kool.pipeline.backend.stats.BackendStats

/** What the GPU holds for the app's views, as kool counts what it has made and not yet released: bytes of buffers and of textures. */
data class GpuHeld(val buffers: Long, val textures: Long) {
    companion object {
        /** As kool counts it now; read from any thread, each total as last written by the frames' thread. */
        fun now(): GpuHeld = GpuHeld(BackendStats.totalBufferSize, BackendStats.totalTextureSize)
    }
}
