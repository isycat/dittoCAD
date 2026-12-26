package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.rotatingFace
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.pressingOrPulling
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A loft follows the face and the sketch it runs through, whatever moves, turns or changes them, and what is built on it follows too. */
class LoftFollowsTest {
    private fun square(height: Double, low: Double, side: Double): SketchDefinition {
        var sketch = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm"))
        val corners = listOf(low to low, low + side to low, low + side to low + side, low to low + side).map { (x, y) ->
            sketch.addingPoint(x, y).also { sketch = it.first }.second
        }
        corners.indices.forEach { at ->
            sketch = sketch.addingCurve { SketchCurve.Line(it, corners[at], corners[(at + 1) % corners.size]) }.first
        }
        return sketch
    }

    // A 20 mm square block 10 mm tall in an element of its own, and a loft from its top to a 10 mm square at 40 mm.
    private val held: Pair<Part, ElementId> = Part().addingElement("held")
    private val based: Pair<Part, FeatureId> =
        held.first.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"), element = held.second)
    private val block = based.second
    private val top = FaceName("${block.value}.top")

    private fun lofted(base: Part, face: FaceLink): Pair<Part, FeatureId> {
        val (drawn, sketch) = base.adding("above", SketchFeature(square(40.0, 5.0, 10.0)))
        return drawn.adding("loft", LoftFeature(listOf(ProfileDefinition.Face(face), ProfileDefinition.Sketched(sketch))))
    }

    private val made = lofted(based.first, FaceLink(BodyId(block.value), top.value))
    private val part = made.first
    private val loft = BodyId(made.second.value)

    /** This part with the block's element at [location]. */
    private fun Part.placing(vararg location: String): Part =
        copy(elements = elements.map { if (it.id == held.second) it.copy(location = location.toList()) else it })

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun Part.loftVolume(of: BodyId = loft): Double = MassProperties.of(evaluate(this).solids.getValue(of)).volume

    private fun frustum(a: Double, b: Double, height: Double) = height / 3 * (a + b + sqrt(a * b))

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, got $actual")

    @Test
    fun itFollowsAFacePulledPressedAndTurned() {
        assertNear(frustum(400.0, 100.0, 30.0), part.loftVolume(), "as made")
        assertNear(frustum(400.0, 100.0, 25.0), part.pressingOrPulling(top, "5 mm").first.loftVolume(), "the top pulled 5 mm up")
        assertNear(frustum(400.0, 100.0, 32.0), part.pressingOrPulling(top, "-2 mm").first.loftVolume(), "and pressed 2 mm in")
        val side = FaceName("${block.value}.side1")
        assertTrue(part.pressingOrPulling(side, "6 mm").first.loftVolume() > part.loftVolume() + 1.0, "a side pulled widens the top")
        val edge = RotationAxis.Edge(EdgeReference(FaceReference(top.value), FaceReference("${block.value}.side0")))
        val turned = part.rotatingFace(FaceRotation(FaceReference(top.value), edge, "10 deg"), null)
        val evaluation = evaluate(turned)
        val leaning = evaluation.solids.getValue(loft).faces.single { it.name.value == "${loft.value}.start" }
        assertEquals(kotlin.math.cos(10 * PI / 180), abs((leaning.surface as Plane).frame.z.z), 1e-9, "its start leans as the face does")
    }

    @Test
    fun itFollowsTheElementTheFaceIsInAndTheSketchesPlane() {
        val raised = part.placing("0 mm", "0 mm", "4 mm")
        assertNear(frustum(400.0, 100.0, 26.0), raised.loftVolume(), "the block moved up")
        val aside = part.placing("8 mm", "0 mm", "0 mm")
        assertNear(frustum(400.0, 100.0, 30.0), aside.loftVolume(), "moved aside, a leaning loft of the same volume")
        val sketch = part.features.first { it.name == "above" }.id
        val higher = part.updating(sketch) { it.copy(definition = SketchFeature(square(50.0, 5.0, 10.0))) }
        assertNear(frustum(400.0, 100.0, 40.0), higher.loftVolume(), "the sketch's plane moved up")
    }

