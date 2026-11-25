package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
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
import dittocad.model.evaluation.untriedNote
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

    /**
     * [part] with a fillet of [size] of the edges round the top's loop on what [part] made: picked over its rounds,
     * edges of theirs among them, it is built on them and laid over them, one after the other.
     */
    private fun laidOver(part: Part, size: String): Part {
        val body = bodyOf(part)
        val names = { edge: Edge -> body.faces.filter { edge in it.edges }.map { it.name.value }.sorted() }
        val start = body.edges.first { names(it) == listOf("F1.side0", "F1.top") }
        val face = body.faces.first { FaceName("F1.top") in it.origins && start in it.edges }
        val chain = listOf(start) + (EdgeChains.chainOf(body.faces, start, face) - start)
        val edges = chain.map { edge -> names(edge).let { EdgeReference(FaceReference(it[0]), FaceReference(it[1])) } }
        return part.adding("round", BlendFeature(edges, size)).first
    }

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
        val rounded = laidOver(Part().adding("block", block).first.adding("corners", BlendFeature(upright, "5 mm")).first, "2 mm")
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
        val rounded = laidOver(Part().adding("block", block).first.adding("corners", BlendFeature(upright, "5 mm")).first, "2 mm")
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

    private fun cornersOf(face: Face): List<Vec3> =
        face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it.position }

    /**
     * The ball corner [face] of [sphere] as a file may fit it: a rational B-spline over the face's own three arcs, its
     * middle [bulge] off the ball, its arcs on it.
     */
    private fun fittedOf(sphere: Sphere, face: Face, bulge: Double): BSplineSurface {
        val c = sphere.frame.origin
        val (a, b, pole) = cornersOf(face).map { (it - c).normalized() }
        val across = listOf(a, a + b, b)
        val up = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
        val net = across.map { h ->
            up.map { (out, rise) -> c + (h * out + pole * rise) * sphere.radius }
        }.mapIndexed { i, row -> row.mapIndexed { j, p -> if (i == 1 && j == 1) p + (p - c).normalized() * bulge else p } }
        val weights = listOf(1.0, sqrt(0.5), 1.0).let { w -> w.map { wi -> w.map { wj -> wi * wj } } }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 2, knots, knots, net, weights)
    }

    /**
     * A file fits a patch to each ball where three fillets meet, off the ball inside its arcs by more than the file's
     * fit: the corners are the fillet's own, and the solid comes off sharp with one Fillet on it.
     */
    @Test
    fun aFilesBallCornersFittedOffTheBallAreTheFilletsOwn() {
        val rounded = Part().adding("block", block).first.adding("round", BlendFeature(topEdges + upright, "3 mm")).first
        val body = bodyOf(rounded)
        assertEquals(4, body.faces.count { it.surface is Sphere }, "ball corners")
        val fitted = Body(
            body.faces.map { face ->
                val sphere = face.surface as? Sphere ?: return@map face
                val patch = fittedOf(sphere, face, FITTED_BULGE)
                val middle = cornersOf(face).reduce { p, q -> p + q } / 3.0
                val off = patch.signedDistance(sphere.frame.origin + (middle - sphere.frame.origin).normalized() * sphere.radius)
                assertTrue(abs(off) in 5e-5..0.005, "the patch's middle lies $off off the ball")
                val outward = patch.normal(patch.parameters(middle)) dot (middle - sphere.frame.origin)
                Face(patch, face.forward == (outward > 0.0), face.loops, face.name)
            },
        )
        val step = StepExport.write("block", listOf(StepSolid("block", fitted)), "")
        val read = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        assertEquals(4, bodyOf(read).faces.count { it.surface is BSplineSurface }, "fitted corners as read")
        val result = assertNotNull(read.withBlendsAsFeatures(read.features.single().id))
        assertTrue(result.kept.isEmpty(), "kept ${result.kept}")
        assertEquals(listOf("3 mm"), result.rows.map { (result.part.feature(it).definition as BlendFeature).size })
        assertSameVolume(40.0 * 30.0 * 20.0, bodyOf(result.part.removing(result.rows.toSet())).properties.volume)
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

    private companion object {
        // How far the middle control point of a fitted ball corner is moved off the ball: its middle then lies about half a
        // micrometre off, past the file's own fit and within what files fit ball corners to.
        const val FITTED_BULGE = 0.002
    }

    @Test
    fun aNoteOfManyBlendsLeftOnASolidNamesFewAndCountsTheRest() {
        val many = (1..83).map { "the fillet face$it" }
        val note = untriedNote(many, 5)
        assertTrue(note.length < 300, "${note.length} characters: $note")
        assertTrue("83 of its blends stay" in note && "and 80 more" in note, note)
        assertTrue("the fillet face1 and the fillet face2 and the fillet face3" in note, note)
        assertEquals(
            "1 of its blend stays as the file has them, not tried: finding a solid's blends stops after the work of 5 faces (the fillet face1)",
            untriedNote(many.take(1), 5),
        )
    }
}
