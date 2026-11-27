package dittocad.render

import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.ModelFrame
import dittocad.viewport.Scene
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Has the frames' thread draw only scenes whose bodies' packs are made: a frame of a scene with meshes not packed yet
 * has them packed on [workers], a share each, and meanwhile stands in for itself with the scene last ready seen as the
 * frame asks (its camera, size, backdrop, handle and smoothing), or with nothing of a view shown anew; [ready] is called
 * once they are packed, and joined into the run of a batch, for the frame asked for last to be shown again. As the window shows the last result while the
 * engine makes the next, it shows the last result while the next one's meshes are made ready for the GPU.
 */
internal class ReadyFrames(
    private val packs: KeptPacks,
    private val workers: Executor,
    private val shares: Int,
    private val ready: () -> Unit,
) {
    /** The frame last let through as it was asked for: its scene's packs all made. Guarded by this. */
    private var last: ModelFrame? = null

    /** The scene whose packs are being made. Guarded by this. */
    private var packing: Scene? = null

    /** A scene whose packs could not all be made ahead: the frames' thread makes what is left itself. Guarded by this. */
    private var unpacked: Scene? = null

    /** An empty scene standing in for one shown anew while it is packed. Guarded by this. */
    private val nothing = Scene(emptyList())

    /** How many frames stood in for one whose scene was not ready. */
    @Volatile var stoodIn = 0
        private set

    /** The frame to draw for [frame]: itself where its scene is ready, else one standing in for it. */
    fun pass(frame: ModelFrame): ModelFrame = synchronized(this) {
        val known = last
        if ((known != null && known.scene === frame.scene) || unpacked === frame.scene) return frame.also { last = it }
        if (packing !== frame.scene) {
            val waiting = meshesDrawnFor(frame.scene).filterNot(packs::has)
            if (waiting.isEmpty()) return frame.also { last = it }
            packing = frame.scene
            if (!pack(frame.scene, waiting.distinct())) {
                packing = null
                unpacked = frame.scene
                return frame.also { last = it }
            }
        }
        stoodIn++
        if (known != null && known.owner === frame.owner) known.seenAs(frame) else frame.withScene(nothing)
    }

    /** Has [meshes] packed on the workers, a share each, then [done]; false where the workers would not take them. */
    private fun pack(scene: Scene, meshes: List<BodyMesh>): Boolean = runCatching {
        val parts = minOf(shares, meshes.size)
        val left = AtomicInteger(parts)
        val failed = AtomicBoolean(false)
        for (part in 0 until parts) {
            workers.execute {
                var whole = false
                try {
                    for (index in part until meshes.size step parts) packs.prepare(meshes[index])
                    whole = true
                } finally {
                    if (!whole) failed.set(true)
                    if (left.decrementAndGet() == 0) done(scene, failed.get() || !joined(meshes))
                }
            }
        }
    }.isSuccess

    /**
     * Joins [meshes]' packs into a run for the batch the frames' thread makes of them ([KeptPacks.prepareRun]), on the
     * worker that packed the last of them: the frames' thread takes it whole, and joins none of them itself. Each step
     * of the RC buggy's chamfer edit joined the edited part's batch on that thread (2026-11-27). False where it failed.
     */
    private fun joined(meshes: List<BodyMesh>): Boolean = runCatching { packs.prepareRun(meshes) }.isSuccess

    private fun done(scene: Scene, failed: Boolean) {
        synchronized(this) {
            if (packing === scene) packing = null
            if (failed) unpacked = scene
        }
        ready()
    }
}

/** This frame's scene, sheets, look and hidden layers, seen as [asked] sees its own. */
internal fun ModelFrame.seenAs(asked: ModelFrame) =
    ModelFrame(scene, sheets, look, asked.framing, asked.backdrop, hidden, asked.smoothing, asked.owner, asked.gizmo, asked.bloom)

/** This frame with [scene] in place of its own, and nothing that names its faces. */
internal fun ModelFrame.withScene(scene: Scene) = emptied().let {
    ModelFrame(scene, it.sheets, it.look, it.framing, it.backdrop, it.hidden, it.smoothing, it.owner, gizmo = null, bloom = false)
}