    @Test
    fun itFollowsWhatShapesTheFace() {
        val upright = EdgeReference(FaceReference("${block.value}.side0"), FaceReference("${block.value}.side1"))
        val rounded = part.adding("fillet", BlendFeature(listOf(upright), "4 mm"), element = held.second).first
        assertTrue(rounded.loftVolume() < part.loftVolume() - 1.0, "the block's upright edge rounded")
        val hollow = ExtrudeFeature(
            ProfileDefinition.Rectangle("6 mm", "6 mm"),
            "30 mm",
            origin = listOf("-1 mm", "-1 mm", "-5 mm"),
            operation = Operation.Cut(),
        )
        val notched = part.adding("notch", hollow, element = held.second).first
        assertTrue(notched.loftVolume() < part.loftVolume() - 1.0, "a corner of the block cut away")
    }

    @Test
    fun whatIsBuiltOnItFollows() {
        val edge = EdgeReference(FaceReference("${loft.value}.end"), FaceReference("${loft.value}.side0"))
        val rounded = part.adding("fillet", BlendFeature(listOf(edge), "1 mm")).first
        val before = rounded.loftVolume()
        val pulled = rounded.pressingOrPulling(top, "5 mm").first
        assertTrue(pulled.loftVolume() < before, "filleted, it still follows the block's top")
        assertEquals(evaluate(rounded).solids.getValue(loft).faces.size, evaluate(pulled).solids.getValue(loft).faces.size)
        val cap = ExtrudeFeature(ProfileDefinition.Face(FaceLink(loft, "${loft.value}.end")), "10 mm")
        val (capped, id) = part.adding("cap", cap)
        val sketch = part.features.first { it.name == "above" }.id
        val wider = capped.updating(sketch) { it.copy(definition = SketchFeature(square(40.0, 4.0, 12.0))) }
        assertNear(1440.0, wider.loftVolume(BodyId(id.value)), "an extrusion of its end follows the sketch it ends in")
    }

    @Test
    fun aFaceThatIsGoneIsSaid() {
        val gone = part.updating(block) { it.copy(definition = ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm")) }
        assertTrue(gone.loftVolume() > 0.0, "a round top is the same face, another shape")
        val without = part.copy(features = part.features.filterNot { it.id == block })
        val failed = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(without).outcomes.getValue(made.second))
        assertTrue(failed.problem.message.isNotBlank())
    }

    @Test
    fun itFollowsAFaceOfAnImportedSolid() {
        val file = StepExport.write("b", listOf(StepSolid("b", Solids.box(Vec3(20.0, 20.0, 10.0), "b", Frame.WORLD).orThrow())), "")
        val (imported, id) = Part().adding("Block", ImportedFeature("b.step", PackedText.of(file)))
        val solid = Evaluator().evaluate(imported).solids.entries.single()
        val up = solid.value.faces.single { face -> face.surface is Plane && face.normalAt(face.edges.first().midpoint).z > 1.0 - 1e-9 }
        val (whole, through) = lofted(imported, FaceLink(solid.key, up.name.value))
        val before = whole.loftVolume(BodyId(through.value))
        assertNear(frustum(400.0, 100.0, 30.0), before, "from the imported block's top")
        val moved = whole.updating(id) {
            it.copy(faceLocations = listOf(FaceLocation(FaceReference(up.name.value), listOf("0 mm", "0 mm", "5 mm"))))
        }
        assertNear(frustum(400.0, 100.0, 25.0), moved.loftVolume(BodyId(through.value)), "its top moved up")
    }

    @Test
    fun eachStepOfADragIsFollowed() {
        val evaluator = Evaluator()
        (1..4).forEach { step ->
            val evaluation = evaluator.evaluate(part.pressingOrPulling(top, "$step mm").first)
            assertEquals(emptyList(), evaluation.problems)
            assertNear(frustum(400.0, 100.0, 30.0 - step), MassProperties.of(evaluation.solids.getValue(loft)).volume, "step $step")
        }
    }
}
