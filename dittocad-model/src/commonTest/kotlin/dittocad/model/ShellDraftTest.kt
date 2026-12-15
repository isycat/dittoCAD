package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Shells and drafts as features: a body hollowed or its walls tilted, after what made them, blends rounding first. */
class ShellDraftTest {
    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volumeOf(evaluation: Evaluation, feature: FeatureId) =
        MassProperties.of(evaluation.solids.getValue(BodyId(feature.value))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** A 40 × 30 × 20 block. */
    private fun block(): Pair<Part, FeatureId> =
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))

    @Test
    fun aBlockShelledOpenAtItsTopKeepsWallsOfTheThickness() {
        val (part, block) = block()
        val (shelled, _) = part.adding("shell", ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top"))))
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0, volumeOf(evaluate(shelled), block), "walls of 2 mm, open at the top")
        val (closed, _) = part.adding("shell", ShellFeature("2 mm", bodies = listOf(BodyId(block.value))))
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 16.0, volumeOf(evaluate(closed), block), "closed all round")
    }

    @Test
    fun aBlendMadeAfterAShellRoundsTheHollowedBody() {
        // The blend acts on what its maker was looking at, the hollowed box, so the cavity corners stay square (367).
        val (part, block) = block()
        val (shelled, _) = part.adding("shell", ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top"))))
        val (rounded, _) = shelled.adding("round", BlendFeature(upright(block), "1.5 mm", BlendShape.CHAMFER))
        assertNear(
            40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0 - 4 * (1.5 * 1.5 / 2) * 20.0,
            volumeOf(evaluate(rounded), block),
            "the hollowed box chamfered outside",
        )
    }

    @Test
    fun aBlendMovedBeforeTheShellByPriorityHasTheWallsFollowItsRounding() {
        val (part, block) = block()
        val (shelled, _) = part.adding("shell", ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top"))), priority = 1)
        // Made after the shell it would take the last place, after it (report 374): the lower priority is given.
        val (rounded, _) = shelled.adding("round", BlendFeature(upright(block), "5 mm"), priority = 0)
        val area = { w: Double, l: Double, r: Double -> w * l - (4 - PI) * r * r }
        assertNear(
            area(40.0, 30.0, 5.0) * 20.0 - area(36.0, 26.0, 3.0) * 18.0,
            volumeOf(evaluate(rounded), block),
            "the walls round the rounded corners",
        )
    }

    private fun upright(block: FeatureId) = (0..3).map {
        EdgeReference(FaceReference("${block.value}.side$it"), FaceReference("${block.value}.side${(it + 1) % 4}"))
    }

    /**
     * Report 347: a sketch extruded, its upright edges filleted 2 mm, then shelled 3 mm, whole or open at a face, was
     * refused ("an offset that closes a curved face up ... is not built yet"). The fillets close up inside the hollow,
     * whose corners are sharp: the block's own hollow under the rounded outside. The same at 3 mm, where they just close.
     */
    @Test
    fun aShellThickerThanAFilletsRadiusHasAHollowWithSharpCorners() {
        val (part, block) = block()
        val upright = (0..3).map {
            EdgeReference(FaceReference("${block.value}.side$it"), FaceReference("${block.value}.side${(it + 1) % 4}"))
        }
        listOf(2.0, 3.0).forEach { radius ->
            val (rounded, _) = part.adding("round", BlendFeature(upright, "$radius mm"))
            val outside = (40.0 * 30.0 - (4 - PI) * radius * radius) * 20.0
            val (whole, _) = rounded.adding("shell", ShellFeature("3 mm", bodies = listOf(BodyId(block.value))))
            assertNear(outside - 34.0 * 24.0 * 14.0, volumeOf(evaluate(whole), block), "rounded $radius, shelled whole")
            val (open, _) = rounded.adding("shell", ShellFeature("3 mm", open = listOf(FaceReference("${block.value}.top"))))
            assertNear(outside - 34.0 * 24.0 * 17.0, volumeOf(evaluate(open), block), "rounded $radius, open at the top")
        }
    }

    /** A shell's walls go inward or outward as it says; outward the block is their hollow. Both, or neither, is refused. */
    @Test
    fun aBlockShelledOutwardIsTheHollowOfItsWallsAndReadsBackAsWritten() {
        val (part, block) = block()
        val top = listOf(FaceReference("${block.value}.top"))
        val (grown, _) = part.adding("shell", ShellFeature("1 mm", top, inward = false, outward = true))
        assertNear(42.0 * 32.0 * 21.0 - 40.0 * 30.0 * 20.0, volumeOf(evaluate(grown), block), "walls grown round a block, open at the top")
        assertEquals(grown, DocumentFormat.decode(DocumentFormat.encode(Document.of(grown))).parts.single())
        listOf(true to true, false to false).forEach { (inward, outward) ->
            val (refused, shell) = part.adding("shell", ShellFeature("1 mm", top, inward = inward, outward = outward))
            assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(refused).outcomes[shell], "inward $inward, outward $outward")
        }
    }

    @Test
    fun aBlocksSidesDraftedNarrowItUpwards() {
        val (part, block) = block()
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val (drafted, _) = part.adding("draft", DraftFeature(sides, "5 deg", SketchPlane.XY))
        val t = tan(5 * PI / 180)
        val slice = { z: Double -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        // Simpson's rule, exact for a quadratic.
        assertNear(20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0)), volumeOf(evaluate(drafted), block), "narrowing upwards")
        val (flipped, _) = part.adding(
            "draft",
            DraftFeature(sides, "5 deg", SketchPlane.XY, listOf("0 mm", "0 mm", "20 mm"), flipped = true),
        )
        assertNear(20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0)), volumeOf(evaluate(flipped), block), "pulled down from the top")
    }

    /** A draft that names a flat face of its solid takes that face's plane as neutral plane and pulls along its outward normal. */
    @Test
    fun aDraftAboutAFlatFaceOfItsSolidPullsAlongThatFacesNormal() {
        val (part, block) = block()
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val t = tan(5 * PI / 180)
        // About the top the sides keep their place there and the block widens below it; about the bottom, above it.
        val slice = { z: Double -> (40 + 2 * z * t) * (30 + 2 * z * t) }
        val widened = 20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0))
        listOf("top", "bottom").forEach { face ->
            val (drafted, _) = part.adding("draft", DraftFeature(sides, "5 deg", neutral = FaceReference("${block.value}.$face")))
            assertNear(widened, volumeOf(evaluate(drafted), block), "widening away from the $face")
            assertEquals(
                drafted,
                DocumentFormat.decode(DocumentFormat.encode(Document.of(drafted))).parts.single(),
                "reads back as written",
            )
        }
        val (round, draft) = part.adding("draft", DraftFeature(sides, "5 deg", neutral = FaceReference("${block.value}.side0")))
        val refused = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(round).outcomes[draft]).problem
        assertTrue("crosses it nowhere" in refused.message, refused.message)
    }

    @Test
    fun aShellOrDraftOfNothingThereIsAProblemAndBothReadBackAsWritten() {
        val (part, block) = block()
        val (nothing, shell) = part.adding("shell", ShellFeature("2 mm", open = listOf(FaceReference("F9.top"))))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(nothing).outcomes[shell]).problem
        assertTrue("none of the faces it opens is there" in problem.message, problem.message)
        val (missing, draft) = part.adding("draft", DraftFeature(listOf(FaceReference("F9.side0"))))
        val drafting = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(missing).outcomes[draft]).problem
        assertTrue("none of the faces it drafts is there" in drafting.message, drafting.message)
        val (written, _) = part.adding("shell", ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top"))))
            .first.adding(
                "draft",
                DraftFeature(listOf(FaceReference("${block.value}.side0")), "2 deg", SketchPlane.XZ, flipped = true),
            )
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single(), "reads back as written")
    }
}
