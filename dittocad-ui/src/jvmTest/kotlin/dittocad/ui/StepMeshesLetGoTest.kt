package dittocad.ui

import dittocad.kernel.mesh.BodyMesh
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The meshes of a drag's steps are let go once later steps stand for them, though nothing was picked meanwhile: each
 * step's picking found the faces of the step before's mesh among those it may keep, and held that mesh till a ray came,
 * so every step's mesh before it was held, and the GPU's packs of them with it (the RC buggy's chamfer, the packs kept
 * from 130 MB to 515 MB and kept so at rest, 2026-11-27). So are they where each step's snap trees were made: each kept the
 * trees before it, as a run made last never let them go, and so every step's scene (the RC buggy's chamfer, 2026-11-27).
 */
class StepMeshesLetGoTest {
    @Test
    fun aChamferDraggedWithNothingPickedHoldsNoMeshOfTheStepsBefore() {
        // The picking made for each step's scene, as the viewport makes it, and no ray sent.
        val held = heldAfterDrag { session -> session.view.picks.pickingOf(session.view.shown) }
        assertTrue(held <= KEPT, "$held of the $STEPS steps' meshes held after the drag, over $KEPT")
    }

    @Test
    fun aChamferDraggedWithEachStepsSnapsMadeHoldsNoMeshOfTheStepsBefore() {
        // Each step's snap trees made, as the viewport makes them off the window's thread as the scene arrives.
        val held = heldAfterDrag { session -> session.view.picks.snapsOf(session.view.shown).warm { true } }
        assertTrue(held <= KEPT, "$held of the $STEPS steps' meshes held after the drag, over $KEPT")
    }

    @Test
    fun aChamferDraggedWithEachStepsMadeFacesAskedHoldsNoMeshOfTheStepsBefore() {
        // Each step's faces by their makers asked, as sizes, highlights and handles ask of the scene shown.
        val held = heldAfterDrag { session -> MadeFaces.of(session.view.shown) }
        assertTrue(held <= KEPT, "$held of the $STEPS steps' meshes held after the drag, over $KEPT")
    }

    // How many of the meshes of a chamfer's drag steps are held once it ends, with [each] done for each step's scene.
    private fun heldAfterDrag(each: (Session) -> Unit): Int {
        val blocks = (1..PARTS).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i * APART, 0.0, 0.0)) }
        val document = Document(parts = blocks, nextPart = PARTS + 1, places = places)
        val engineRuns = Executors.newSingleThreadExecutor()
        // The work beside and behind the engine, as placing a result for where the view stands, waited for as the engine's
        // is: work still queued there holds the step it was asked for, and its meshes, till it runs.
        val aside = Pending()
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val threads = EngineThread(deliver = { handed.add(it) }, engine = engineRuns, besides = aside, behind = aside, opening = aside)
        val session = Session(document, "blocks", null, threads)
        val settle = {
            while (session.evaluating || handed.isNotEmpty() || aside.busy) handed.poll()?.invoke() ?: Thread.sleep(1)
        }
        settle()
        session.view.enterPart(blocks.first().id)
        settle()
        val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        settle()
        val meshes = ArrayList<WeakReference<BodyMesh>>()
        session.beginGesture()
        repeat(STEPS) { step ->
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let {
                    feature.copy(definition = it.copy(size = "%.2f mm".format(SMALLEST + STEP * step)))
                }
                    ?: feature
            }
            settle()
            each(session)
            session.scene.own.forEach { meshes += WeakReference(it.mesh) }
        }
        session.endGesture()
        settle()
        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        val held = meshes.count { it.get() != null }
        threads.close()
        aside.shutdown()
        return held
    }

    /** A thread of its own that says whether any work given it is still to run or running. */
    private class Pending : Executor {
        private val runs = Executors.newSingleThreadExecutor()
        private val waiting = AtomicInteger()

        val busy: Boolean get() = waiting.get() > 0

        override fun execute(command: Runnable) {
            waiting.incrementAndGet()
            runs.execute {
                try {
                    command.run()
                } finally {
                    waiting.decrementAndGet()
                }
            }
        }

        fun shutdown() = runs.shutdown()
    }

    private companion object {
        const val PARTS = 3
        const val APART = 30.0
        const val STEPS = 30
        const val SMALLEST = 0.3
        const val STEP = 0.05
        const val COLLECTIONS = 3

        // The last step's mesh, drawn, and the one before it, which the picking drawn keeps for its faces.
        const val KEPT = 2
    }
}
