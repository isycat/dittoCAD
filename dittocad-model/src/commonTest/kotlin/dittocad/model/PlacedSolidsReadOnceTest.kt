package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.ImportedFeature
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.RawPlacing
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file's solid placed in many parts is read through the one solid: evaluating every part moves none of its surfaces
 * and curves, however many placements there are, and each part still holds the file's fillet and chamfer as its rows,
 * at the file's sizes.
 */
@OptIn(RawPlacing::class)
class PlacedSolidsReadOnceTest {
    private val step: String = run {
        val block = Solids.box(Vec3(10.0, 8.0, 6.0), "b", Frame.WORLD).orThrow()
        val top = block.edges.first { abs(it.midpoint.z - 6.0) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(top), 1.0, "round").orThrow()
        val bottom = rounded.edges.first { abs(it.midpoint.z) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        StepExport.write("block", listOf(StepSolid("block", Blends.chamfer(rounded, listOf(bottom), 0.5, "bevel").orThrow())), "")
    }

    /** A document of [placements] parts, each the file's solid placed in it, turned about a tilted axis and moved. */
    private fun placed(placements: Int): Document {
        val read = StepDocuments.read(step, "block.step", asDocument = false).document
        val part = read.parts.single()
        val parts = (0 until placements).map { i ->
            val by = Transform.translation(Vec3(30.0 * i, 5.0, -2.0)) after
                Transform.rotation(Vec3(1.0, 2.0, 3.0).normalized(), 0.4 * (i + 1))
            part.copy(
                id = PartId("P${i + 1}"),
                name = "block ${i + 1}",
                features = part.features.map { feature ->
                    (feature.definition as? ImportedFeature)?.let { feature.copy(definition = it.copy(placing = by.numbers())) } ?: feature
                },
            )
        }
        return read.copy(parts = parts)
    }

    private fun movedEvaluating(placements: Int): Long {
        val document = placed(placements)
        val evaluator = Evaluator()
        evaluator.readAhead(document)
        val before = MovedCopies.moved
        val (bodiesBefore, laidOut) = MovedCopies.bodies to LaidOut.count
        val volumes = document.parts.map { part ->
            val evaluated = evaluator.evaluate(document, part.id)
            assertTrue(evaluated.problems.isEmpty(), "${evaluated.problems}")
            assertEquals(2, part.features.count { it.definition is BlendFeature }, "the file's fillet and chamfer are rows")
            evaluated.bodies.values.single()
        }
        val moved = MovedCopies.moved - before
        assertEquals(0L, LaidOut.count - laidOut, "volumes laid out evaluating $placements placements")
        assertEquals(0L, MovedCopies.bodies - bodiesBefore, "bodies laid out evaluating $placements placements")
        assertEquals(1, volumes.map { it.solidRead() }.distinct().size, "every part's volume stands as the one solid read")
        assertTrue(volumes.all { it.own != null }, "each part's volume is carried into its part")
        val bodies = volumes.map { it.laidOut() }
        assertEquals(1, bodies.map { it.motion?.source }.distinct().size, "every part's volume is the one solid placed")
        assertTrue(bodies.none { it.motion?.transform == Transform.IDENTITY }, "each solid is placed in its part")
        return moved
    }

    @Test
    fun placedPartsMoveNoSurfaceOrCurve() {
        assertEquals(0L, movedEvaluating(PLACEMENTS), "surfaces and curves moved for $PLACEMENTS placements")
        assertEquals(0L, movedEvaluating(2 * PLACEMENTS), "surfaces and curves moved for ${2 * PLACEMENTS} placements")
    }

    private companion object {
        const val PLACEMENTS = 4
    }
}
