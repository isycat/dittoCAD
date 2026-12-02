package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the views hold in memory for the GPU is told by what holds it, and a drawn model holds no copy of any mesh: its
 * batches' corners, indices and lines are on the GPU alone, the runs they were uploaded from let go, and a batch made of
 * others is copied there, from theirs. Every mesh's pack was kept as long as its mesh was, so batches could be made
 * again from it: the RC buggy held 134 MB of them at rest.
 */
class HeldGeometryTest {
    private fun body(index: Int, height: Double = 40.0): SceneBody {
        val solid = Solids.cylinder(12.0, height, "part $index", Frame(Vec3(index * 70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private val bodies = (0 until BODIES).map { body(it) }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })

    private fun frame(scene: Scene) = ModelFrame(
        scene,
        emptyList(),
        Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(camera, 320, 200),
        Backdrop(BACKGROUND, null),
        emptyList(),
    )

    /** Bytes the view told apart as [heldAs] holds in memory for its batches' faces and lines. */
    private fun batchBytes(heldAs: String) = HeldGeometry.held().filterKeys { key ->
        key.startsWith("$heldAs batch faces") || key == "$heldAs batch edges instances"
    }.values.sum()

    @Test
    fun aDrawnModelsBatchLetsItsCornersGoOnceTheGpuHoldsThem() {
        // Told apart from the views other tests left in this process, which may not be collected yet.
        val view = OffscreenView(heldAs = HELD_AS)
        val frame = frame(Scene(bodies))
        view.drawOnly(frame)
        val corners = bodies.sumOf { body -> body.mesh.faces.sumOf { it.positions.size.toLong() } }
        val held = HeldGeometry.held()
        println("held: $held")
        assertTrue(held.isNotEmpty(), "what the view holds is told: $held")
        val batch = held["$HELD_AS batch faces"] ?: 0L
        // Under a byte a corner, against the 32 bytes a corner (and its indices) took while held.
        assertTrue(batch < corners, "the batch holds $batch bytes in memory for its $corners corners")
        view.drawOnly(frame)
    }

    /**
     * Opened, then edited until the batches are made into one: no step holds a copy of any mesh, in a run waiting or in
     * a batch, and each step works out only its own new mesh.
     */
    @Test
    fun noMeshIsHeldTwiceAtRestOrAfterTheBatchesAreMadeIntoOne() {
        val packs = RunsAhead(kept = 2)
        val view = OffscreenView(packs = packs, heldAs = COPIES_AS)
        var scene = bodies
        thread(name = "made ahead") { packs.prepareRun(meshesDrawnFor(Scene(scene))) }.join()
        view.drawOnly(frame(Scene(scene)))
        fun heldNow(step: Int) {
            assertEquals(emptyList(), packs.held(), "step $step: no run waits once its batch has it")
            val bytes = batchBytes(COPIES_AS)
            // A batch's list of corners keeps room for one corner and one index, whatever it draws, and its first slot.
            assertTrue(bytes <= view.batchCount * EMPTY_LIST_BYTES, "step $step: the batches hold $bytes bytes in memory")
        }
        heldNow(0)
        for (step in 1..EDITS) {
            scene = scene.toMutableList().also { it[step] = body(step, height = 55.0) }
            val edited = Scene(scene)
            thread(name = "made ahead") { packs.prepareRun(view.toJoin(edited)) }.join()
            view.drawOnly(frame(edited))
            heldNow(step)
        }
        assertTrue(view.bodiesCopied > 0, "the batches were made into one on the GPU")
        assertEquals(0, packs.joinedOnUse, "every run was made ahead, one for each step's own mesh")
    }

    private companion object {
        const val HELD_AS = "held test"
        const val COPIES_AS = "copies test"
        const val BODIES = 12

        /** Edits of as many bodies, each kept shown in its own batch: more batches than a view keeps before it makes them into one. */
        const val EDITS = 11

        /** The bytes a batch's lists keep while the GPU holds its corners: one corner, one index and its first slot. */
        val EMPTY_LIST_BYTES = FaceCorner.structSize + Int.SIZE_BYTES + BatchInstance.structSize
    }
}
