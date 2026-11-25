package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Keep
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.TargetReason
import dittocad.model.evaluation.pieceId
import dittocad.model.evaluation.pressingOrPulling
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A cutting plane: a property of a plane that splits every volume it crosses by the whole plane into derived pieces,
 * which edits of what they came from reach and which can be edited on their own (owner reports 245 to 250 and 258).
 */
class CuttingPlaneTest {
    /** A 20 x 10 x [height] block from the origin. */
    private fun block(height: String = "10 mm") = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), height)

    /** The YZ plane at x = 10, its normal +X, cutting as [cutting] says. */
    private fun plane(cutting: Cutting? = Cutting()) =
        ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")), cutting)

    private val source = BodyId("F1")
    private val cutter = FeatureId("F2")
    private val behind = pieceId(cutter, source, Side.BEHIND, 1)
    private val inFront = pieceId(cutter, source, Side.IN_FRONT, 1)

    private fun part(vararg features: FeatureDefinition): Part =
        features.foldIndexed(Part()) { index, part, definition -> part.adding("f${index + 1}", definition).first }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems.map { it.message })
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aCuttingPlaneSplitsTheBlockByTheWholePlaneIntoTwoDerivedPiecesAndMakesNoVolume() {
        val evaluation = evaluate(part(block(), plane()))
        assertEquals(setOf(behind, inFront), evaluation.bodies.keys, "the block gives way to its two pieces, and nothing else is made")
        assertNear(1000.0, volume(evaluation, behind), "behind x = 10")
        assertNear(1000.0, volume(evaluation, inFront), "in front of x = 10")
        assertNear(10.0, evaluation.bodies.getValue(behind).bounds.max.x, "behind ends on the plane")
        assertNear(10.0, evaluation.bodies.getValue(inFront).bounds.min.x, "in front starts on the plane")
        assertEquals(Derivation(source, cutter, Side.BEHIND, 1, 1), evaluation.derived[behind])
        assertEquals(Derivation(source, cutter, Side.IN_FRONT, 1, 1), evaluation.derived[inFront])
        val done = assertIs<FeatureOutcome.Done>(evaluation.outcomes[cutter])
        assertEquals(listOf(source), done.removed)
        assertEquals(listOf(TargetReason.CROSSES), done.targets?.decisions?.map { it.reason })
        assertEquals(emptyMap(), evaluation.tools, "a cutting plane acts with no volume")
        val names = evaluation.bodies.getValue(behind).faces.map { it.name.value }
        assertTrue(names.any { it.startsWith("F2.cut") }, "the face on the plane is the plane's: $names")
    }

    @Test
    fun keepChoosesWhichPiecesGoOn() {
        assertEquals(setOf(behind), evaluate(part(block(), plane(Cutting(Keep.BEHIND)))).bodies.keys)
        assertEquals(setOf(inFront), evaluate(part(block(), plane(Cutting(Keep.IN_FRONT)))).bodies.keys)
    }

    @Test
    fun aPlainPlaneSplitsNothingAndTakesItsPlaceAmongTheFeaturesAsAnyThingDoes() {
        val evaluation = evaluate(part(block(), plane(cutting = null)))
        assertEquals(setOf(source), evaluation.bodies.keys)
        assertEquals(listOf(FeatureId("F1"), FeatureId("F2")), evaluation.order)
    }

    @Test
    fun theCuttingPlaneAppliesAfterWhatItSplitsWhicheverWasMadeFirst() {
        val planeFirst = Part().adding("plane", plane()).first.adding("block", block()).first
        val evaluation = evaluate(planeFirst)
        assertEquals(listOf(FeatureId("F2"), FeatureId("F1")), evaluation.order, "the block, then the plane that splits it")
        assertEquals(
            setOf(pieceId(FeatureId("F1"), BodyId("F2"), Side.BEHIND, 1), pieceId(FeatureId("F1"), BodyId("F2"), Side.IN_FRONT, 1)),
            evaluation.bodies.keys,
        )
    }

    @Test
    fun aVolumeApartFromThePlaneEditedMakesThePlaneNoAgain() {
        val apart = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "4 mm", origin = listOf("30 mm", "0 mm", "0 mm"))
        val made = part(block(), plane(), apart)
        val evaluator = Evaluator()
        evaluator.evaluate(made)
        val before = evaluator.computations
        val taller = made.updating(FeatureId("F3")) { it.copy(definition = apart.copy(distance = "6 mm")) }
        assertEquals(setOf(behind, inFront, BodyId("F3")), evaluator.evaluate(taller).bodies.keys)
        assertEquals(1, evaluator.computations - before, "the volume apart alone, not the plane")
        // Moved across the plane, it is split too.
        val across = made.updating(FeatureId("F3")) { it.copy(definition = apart.copy(origin = listOf("8 mm", "0 mm", "0 mm"))) }
        assertEquals(4, evaluator.evaluate(across).bodies.size, "the block's two pieces and the moved volume's two")
    }

    @Test
    fun aPlaneThatMissesAVolumeLeavesItWhole() {
        val far = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("50 mm", "0 mm", "0 mm")), Cutting())
        val evaluation = evaluate(part(block(), far))
        assertEquals(setOf(source), evaluation.bodies.keys)
        assertEquals(emptyList(), evaluation.targetsOf(FeatureId("F2"))?.decisions?.map { it.reason }, "what it passes by is not recorded")
    }

    @Test
    fun aListedVolumeThePlaneMissesIsLeftWholeAndThePlaneSaysWhyAndWhere() {
        val far = ConstructionFeature(
            Datum.Plane(SketchPlane.YZ, listOf("50 mm", "0 mm", "0 mm")),
            Cutting(targets = TargetScope(TargetMode.LISTED, include = listOf(source))),
        )
        val evaluation = Evaluator().evaluate(part(block(), far))
        assertEquals(setOf(source), evaluation.bodies.keys, "the block left whole, not made a piece on one side")
        assertEquals(emptyList(), assertIs<FeatureOutcome.Done>(evaluation.outcomes[FeatureId("F2")]).removed)
        val problem = evaluation.problems.single()
        assertEquals(FeatureId("F2"), problem.feature)
        assertTrue("does not cross" in problem.said.toString() && "left whole" in problem.said.toString(), "${problem.said}")
        assertEquals(listOf(evaluation.bodies.getValue(source).bounds.center), problem.at, "shown where the block is")
        assertTrue(problem.fix != null, "with what to do about it")
    }

    @Test
    fun anExcludedVolumeIsLeftWholeAndAListedOneAloneIsSplit() {
        val second = ExtrudeFeature(
            ProfileDefinition.Rectangle("20 mm", "10 mm"),
            "10 mm",
            origin = listOf("0 mm", "20 mm", "0 mm"),
        )
        val excluded = evaluate(part(block(), second, plane(Cutting(targets = TargetScope(exclude = listOf(BodyId("F2")))))))
        assertTrue(BodyId("F2") in excluded.bodies, "excluded, the second block stays whole")
        assertTrue(source !in excluded.bodies, "the first is split")
        val listed =
            evaluate(part(block(), second, plane(Cutting(targets = TargetScope(TargetMode.LISTED, include = listOf(BodyId("F2")))))))
        assertTrue(source in listed.bodies && BodyId("F2") !in listed.bodies, "listed, only the second is split")
    }

    /** A 30 x 10 x 5 base with a 5 mm post at each end standing 10 mm above it, and the plane z = 8 across the posts. */
    private fun fork(cutting: Cutting): Part {
        val base = ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "10 mm"), "5 mm")
        fun post(x: String) = ExtrudeFeature(
            ProfileDefinition.Rectangle("5 mm", "10 mm"),
            "10 mm",
            origin = listOf(x, "0 mm", "5 mm"),
            operation = Operation.Add(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
        )
        val across = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "8 mm")), cutting)
        return part(base, post("0 mm"), post("25 mm"), across)
    }

    @Test
    fun theTwoPostTopsChoppedOffAreTwoPiecesOnOneSideEachAVolumeOfItsOwn() {
        val evaluation = evaluate(fork(Cutting()))
        val plane = FeatureId("F4")
        val tops = (1..2).map { pieceId(plane, BodyId("F1"), Side.IN_FRONT, it) }
        val bottom = pieceId(plane, BodyId("F1"), Side.BEHIND, 1)
        assertEquals(setOf(bottom) + tops, evaluation.bodies.keys)
        assertEquals(listOf(2, 2), tops.map { evaluation.derived.getValue(it).count })
        tops.forEach { assertNear(5.0 * 10.0 * 7.0, volume(evaluation, it), "a post's top above z = 8") }
        assertTrue(
            evaluation.bodies.getValue(tops[0]).bounds.center.x < evaluation.bodies.getValue(tops[1]).bounds.center.x,
            "counted along x",
        )
        assertNear(30.0 * 10.0 * 5.0 + 2 * 5.0 * 10.0 * 3.0, volume(evaluation, bottom), "the base with the posts' feet")
    }

    @Test
    fun keptTogetherASidesPiecesStayOneVolume() {
        val evaluation = evaluate(fork(Cutting(separate = false)))
        val plane = FeatureId("F4")
        val tops = pieceId(plane, BodyId("F1"), Side.IN_FRONT, 1)
        assertEquals(setOf(pieceId(plane, BodyId("F1"), Side.BEHIND, 1), tops), evaluation.bodies.keys)
        assertEquals(2, evaluation.bodies.getValue(tops).shells.size, "both tops in one volume")
        assertNear(2 * 5.0 * 10.0 * 7.0, volume(evaluation, tops), "both tops")
    }

    @Test
    fun editingTheOriginalReachesThePiecesAndAPieceIsEditedOnItsOwnOnTop() {
        // The owner's example: one half of a split cube made longer, and the original's height still changed.
        val split = part(block(), plane())
        val (pulled, pull) = split.pressingOrPulling(FaceName("F1.top"), "5 mm", body = inFront)
        val longer = evaluate(pulled)
        assertNear(1000.0, volume(longer, behind), "the half behind as it was")
        assertNear(1500.0, volume(longer, inFront), "the half in front pulled 5 mm higher, alone")
        assertEquals(listOf(FeatureId("F1"), cutter, pull), longer.order, "the piece's own edit after the plane that made it")
        val taller = evaluate(pulled.updating(FeatureId("F1")) { it.copy(definition = block("20 mm")) })
        assertNear(2000.0, volume(taller, behind), "the original made taller: the half behind")
        assertNear(2500.0, volume(taller, inFront), "and the half in front, its own pull on top")
    }

    @Test
    fun aCuttingPlaneAndAPieceEditSaveAndReadBackWhole() {
        val (part, _) = part(
            block(),
            plane(Cutting(Keep.IN_FRONT, separate = false)),
        ).pressingOrPulling(FaceName("F1.top"), "5 mm", body = inFront)
        val document = Document.of(part)
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(document)))
        assertTrue("\"cutting\"" in DocumentFormat.encode(document) && "\"in-front\"" in DocumentFormat.encode(document))
    }
}
