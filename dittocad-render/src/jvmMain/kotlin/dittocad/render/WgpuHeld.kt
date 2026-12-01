package dittocad.render

import de.fabmax.kool.pipeline.backend.wgpu.WgpuReport

/** The objects wgpu holds now, by kind, as wgpu counts them; empty where it can't say. */
fun wgpuHeld(): Map<String, Long> = WgpuReport.held()

/** [wgpuHeld] in words, or null where wgpu can't say. */
fun wgpuHeldSaid(): String? = wgpuHeld().takeIf { it.isNotEmpty() }?.entries?.joinToString { (kind, count) -> "$count $kind" }

/**
 * The GPU memory wgpu holds itself, in words: each memory type it allocated in, the CPU's (host-visible, in the
 * process's own memory) or the GPU's, and the command encoders it made; where wgpu can't say, why.
 */
fun wgpuMemorySaid(): String = WgpuReport.memory()?.let { memory ->
    memory.types.joinToString(postfix = "; ${memory.encoders} command encoders made") { type ->
        val where = listOfNotNull("the GPU's".takeIf { type.deviceLocal }, "the CPU's".takeIf { type.hostVisible }).joinToString(" and ")
        "${type.bytes shr MB_SHIFT} MB in ${type.allocations} allocations of type ${type.index} ($where), " +
            "${type.used shr MB_SHIFT} MB of it in buffers and textures"
    }
} ?: "not told: ${WgpuReport.memoryUntold()}"

private const val MB_SHIFT = 20

/** How the wgpu library differs from the one kool reads, or null where it is that one (or there is no Vulkan backend). */
fun wgpuLibraryDiffers(): String? = WgpuReport.libraryDiffers()
