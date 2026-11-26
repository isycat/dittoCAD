package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Opening a file reads each of its solids once: its fillets are rows as it is read, and the solids read for that are
 * the ones the document is then evaluated from, never read again (Wabeco opened at 1400 ms where it opened at 800 ms
 * while the rows were found after it opened).
 */
class OpenReadsOnceTest {
    private val step = StepExport.write(
        "blocks",
        (0 until SOLIDS).map { i ->
            val block = Solids.box(Vec3(10.0, 8.0, 6.0), "b$i", Frame.WORLD.copy(origin = Vec3(20.0 * i, 0.0, 0.0))).orThrow()
            val edge = block.edges.first { abs(it.midpoint.z - 6.0) < 1e-9 }
            StepSolid("b$i", Blends.fillet(block, listOf(edge), 1.0, "round").orThrow())
        },
        "",
    )

    @Test
    fun eachSolidIsReadOnceAsTheFileOpens() {
        val opened = StepDocuments.read(step, "blocks.step", asDocument = false)
        val read = checkNotNull(opened.solids)
        val part = opened.document.parts.single()
        assertEquals(SOLIDS, part.features.count { it.definition is BlendFeature }, "each solid's round is a row")
        assertEquals(SOLIDS, read.filesRead, "each solid's file read once as the file is read")
        val evaluator = Evaluator()
        read.lendFiles(evaluator, opened.document)
        val evaluated = evaluator.evaluate(part)
        assertEquals(SOLIDS, evaluated.bodies.size)
        assertEquals(0, evaluator.filesRead, "evaluating the document opened reads no file again")
        assertTrue(evaluated.problems.isEmpty(), "${evaluated.problems}")
    }

    private companion object {
        const val SOLIDS = 3
    }
}
