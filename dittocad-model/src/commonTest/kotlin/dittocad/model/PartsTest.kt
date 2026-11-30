package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.ParameterScope
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The owner's report 71: a document of several parts, each evaluated on its own, with parameters every part reads. */
class PartsTest {
    private val first = PartId("P1")

    private fun plate(width: String) = ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "thickness")

    /**
     * A document whose own parameter thickness = 4 mm both its parts read: a 30 mm plate in the first, and in a second
     * part, the lid, a plate as wide as the lid's own parameter width = thickness × 5.
     */
    private val twoParts: Pair<Document, PartId> = Document().withParameter("thickness", "4 mm").addingPart("lid").let { (document, lid) ->
        document
            .updatingPart(first) { it.adding("base", plate("30 mm")).first }
            .updatingPart(lid) { it.withParameter("width", "thickness * 5").adding("cover", plate("width")).first } to lid
    }

    private fun volume(evaluation: Evaluation) = MassProperties.of(evaluation.bodies.values.single()).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun eachPartEvaluatesOnItsOwnWithTheDocumentsParametersInScope() {
        val (document, lid) = twoParts
        val evaluator = Evaluator()
        val base = evaluator.evaluate(document, first)
        val cover = evaluator.evaluate(document, lid)
        assertEquals(emptyList(), base.problems + cover.problems)
        assertNear(30.0 * 10.0 * 4.0, volume(base), "the base")
        assertNear(20.0 * 10.0 * 4.0, volume(cover), "the cover, 4 mm × 5 wide")
        assertEquals(listOf(FeatureId("F1")), cover.order, "each part numbers its own features")
        assertEquals(setOf("thickness", "width"), cover.parameters.inScope.keys)
        assertEquals(setOf("thickness"), cover.parameters.ofDocument.keys)
        val thicker = document.withParameter("thickness", "6 mm")
        assertNear(30.0 * 10.0 * 6.0, volume(evaluator.evaluate(thicker, first)), "a document parameter reaches the base")
        assertNear(30.0 * 10.0 * 6.0, volume(evaluator.evaluate(thicker, lid)), "and the lid, through its own parameter")
    }

    @Test
    fun eachPartKeepsItsOwnCacheAndAPartGoneTakesItsCacheWithIt() {
        val (document, lid) = twoParts
        val evaluator = Evaluator()
        evaluator.evaluate(document, first)
        evaluator.evaluate(document, lid)
        val computed = evaluator.computations
        evaluator.evaluate(document, first)
        evaluator.evaluate(document, lid)
        assertEquals(computed, evaluator.computations, "evaluating one part leaves the other's cache as it was")
        val cached = evaluator.cachedResults
        evaluator.evaluate(document.removingPart(lid), first)
        assertTrue(evaluator.cachedResults < cached, "the lid's results went with it: $cached, then ${evaluator.cachedResults}")
        assertEquals(computed, evaluator.computations, "what it computed is still counted")
    }

    @Test
    fun aPartsOwnParameterNamedAsOneOfTheDocumentsAppliesInsideItAndIsReported() {
        val (document, lid) = twoParts
        val colliding = document.updatingPart(lid) { it.withParameter("thickness", "2 mm") }
        assertEquals(setOf("thickness"), colliding.collisions(lid))
        assertEquals(emptySet(), colliding.collisions(first))
        val cover = Evaluator().evaluate(colliding, lid)
        val collision = cover.problems.single()
        assertEquals("thickness", collision.parameter)
        assertEquals(ParameterScope.PART, collision.parameterScope)
        assertEquals("rename one of them", collision.remedy)
        assertNear(10.0 * 10.0 * 2.0, volume(cover), "the lid's own 2 mm, its width read from it too")
        assertNear(30.0 * 10.0 * 4.0, volume(Evaluator().evaluate(colliding, first)), "the base still reads the document's")
        val broken = Evaluator().evaluate(document.updatingPart(lid) { it.withParameter("thickness", "nowhere * 2") }, lid)
        assertTrue("thickness" !in broken.parameters.inScope, "a part's own parameter without a value never takes the document's")
        assertIs<FeatureOutcome.Failed>(broken.outcomes[FeatureId("F1")])
        assertTrue(broken.problems.any { it.parameter == "thickness" && it.parameterScope == ParameterScope.PART }, "${broken.problems}")
    }

    @Test
    fun aDocumentParameterReadsOnlyTheDocumentsAndItsProblemsSaySo() {
        val (document, lid) = twoParts
        val cover = Evaluator().evaluate(document.withParameter("deep", "width * 2"), lid)
        val problem = cover.problems.single()
        assertEquals("deep", problem.parameter)
        assertEquals(ParameterScope.DOCUMENT, problem.parameterScope, "the lid's own width is not the document's to read")
    }

    @Test
    fun partsKeepTheirIdsAndADocumentOfSeveralIsSavedAsWritten() {
        val (document, lid) = twoParts
        assertEquals(PartId("P2"), lid)
        assertEquals(listOf("Part 1", "lid"), document.parts.map { it.name })
        assertEquals(PartId("P3"), document.removingPart(lid).addingPart("hinge").second, "a removed part's id is not reused")
        assertFailsWith<IllegalArgumentException> { document.updatingPart(lid) { it.copy(id = PartId("P9")) } }
        val text = DocumentFormat.encode(document)
        assertTrue("\"parts\": [" in text && "\"id\": \"P2\"" in text && "\"version\": ${Document.VERSION}" in text, text)
        assertEquals(document, DocumentFormat.decode(text))
    }

    @Test
    fun aFileFromBeforePartsIsOnePartWithItsParametersAsThePartsOwn() {
        val saved = Part().withParameter("thickness", "3 mm").adding("base", plate("30 mm")).first
        val read = DocumentFormat.decode(legacyFile(saved, 10))
        assertEquals(Document.of(saved), read.copy(upgradeFrom = null))
        assertEquals(first, read.parts.single().id)
        assertEquals(emptyList(), read.parameters, "the parameters are the part's own")
        assertEquals(PartId("P2"), read.addingPart("lid").second)
        assertNear(30.0 * 10.0 * 3.0, volume(Evaluator().evaluate(read, first)), "it evaluates as before")
    }
}
