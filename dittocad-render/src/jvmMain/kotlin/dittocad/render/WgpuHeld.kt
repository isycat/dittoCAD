package dittocad.render

import de.fabmax.kool.pipeline.backend.wgpu.WgpuReport

/** The objects wgpu holds now, by kind, as wgpu counts them; empty where it can't say. */
fun wgpuHeld(): Map<String, Long> = WgpuReport.held()

/** [wgpuHeld] in words, or null where wgpu can't say. */
fun wgpuHeldSaid(): String? = wgpuHeld().takeIf { it.isNotEmpty() }?.entries?.joinToString { (kind, count) -> "$count $kind" }

/**
 * The GPU memory wgpu holds itself, in words: each memory type it allocated in, the CPU's (host-visible, in the
 * process's own memory) or the GPU's, and the command encoders it made; null where wgpu can't say.
 */
fun wgpuMemorySaid(): String? = WgpuReport.memory()?.let { memory ->
    memory.types.joinToString(postfix = "; ${memory.encoders} command encoders made") { type ->
        val where = listOfNotNull("the GPU's".takeIf { type.deviceLocal }, "the CPU's".takeIf { type.hostVisible }).joinToString(" and ")
        "${type.bytes shr MB_SHIFT} MB in ${type.allocations} allocations of type ${type.index} ($where)"
    }
}

private const val MB_SHIFT = 20
