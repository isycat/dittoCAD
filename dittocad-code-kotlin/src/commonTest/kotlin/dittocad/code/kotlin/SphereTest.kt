package dittocad.code.kotlin

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SolidShape
import dittocad.model.document.sphere
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A sphere (regression case 432): made at a centre, cut from a volume, written as a script and read back from one. */
class SphereTest {
    private val scripts = KotlinScripts()

    private fun evaluate(part: Part): Evaluation = Evaluator(scripts = scripts).evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun ball(radius: Double) = 4.0 / 3 * PI * radius * radius * radius

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(kotlin.math.abs(expected - actual) <= expected * 1e-6, "$what: $expected, not $actual")

    @Test
    fun aSphereStandsAtItsCentreWithItsVolume() {
        val (part, id) = Part().adding("ball", sphere("10 mm", listOf("5 mm", "0 mm", "-2 mm")))
        val body = evaluate(part).solids.getValue(BodyId.of(id))
        assertNear(ball(10.0), MassProperties.of(body).volume, "volume")
        val points = body.faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) } }
        assertTrue(points.all { kotlin.math.abs(it.distanceTo(Vec3(5.0, 0.0, -2.0)) - 10.0) <= 1e-9 }, "every vertex on the ball")
    }

    @Test
    fun aSphereCutAtABlocksCornerTakesAnEighthOfItself() {
        val (block, _) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val (part, _) = block.adding("hollow", sphere("10 mm", operation = Operation.Cut()))
        val left = MassProperties.of(evaluate(part).solids.getValue(BodyId("F1"))).volume
        assertNear(40.0 * 30.0 * 20.0 - ball(10.0) / 8, left, "block less the corner's eighth")
    }

    @Test
    fun aSphereIsWrittenAsAScriptAndReadBackTheSame() {
        val made = sphere("12 mm", listOf("1 mm", "2 mm", "3 mm"))
        val (part, id) = Part().adding("ball", made)
        val code = assertIs<Conversion.Converted>(Conversions(scripts).toCode(part.feature(id))).definition
        assertIs<CodeFeature>(code)
        assertTrue("sphere(12.mm).move(1.mm, 2.mm, 3.mm)" in code.source, code.source)
        assertNear(ball(12.0), MassProperties.of(evaluate(Part().adding("ball", code).first).solids.values.single()).volume, "script")
        val back = assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code, emptyMap())).definition
        assertEquals(made, back)
    }

    @Test
    fun aSphereIsSavedAndReadBack() {
        val part = Part().adding("ball", sphere("7.5 mm")).first
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part)))
        assertEquals(part.features, read.parts.single().features)
    }

    @Test
    fun aSphereOfAFileFromBeforeIsReadAsASolidMadeAsASphere() {
        val part = Part().adding("ball", sphere("7.5 mm", listOf("1 mm", "0 mm", "0 mm"), Operation.Cut())).first
        // Files of format 83 were JSON: the document's tree as JSON is what one was, but for what changed since.
        val now = DocumentFormat.treeOf(Document.of(part)).toString()
        val solid = Regex(""""kind": ?"imported"""")
        assertTrue(solid.containsMatchIn(now), now)
        // As format 83 wrote it: a kind of its own, its radius on the definition.
        val before = now.replace(Regex(""""version": ?\d+"""), """"version": 83""")
            .replace(solid, """"kind": "sphere"""")
            .replace(Regex(""""shape": ?\{[^}]*\}"""), """"radius": "7.5 mm"""")
        assertTrue(""""shape"""" !in before, before)
        val read = DocumentFormat.decode(before).parts.single().features.single().definition
        val folded = assertIs<ImportedFeature>(read)
        assertEquals(SolidShape.Sphere("7.5 mm"), folded.shape)
        assertEquals(listOf("1 mm", "0 mm", "0 mm"), folded.origin)
        assertIs<Operation.Cut>(folded.operation)
    }
}
