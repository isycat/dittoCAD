package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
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
import dittocad.model.evaluation.blendFacesWorked
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withBlendsAsFeatures
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.math.sqrt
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

    /** [cylinder] round the length of [face] as a file may write it: a rational B-spline, its seam away from the face. */
    private fun splineOf(cylinder: Cylinder, face: Face): BSplineSurface {
        val z = cylinder.frame.z
        val x = (cylinder.frame.origin - face.bounds.center).let { it - z * (it dot z) }.normalized()
        val y = z cross x
        val along = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { (it - cylinder.frame.origin) dot z }
        val heights = listOf(along.min() - 1.0, along.max() + 1.0)
        val square =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            square.map { (a, b) -> heights.map { h -> cylinder.frame.origin + z * h + (x * a + y * b) * cylinder.radius } },
            square.indices.map { i -> heights.map { if (i % 2 == 0) 1.0 else sqrt(0.5) } },
        )
    }

    @Test
    fun aFileFilletWrittenAsASplineIsAFilletFeature() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges.take(1), "3 mm")).first
        val body = bodyOf(rounded)
        val round = body.faces.single { it.surface is Cylinder }
        val written = Body(
            body.faces.map {
                if (it ===
                    round
                ) {
                    Face(splineOf(round.surface as Cylinder, round), round.forward, round.loops, round.name)
                } else {
                    it
                }
            },
        )
        val step = StepExport.write("block", listOf(StepSolid("block", written)), "")
        val read = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        assertTrue(bodyOf(read).faces.any { it.surface is BSplineSurface }, "the round read as the file writes it")
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id))
        assertEquals("3 mm", (result.part.feature(result.rows.single()).definition as BlendFeature).size)
        assertTrue(result.kept.isEmpty(), "kept ${result.kept}")
        assertSameVolume(40.0 * 30.0 * 20.0, bodyOf(result.part.removing(result.rows.toSet())).properties.volume)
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
    fun findingASolidsBlendsStopsAtItsWork() {
        val rounded = Part().adding("block", block).first
            .adding("corners", BlendFeature(upright, "5 mm")).first
            .adding("round", BlendFeature(topEdges, "2 mm")).first
        val read = readBack(rounded)
        val solid = read.features.single().id
        val before = blendFacesWorked
        val all = assertNotNull(read.withBlendsAsFeatures(solid))
        val everything = blendFacesWorked - before
        assertEquals(2, all.rows.size)
        // Work enough for one try: the latest blend comes off, every other stays on the solid, said so.
        val start = blendFacesWorked
        val bounded = assertNotNull(read.withBlendsAsFeatures(solid, budget = 1))
        val worked = blendFacesWorked - start
        assertTrue(worked in 1..<everything, "one try's work, $worked of $everything")
        assertEquals(listOf("2 mm"), bounded.rows.map { (bounded.part.feature(it).definition as BlendFeature).size })
        assertEquals(4, bounded.kept.size, "the corners stay on the solid")
        assertTrue(bounded.left.any { "not tried" in it }, "${bounded.left}")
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
        val part = StepDocuments.read(step, "block.step", asDocument = false).document.withBlendsAsFeatures().document.parts.single()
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
