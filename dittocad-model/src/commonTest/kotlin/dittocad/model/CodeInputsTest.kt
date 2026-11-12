package dittocad.model

import dittocad.code.kotlin.KotlinScripts
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A code feature reads faces of the model: `val wall by face()` declares an input, bound to a face by a link, and the
 * script reads where its plane lies as `wall.x`, `wall.y` and `wall.z`, following the face as the model changes.
 */
class CodeInputsTest {
    private val scripts = KotlinScripts()
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val pad = """
        val wall by face()
        val pad by volume(box(10.mm, 10.mm, 2.mm).move(0.mm, 0.mm, wall.z))
    """.trimIndent()

    private fun evaluate(part: Part) = checkNotNull(Evaluator(scripts = scripts).evaluate(part))

    @Test
    fun aScriptPlacesAPadOnTheFaceItReads() {
        val (one, blockId) = Part().adding("block", block)
        val (part, code) = one.adding("pad", CodeFeature(pad, inputs = mapOf("wall" to FaceLink(BodyId(blockId.value), "F1.top"))))
        val evaluation = evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val made = MassProperties.of(evaluation.bodies.getValue(BodyId("$code/pad")))
        assertEquals(10.0 * 10.0 * 2.0, made.volume, 1e-6)
        assertEquals(21.0, made.centroid.z, 1e-6, "the pad sits on the top face, at z 20 to 22")
    }

    @Test
    fun theScriptFollowsTheFaceWhenALaterEditMovesIt() {
        val (one, blockId) = Part().adding("block", block)
        val (two, code) = one.adding("pad", CodeFeature(pad, inputs = mapOf("wall" to FaceLink(BodyId(blockId.value), "F1.top"))))
        val (part, _) = two.adding("taller", FaceMoveFeature(FaceReference("F1.top"), "5 mm"))
        val evaluation = evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val made = MassProperties.of(evaluation.bodies.getValue(BodyId("$code/pad")))
        assertEquals(26.0, made.centroid.z, 1e-6, "the pad follows the face the press-pull raised to z 25")
    }

    @Test
    fun aScriptReadsAFacesAreaAndNormal() {
        val square = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm")
        val lifted = """
            val wall by face()
            val pad by volume(box(sqrt(wall.area), sqrt(wall.area), 2.mm).move(0.mm, 0.mm, wall.z + wall.normal.z * 3.mm))
        """.trimIndent()
        val (one, blockId) = Part().adding("block", square)
        val (two, top) = one.adding("onTop", CodeFeature(lifted, inputs = mapOf("wall" to FaceLink(BodyId(blockId.value), "F1.top"))))
        val (part, below) = two.adding("below", CodeFeature(lifted, inputs = mapOf("wall" to FaceLink(BodyId(blockId.value), "F1.bottom"))))
        val evaluation = evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val onTop = MassProperties.of(evaluation.bodies.getValue(BodyId("$top/pad")))
        assertEquals(10.0 * 10.0 * 2.0, onTop.volume, 1e-6, "the pad's sides are the square root of the face's area")
        assertEquals(9.0, onTop.centroid.z, 1e-6, "lifted 3 mm along the top's normal, up")
        val under = MassProperties.of(evaluation.bodies.getValue(BodyId("$below/pad")))
        assertEquals(-2.0, under.centroid.z, 1e-6, "dropped 3 mm along the bottom's normal, down")
    }

    @Test
    fun aCodeFeatureKeepsItsInputsThroughSaveAndLoad() {
        val (one, blockId) = Part().adding("block", block)
        val (part, code) = one.adding("pad", CodeFeature(pad, inputs = mapOf("wall" to FaceLink(BodyId(blockId.value), "F1.top"))))
        val loaded = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part.feature(code).definition, loaded.feature(code).definition)
        val plain = DocumentFormat.encode(Document.of(one))
        assertTrue("inputs" !in plain, "a code feature reading no face writes none")
    }

    @Test
    fun anUnboundInputSaysWhichFaceToPick() {
        val (one, _) = Part().adding("block", block)
        val (part, code) = one.adding("pad", CodeFeature(pad))
        val outcome = evaluate(part).outcomes[code]
        val failed = outcome as? FeatureOutcome.Failed ?: fail("expected a problem, got $outcome")
        val said = failed.problem.said.toString()
        assertTrue("wall" in said, said)
    }
}
