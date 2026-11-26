package dittocad.render

import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.ModelFrame
import dittocad.viewport.Scene
import java.util.concurrent.Executor

/**
 * Has the frames' thread join no big batch itself: where a frame's scene would join more than [most] corners and lines
 * into batches on it, they are joined on [workers] ([KeptPacks.prepareRun]) and the scene shown last stands in, seen as
 * the frame asks, till they are; then [ready] is called, for the frame asked for last to be shown again. Asked on the
 * frames' thread as each frame is shown, of what the view holds then, so it is never wrong about what a scene joins:
 * the RC buggy's first turn had model frames of 538-668 ms joining its parts' meshes on that thread (2026-11-26).
 * A small join, as an edit step's, is done there, at once.
 */
internal class JoinsAside(
    private val packs: KeptPacks,
    private val workers: Executor,
    private val most: Long,
    private val ready: () -> Unit,
) {
    /** The frame shown last as it was asked for. On the frames' thread alone. */
    private var shown: ModelFrame? = null

    /** Whether a run is being joined on the workers. */
    @Volatile private var joining = false

    /** A scene whose join failed on the workers: the frames' thread joins it itself. */
    @Volatile private var failed: Scene? = null

    /** An empty scene standing in for one shown anew while it is joined. */
    private val nothing = Scene(emptyList())

    /** How many frames stood in for one whose batches were being joined, and how many runs were joined aside. */
    @Volatile var stoodIn = 0
        private set

    @Volatile var joinedAside = 0
        private set

    /** The frame to show for [frame], on the frames' thread: itself, or one standing in while [toJoin] of it is joined. */
    fun pass(frame: ModelFrame, toJoin: (Scene) -> List<BodyMesh>): ModelFrame {
        val last = shown
        if (!waitsFor(frame.scene, last, toJoin)) return frame.also { shown = it }
        stoodIn++
        return if (last != null && last.owner === frame.owner) last.seenAs(frame) else frame.withScene(nothing)
    }

    /** Whether [scene] waits for its join aside: started here where none is running, unless the workers refuse it. */
    private fun waitsFor(scene: Scene, last: ModelFrame?, toJoin: (Scene) -> List<BodyMesh>): Boolean {
        if ((last != null && last.scene === scene) || failed === scene) return false
        val meshes = toJoin(scene)
        if (meshes.isEmpty() || packs.weightOf(meshes) <= most) return false
        return joining || join(scene, meshes)
    }

    /** Joins [meshes] on the workers, then calls [ready]; false where the workers would not take it. */
    private fun join(scene: Scene, meshes: List<BodyMesh>): Boolean {
        joining = true
        return runCatching {
            workers.execute {
                var whole = false
                try {
                    packs.prepareRun(meshes)
                    joinedAside++
                    whole = true
                } finally {
                    if (!whole) failed = scene
                    joining = false
                    ready()
                }
            }
        }.isSuccess.also { if (!it) joining = false }
    }
}
