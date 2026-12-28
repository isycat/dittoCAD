package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A volume cut by a construction plane, one side kept (regression case 230): volumes and faces exact. */
class PlaneCutTest {
    /** A 40 x 20 x 10 block from the origin. */
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")

    /** The YZ plane moved 10 mm along X: its normal is +X. */
    private val atTen = ConstructionFeature(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))

    private fun cut(vararg features: FeatureDefinition, flipped: Boolean = false): Pair<Part, FeatureId> {
        val part = features.foldIndexed(Part()) { index, part, definition -> part.adding("f$index", definition).first }
        return part.adding("cut", PlaneCutFeature(PlaneReference.Construction(FeatureId("F${features.size}")), flipped))
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: String) = MassProperties.of(evaluation.solids.getValue(BodyId(body))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun whatLiesInFrontOfThePlaneIsCutAwayAndFlippedWhatLiesBehind() {
        val (part, plane) = cut(block, atTen)
        val kept = evaluate(part)
        assertNear(10.0 * 20.0 * 10.0, volume(kept, "F1"), "the block behind x = 10")
        assertNear(10.0, kept.solids.getValue(BodyId("F1")).bounds.maxX, "cut on the plane")
        val faces = kept.solids.getValue(BodyId("F1")).faces.map { it.name.value }
        assertTrue(faces.any { it.startsWith("${plane.value}.") }, "the cut face is named after the cut: $faces")
        assertEquals(listOf(BodyId("F1")), assertIs<FeatureOutcome.Done>(kept.outcomes[plane]).modified)
        val other = evaluate(cut(block, atTen, flipped = true).first)
        assertNear(30.0 * 20.0 * 10.0, volume(other, "F1"), "flipped, the block in front of x = 10")
        assertNear(10.0, other.bodies.getValue(BodyId("F1")).bounds.minX, "cut on the plane")
    }

    @Test
    fun aSlantedPlaneCutsACubeAlongItsDiagonalExactly() {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        // Through (10, 0, 0), (10, 10, 0) and (0, 0, 10): the plane x + z = 10, its normal (1, 0, 1) away from the origin.
        val slant = ConstructionPick.ThroughPoints(
            listOf(listOf("10 mm", "0 mm", "0 mm"), listOf("10 mm", "10 mm", "0 mm"), listOf("0 mm", "0 mm", "10 mm")),
        )
        val (part, plane) = Part().adding("cube", cube).first.placing("plane", slant)
        val cut = part.adding("cut", PlaneCutFeature(PlaneReference.Construction(plane))).first
        assertNear(500.0, volume(evaluate(cut), "F1"), "half the cube, a prism")
    }

    @Test
    fun aBodyWhollyInFrontIsUsedUpAndOneWhollyBehindIsLeftAlone() {
        val far = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("20 mm", "0 mm", "20 mm"))
        val near = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("0 mm", "0 mm", "20 mm"))
        val (part, plane) = cut(block, far, near, atTen)
        val evaluation = evaluate(part)
        assertEquals(setOf(BodyId("F1"), BodyId("F3")), evaluation.bodies.keys, "the far one cut away whole")
        assertNear(125.0, volume(evaluation, "F3"), "the near one untouched")
        val done = assertIs<FeatureOutcome.Done>(evaluation.outcomes[plane])
        assertEquals(listOf(BodyId("F2")), done.removed)
        val listed = Part().adding("block", block).first.adding("far", far).first.adding("plane", atTen).first
            .adding(
                "cut",
                PlaneCutFeature(
                    PlaneReference.Construction(FeatureId("F3")),
                    operation = Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
                ),
            )
            .first
        assertEquals(setOf(BodyId("F1"), BodyId("F2")), evaluate(listed).bodies.keys, "a listed target alone is cut")
    }

    @Test
    fun aFaceCutsWhatStandsBeyondItAndFollowsItsEdits() {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "thickness")
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "30 mm")
        // The plate's top faces +Z: what stands above it is cut away.
        val top = PlaneReference.Face(FaceLink(BodyId("F1"), "F1.top"))
        val (part, cut) = Part().withParameter("thickness", "10 mm").adding("plate", plate).first.adding("post", post).first
            .adding("cut", PlaneCutFeature(top))
        val evaluation = evaluate(part)
        assertNear(10.0 * 10.0 * 10.0, volume(evaluation, "F2"), "the post level with the plate's top")
        assertNear(40.0 * 40.0 * 10.0, volume(evaluation, "F1"), "the plate untouched")
        val thicker = evaluate(part.withParameter("thickness", "15 mm"))
        assertNear(10.0 * 10.0 * 15.0, volume(thicker, "F2"), "it follows the face as the plate thickens")
        // However its priority is lowered, the cut comes after the plate whose face it reads.
        val first = part.updating(cut) { it.copy(priority = -5) }
        val order = Evaluator().evaluate(first).order
        assertTrue(order.indexOf(cut) > order.indexOf(FeatureId("F1")), "$order")
        // A plane parallel to the model's needs no construction plane: the YZ plane at x = 30.
        val atThirty = PlaneReference.Principal(SketchPlane.YZ, listOf("30 mm", "0 mm", "0 mm"))
        val principal = evaluate(Part().adding("block", block).first.adding("cut", PlaneCutFeature(atThirty)).first)
        assertNear(30.0 * 20.0 * 10.0, volume(principal, "F1"), "the block behind x = 30")
    }

    @Test
    fun aCutsFaceIsALinkThatUnlinksToWhereTheFaceLayAndLinksAgain() {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "thickness")
        val post = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "30 mm")
        val link = Link.Face(FaceLink(BodyId("F1"), "F1.top"))
        val (part, cut) = Part().withParameter("thickness", "10 mm").adding("plate", plate).first.adding("post", post).first
            .adding("cut", PlaneCutFeature(PlaneReference.Face(link.face)))
        assertEquals(listOf<Link>(link), part.linksOf(cut))
        val unlinked = assertNotNull(part.unlinking(cut, link, evaluate(part)))
        assertEquals(listOf<Link>(link), unlinked.frozenOf(cut), "it remembers the face")
        assertNear(1000.0, volume(evaluate(unlinked), "F2"), "cut where the face lay")
        assertNear(1000.0, volume(evaluate(unlinked.withParameter("thickness", "15 mm")), "F2"), "no longer following it")
        assertEquals(part, unlinked.relinking(cut, link), "linked again as it was")
    }

    @Test
    fun aCutByAPlaneSavedNamingItsPlaneAloneReadsAsAConstructionPlane() {
        val (written, _) = cut(block, atTen, flipped = true)
        val saved = jsonOf(Document.of(written))
        val construction = Regex("\"plane\": \\{[^}]*\"kind\": \"construction\"[^}]*\"feature\": \"F2\"[^}]*\\}")
        assertTrue(construction.containsMatchIn(saved), saved)
        val bare = saved.replace(construction, "\"plane\": \"F2\"")
        assertEquals(written, DocumentFormat.decode(bare).parts.single())
    }

    @Test
    fun aPlaneThatIsNotThereIsAProblemAndACutByAPlaneReadsBackAsWritten() {
        val (part, plane) = Part().adding(
            "block",
            block,
        ).first.adding("cut", PlaneCutFeature(PlaneReference.Construction(FeatureId("F9"))))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes[plane]).problem
        assertTrue("the construction plane it cuts with is not there" in problem.message, problem.message)
        val (written, _) = cut(block, atTen, flipped = true)
        assertEquals(written, DocumentFormat.decode(jsonOf(Document.of(written))).parts.single())
    }
}
