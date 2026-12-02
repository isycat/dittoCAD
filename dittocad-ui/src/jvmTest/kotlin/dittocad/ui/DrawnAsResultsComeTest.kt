package dittocad.ui

import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * A step of a chamfer's drag draws the model anew once its result comes, not as the step is asked for: the document
 * made anew with the step lists the same parts, and what is drawn of them is as it was till the engine has the step.
 * Each step of a drag on 558 parts drew everything twice, once for the step and once for its result (2026-11-24).
 */
class DrawnAsResultsComeTest {
    @Test
    fun aStepOfAnEditIsDrawnOnceItsResultComes() {
        val blocks = (1..3).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i", assembly = AssemblyId("A1"))
        }
        val assemblies = listOf(Assembly(AssemblyId("A1"), "Assembly 1", null, place = 1))
        val places = blocks.mapIndexed { i, part -> PartPlace(part.id, listOf(i * 30.0, 0.0, 0.0)) }
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(
            Document(parts = blocks, nextPart = 4, assemblies = assemblies, nextAssembly = 2, places = places),
            "blocks",
            null,
            engines,
        )
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1) }
        settle()
        session.view.enterPart(blocks.first().id)
        settle()
        val shown = session.view.shown.bodies.first { session.view.drawing.partOf(it.id) == blocks.first().id }
        session.view.select(FaceKey(shown.id, shown.body.faces.first()))
        val chamfer = checkNotNull(session.chamferPickedEdge("0.5 mm"))
        settle()
        session.beginGesture()
        listOf("0.6 mm", "0.7 mm", "0.8 mm").forEach { size ->
            val drawn = session.view.drawing
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = size)) } ?: feature
            }
            assertSame(drawn, session.view.drawing, "the step asked for, $size: drawn as it was")
            settle()
            assertNotSame(drawn, session.view.drawing, "its result come: drawn anew")
        }
        session.endGesture()
        engines.close()
    }
}
