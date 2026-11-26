package dittocad.render

import de.fabmax.kool.pipeline.backend.wgpu.WgpuReport

/** The objects wgpu holds now, by kind, as wgpu counts them; empty where it can't say. */
fun wgpuHeld(): Map<String, Long> = WgpuReport.held()

/** [wgpuHeld] in words, or null where wgpu can't say. */
fun wgpuHeldSaid(): String? = wgpuHeld().takeIf { it.isNotEmpty() }?.entries?.joinToString { (kind, count) -> "$count $kind" }
