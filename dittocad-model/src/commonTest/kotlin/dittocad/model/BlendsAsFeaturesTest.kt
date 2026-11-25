package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withBlendsAsFeatures
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fillets and chamfers of a solid read from a file are Fillet and Chamfer features, as one made here is: the solid
 * is stored sharp, each chain of linked fillets a Fillet after it, rounding the edges it rounded, each chamfer a Chamfer
 * cutting the edges it cut, and the part makes the file's solid exactly. Deleting one deletes the blend: the solid is
 * sharp there.
 */
class BlendsAsFeaturesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val sides = (0..3).map { FaceReference("F1.side$it") }
    private val topEdges = sides.map { EdgeReference(it, top) }
    private val upright = sides.indices.map { EdgeReference(sides[it], sides[(it + 1) % sides.size]) }

    /** [part]'s one volume, as made. */
    private fun bodyOf(part: Part, evaluator: Evaluator = Evaluator()): Body {
        val evaluation = evaluator.evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.bodies.values.single()
    }

    /** The part a STEP file of [made]'s solid opens as, as a file from another system would. */
    private fun readBack(made: Part): Part {
        val step = StepExport.write("block", listOf(StepSolid("block", bodyOf(made))), "")
        return StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
    }

    private fun assertSameVolume(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "volume $actual, not $expected")

    @Test
    fun aFileFilletIsAFilletFeatureAfterTheSharpSolid() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)
        val evaluator = Evaluator()
        val solid = read.features.single()
        val result = assertNotNull(read.withBlendsAsFeatures(solid.id, evaluator))

        val fillet = result.part.feature(result.rows.single()).definition as BlendFeature
        assertEquals("3 mm", fillet.size)
        assertEquals(4, fillet.edges.size)
        assertTrue(result.kept.isEmpty())
        assertTrue(result.part.feature(solid.id).definition is ImportedFeature)
        assertEquals("Fillet", result.part.feature(result.rows.single()).name)

        val made = bodyOf(result.part, evaluator)
        assertSameVolume(bodyOf(rounded).properties.volume, made.properties.volume)
        // The solid itself is sharp: no round face is left on it.
        val sharp = bodyOf(result.part.copy(features = result.part.features.filter { it.id == solid.id }))
        assertTrue(sharp.faces.none { it.surface is Cylinder || it.surface is Torus })
        assertSameVolume(40.0 * 30.0 * 20.0, sharp.properties.volume)
    }

    @Test
    fun aFilletIsFoundWithoutIntegratingAVolume() {
        val read = readBack(Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first)
        val evaluator = Evaluator()
        bodyOf(read, evaluator)
        val before = facesMeasured
        assertNotNull(read.withBlendsAsFeatures(read.features.single().id, evaluator))
        assertEquals(before, facesMeasured, "no face's volume integral worked out")
    }

    @Test
    fun deletingTheFilletFeatureLeavesTheSolidSharp() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id))
        val deleted = result.part.removing(result.rows.toSet())
        assertSameVolume(40.0 * 30.0 * 20.0, bodyOf(deleted).properties.volume)
    }

    @Test
    fun aFilletLaidOverAnotherIsAFeatureAfterIt() {
        val rounded = Part().adding("block", block).first
            .adding("corners", BlendFeature(upright, "5 mm")).first
            .adding("round", BlendFeature(topEdges, "2 mm")).first
        val read = readBack(rounded)
        val evaluator = Evaluator()
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id, evaluator))
        val sizes = result.rows.map { (result.part.feature(it).definition as BlendFeature).size }
        assertTrue(result.kept.isEmpty(), "kept ${result.kept}")
        assertEquals(listOf("5 mm", "2 mm"), sizes)
        assertSameVolume(bodyOf(rounded).properties.volume, bodyOf(result.part, evaluator).properties.volume)
    }

    @Test
    fun aFileChamferIsAChamferFeatureAfterTheSharpSolid() {
        val chamfered = Part().adding("block", block).first.adding("cut", BlendFeature(topEdges, "2 mm", BlendShape.CHAMFER)).first
        val read = readBack(chamfered)
        val evaluator = Evaluator()
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id, evaluator))

        val row = result.part.feature(result.rows.single())
        val chamfer = row.definition as BlendFeature
        assertEquals("Chamfer", row.name)
        assertEquals(BlendShape.CHAMFER, chamfer.shape)
        assertEquals("2 mm", chamfer.size)
        assertEquals(4, chamfer.edges.size)
        assertTrue(result.kept.isEmpty(), "kept ${result.kept}")
        assertSameVolume(bodyOf(chamfered).properties.volume, bodyOf(result.part, evaluator).properties.volume)
        assertSameVolume(40.0 * 30.0 * 20.0, bodyOf(result.part.removing(result.rows.toSet())).properties.volume)
    }

    @Test
    fun aFilletLaidOverAChamferIsAFeatureAfterIt() {
        val made = Part().adding("block", block).first
            .adding("corners", BlendFeature(upright, "4 mm", BlendShape.CHAMFER)).first
            .adding("round", BlendFeature(topEdges, "1 mm")).first
        val read = readBack(made)
        val evaluator = Evaluator()
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id, evaluator))
        assertTrue(result.kept.isEmpty(), "kept ${result.kept}")
        assertEquals(listOf("block", "Chamfer", "Fillet"), result.part.features.map { it.name })
        assertSameVolume(bodyOf(made).properties.volume, bodyOf(result.part, evaluator).properties.volume)
    }

    @Test
    fun aSolidWithoutFilletsIsLeftAsItIs() {
        val read = readBack(Part().adding("block", block).first)
        assertNull(read.withBlendsAsFeatures(read.features.single().id))
    }

    @Test
    fun aFileImportedHasItsFilletsAsFilletFeatures() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val step = StepExport.write("block", listOf(StepSolid("block", bodyOf(rounded))), "")
        val part = StepDocuments.read(step, "block.step", asDocument = false).document.withBlendsAsFeatures().parts.single()
        assertEquals(listOf("block", "Fillet"), part.features.map { it.name })
        assertSameVolume(bodyOf(rounded).properties.volume, bodyOf(part).properties.volume)
    }

    @Test
    fun aFileFilletAnotherFeatureReadsStaysOnTheSolid() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges, "3 mm")).first
        val read = readBack(rounded)
        val solid = read.features.single()
        val round = bodyOf(read).faces.first { it.surface is Cylinder }.name.value
        val held = read.adding("delete", FaceDeleteFeature(listOf(FaceReference(round)))).first
        assertNull(held.withBlendsAsFeatures(solid.id))
    }
}
