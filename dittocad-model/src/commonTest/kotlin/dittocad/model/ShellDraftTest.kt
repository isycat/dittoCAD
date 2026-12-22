package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinking
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
    fun aShellWithNoRoomForAHollowAndADraftOfNoAngleLeaveTheBlockAsItIs() {
        val (part, block) = block()
        val top = listOf(FaceReference("${block.value}.top"))
        val (filled, _) = part.adding("shell", ShellFeature("20 mm", open = top))
        assertNear(40.0 * 30.0 * 20.0, volumeOf(evaluate(filled), block), "walls that fill it")
        val sides = listOf(FaceReference("${block.value}.side0"))
        val (upright, _) = part.adding("draft", DraftFeature(sides, "0 deg"))
        assertNear(40.0 * 30.0 * 20.0, volumeOf(evaluate(upright), block), "drafted by nothing")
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
        val (drafted, _) = part.adding("draft", DraftFeature(sides, "5 deg"))
        val t = tan(5 * PI / 180)
        val slice = { z: Double -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        // Simpson's rule, exact for a quadratic.
        assertNear(20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0)), volumeOf(evaluate(drafted), block), "narrowing upwards")
        val (flipped, _) = part.adding(
            "draft",
            DraftFeature(sides, "5 deg", PlaneReference.Principal(SketchPlane.XY, listOf("0 mm", "0 mm", "20 mm")), flipped = true),
        )
        assertNear(20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0)), volumeOf(evaluate(flipped), block), "pulled down from the top")
    }

    /** A draft about a flat face takes that face's plane as neutral plane, pulls along its outward normal and follows the face. */
    @Test
    fun aDraftAboutAFlatFacePullsAlongThatFacesNormalAndFollowsIt() {
        val part = Part().withParameter("height", "20 mm")
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "height")).first
        val block = FeatureId("F1")
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val t = tan(5 * PI / 180)
        // About the top the sides keep their place there and the block widens below it; about the bottom, above it.
        val widened = { height: Double ->
            val slice = { z: Double -> (40 + 2 * z * t) * (30 + 2 * z * t) }
            height / 6 * (slice(0.0) + 4 * slice(height / 2) + slice(height))
        }
        val face = { name: String -> PlaneReference.Face(FaceLink(BodyId(block.value), "${block.value}.$name")) }
        listOf("top", "bottom").forEach { name ->
            val (drafted, draft) = part.adding("draft", DraftFeature(sides, "5 deg", face(name)))
            assertNear(widened(20.0), volumeOf(evaluate(drafted), block), "widening away from the $name")
            assertNear(widened(30.0), volumeOf(evaluate(drafted.withParameter("height", "30 mm")), block), "following the $name")
            assertEquals(
                drafted,
                DocumentFormat.decode(DocumentFormat.encode(Document.of(drafted))).parts.single(),
                "reads back as written",
            )
            val order = Evaluator().evaluate(drafted.updating(draft) { it.copy(priority = -5) }).order
            assertTrue(order.indexOf(draft) > order.indexOf(block), "after the solid whose face it reads: $order")
        }
        val (flipped, _) = part.adding("draft", DraftFeature(sides, "5 deg", face("top"), flipped = true))
        val narrowing = { z: Double -> (40 - 2 * z * t) * (30 - 2 * z * t) }
        assertNear(
            20.0 / 6 * (narrowing(0.0) + 4 * narrowing(10.0) + narrowing(20.0)),
            volumeOf(evaluate(flipped), block),
            "pulled against the top's normal",
        )
        val (along, draft) = part.adding("draft", DraftFeature(sides, "5 deg", face("side0")))
        val refused = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(along).outcomes[draft]).problem
        assertTrue("crosses it nowhere" in refused.message, refused.message)
    }

    /** A draft about a flat face of another solid follows that solid's face. */
    @Test
    fun aDraftAboutAnotherSolidsFlatFaceFollowsThatFace() {
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "level", origin = listOf("100 mm", "0 mm", "0 mm"))
        val (part, block) = block()
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val (drafted, _) = part.withParameter("level", "20 mm").adding("post", post).first
            .adding("draft", DraftFeature(sides, "5 deg", PlaneReference.Face(FaceLink(BodyId("F2"), "F2.top"))))
        val t = tan(5 * PI / 180)
        // The sides keep their place level with the post's top: below it the block is wider, above it narrower.
        val volume = { level: Double ->
            val slice = { z: Double -> (40 + 2 * (level - z) * t) * (30 + 2 * (level - z) * t) }
            20.0 / 6 * (slice(0.0) + 4 * slice(10.0) + slice(20.0))
        }
        assertNear(volume(20.0), volumeOf(evaluate(drafted), block), "about the post's top, level with its own")
        assertNear(volume(8.0), volumeOf(evaluate(drafted.withParameter("level", "8 mm")), block), "following the post's top down")
    }

    /**
     * A draft about a construction plane that slants: the side at x = 40 turns about where it crosses the plane through
     * the origin with normal (0, 0.6, 0.8), so x = 40 - tan(angle) * (0.6 y + 0.8 z) on it, and the volume taken is that
     * over the side's 30 x 20. The draft follows the plane where it is moved.
     */
    @Test
    fun aDraftAboutASlantedConstructionPlanePullsAlongItsNormalAndFollowsIt() {
        val slant = { through: String ->
            ConstructionFeature(
                Datum.ThroughPoints(
                    listOf(listOf("0 mm", "0 mm", through), listOf("10 mm", "0 mm", through), listOf("0 mm", "8 mm", "$through - 6 mm")),
                ),
            )
        }
        val (block, _) = block()
        val (planed, plane) = block.withParameter("lift", "0 mm").adding("plane", slant("lift"))
        val side = evaluate(block).solids.getValue(BodyId("F1")).faces.single { face ->
            (face.surface as? Plane)?.frame?.let { abs(abs(it.z.x) - 1.0) < 1e-9 && abs(it.origin.x - 40.0) < 1e-9 } == true
        }
        val (drafted, draft) = planed.adding(
            "draft",
            DraftFeature(listOf(FaceReference(side.name.value)), "5 deg", PlaneReference.Construction(plane)),
        )
        val t = tan(5 * PI / 180)
        val taken = { lift: Double -> t * 600.0 * (0.6 * 15.0 + 0.8 * (10.0 - lift)) }
        assertNear(24000.0 - taken(0.0), volumeOf(evaluate(drafted), FeatureId("F1")), "about the slanted plane")
        assertNear(
            24000.0 - taken(4.0),
            volumeOf(evaluate(drafted.withParameter("lift", "4 mm")), FeatureId("F1")),
            "following the plane up",
        )
        assertEquals(
            drafted,
            DocumentFormat.decode(DocumentFormat.encode(Document.of(drafted))).parts.single(),
            "reads back as written",
        )
        val order = Evaluator().evaluate(drafted.updating(draft) { it.copy(priority = -5) }).order
        assertTrue(order.indexOf(draft) > order.indexOf(plane), "after the plane it reads: $order")
        val (gone, lost) = block.adding(
            "draft",
            DraftFeature(listOf(FaceReference(side.name.value)), "5 deg", PlaneReference.Construction(FeatureId("F9"))),
        )
        val refused = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(gone).outcomes[lost]).problem
        assertTrue("it drafts about is not there" in refused.message, refused.message)
    }

    /** A draft's plane or face is a link as any other: cut, the draft stays about where it lay; linked again, it follows. */
    @Test
    fun aDraftsNeutralPlaneIsALinkThatUnlinksToWhereItLayAndLinksAgain() {
        val part = Part().withParameter("height", "20 mm")
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "height")).first
            .adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "height")))).first
        val block = FeatureId("F1")
        val sides = (0..3).map { FaceReference("${block.value}.side$it") }
        val t = tan(5 * PI / 180)
        // The sides keeping their place at z = 20, the block as high as it is.
        val volume = { height: Double ->
            val slice = { z: Double -> (40 - 2 * (z - 20) * t) * (30 - 2 * (z - 20) * t) }
            height / 6 * (slice(0.0) + 4 * slice(height / 2) + slice(height))
        }
        listOf(
            Link.Face(FaceLink(BodyId(block.value), "${block.value}.top")) to
                PlaneReference.Face(FaceLink(BodyId(block.value), "${block.value}.top")),
            Link.Plane(FeatureId("F2")) to PlaneReference.Construction(FeatureId("F2")),
        ).forEach { (link, plane) ->
            val (drafted, draft) = part.adding("draft", DraftFeature(sides, "5 deg", plane))
            assertEquals(listOf<Link>(link), drafted.linksOf(draft))
            val unlinked = assertNotNull(drafted.unlinking(draft, link, evaluate(drafted)))
            assertEquals(listOf<Link>(link), unlinked.frozenOf(draft), "it remembers what it was linked to")
            assertNear(volume(20.0), volumeOf(evaluate(unlinked), block), "about where it lay: $link")
            assertNear(volume(30.0), volumeOf(evaluate(unlinked.withParameter("height", "30 mm")), block), "no longer following: $link")
            assertEquals(drafted, unlinked.relinking(draft, link), "linked again as it was")
        }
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
                DraftFeature(
                    listOf(FaceReference("${block.value}.side0")),
                    "2 deg",
                    PlaneReference.Principal(SketchPlane.XZ),
                    flipped = true,
                ),
            )
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single(), "reads back as written")
    }
}
