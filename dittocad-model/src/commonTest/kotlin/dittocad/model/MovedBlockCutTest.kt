package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A block moved by its own location stands where it is moved before what follows acts: a cutter left where it was cuts
 * it only where they still meet (regression case 662).
 */
class MovedBlockCutTest {
    private val block = FeatureId("F1")

    /** A 60 x 40 x 20 block and a cylinder r = 8 cut down through it at its right edge. */
    private fun part(): Part {
        var part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
        part = part.adding(
            "cut",
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "-30 mm",
                origin = listOf("60 mm", "20 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        return part
    }

    private fun movedTo(part: Part, x: String, moved: FeatureId = block) =
        part.copy(features = part.features.map { if (it.id == moved) it.copy(location = listOf(x, "0 mm", "0 mm")) else it })

    private fun volume(part: Part): Double = Evaluator().evaluate(part).let { evaluation ->
        assertTrue(evaluation.problems.isEmpty(), "problems: ${evaluation.problems}")
        evaluation.solids.values.sumOf { MassProperties.of(it).volume }
    }

    private fun assertNear(expected: Double, actual: Double) = assertTrue(abs(expected - actual) < 1e-3, "expected $expected, was $actual")

    @Test
    fun theCutIsWhereItsCutterIs() {
        val whole = 60.0 * 40 * 20
        val half = PI * 8 * 8 * 20 / 2
        assertNear(whole - half, volume(part()))
        // Moved 100 mm left, the block no longer meets the cutter: nothing is cut from it.
        assertNear(whole, volume(movedTo(part(), "-100 mm")))
        // Moved 30 mm left, the cutter meets it nowhere either: the hole stood at its right edge, now 30 mm past it.
        assertNear(whole, volume(movedTo(part(), "-30 mm")))
        // Moved 30 mm right, the cutter goes through it whole, 30 mm in from its left edge.
        assertNear(whole - 2 * half, volume(movedTo(part(), "30 mm")))
    }

    @Test
    fun aCutMovedCutsWhereItIsMoved() {
        val whole = 60.0 * 40 * 20
        val half = PI * 8 * 8 * 20 / 2
        // Moved 30 mm right, the cutter is clear of the block: nothing is cut.
        assertNear(whole, volume(movedTo(part(), "30 mm", FeatureId("F2"))))
        // Moved 20 mm left, it goes through the block whole.
        assertNear(whole - 2 * half, volume(movedTo(part(), "-20 mm", FeatureId("F2"))))
    }
}
