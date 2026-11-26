package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A STEP file opens with its fillets as Fillet rows already, read with the file, and then changes only as its user
 * changes it: nothing waits behind the engine to add or take away rows, and nothing is evaluated again while it rests.
 * Deleting a fillet row deletes the fillet: the solid is sharp there.
 */
class OpenedFileAtRestTest {
    private val rounded = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .adding("round", BlendFeature((0..3).map { EdgeReference(FaceReference("F1.side$it"), FaceReference("F1.top")) }, "3 mm")).first

    private fun read(): Document {
        val body = Evaluator().evaluate(rounded).bodies.values.single()
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        return StepDocuments.read(step, "block.step", asDocument = false).document
    }

    /** Evaluations that keep what is asked behind the engine, for the test to see, and run what is asked aside at once. */
    private class Held : Evaluations by EvaluateNow {
        val behind = ArrayDeque<() -> Unit>()

        override val hasBesides: Boolean get() = true

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            behind.addLast { done(work()) }
        }
    }

    @Test
    fun anOpenedFileHasItsFilletsAsRowsAndDoesNothingAtRest() {
        val held = Held()
        val document = read()
        val session = Session(document, "block", evaluations = held)
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        val computed = session.featuresComputed
        // At rest: nothing waits to change the document, and running whatever waits changes nothing and computes nothing.
        while (held.behind.isNotEmpty()) held.behind.removeFirst()()
        assertEquals(document, session.document)
        assertEquals(computed, session.featuresComputed, "nothing evaluated at rest")
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
    }

    @Test
    fun deletingAFilesFilletRowLeavesTheSolidSharp() {
        val session = Session(read(), "block")
        val fillet = session.part.features.single { it.definition is BlendFeature }.id
        session.deleteAsking(setOf(fillet))
        assertEquals(listOf("block"), session.part.features.map { it.name })
        val body = session.evaluation.bodies.values.single()
        assertTrue(body.faces.none { it.surface is Cylinder }, "no round left on the solid")
        assertTrue(abs(body.properties.volume - 40.0 * 30.0 * 20.0) < 1e-3, "volume ${body.properties.volume}")
    }
}
