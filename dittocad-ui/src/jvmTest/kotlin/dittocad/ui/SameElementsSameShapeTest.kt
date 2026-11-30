package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The model is a function of its elements (owner reports 314, 315): the sample's block chamfered on its top edge and
 * its top face pulled up 10 mm gives one shape however that was reached, the chamfer following the moved top, its size
 * kept at the new top. Pulling the top moves the block's own top and adds no element (report 166).
 */
class SameElementsSameShapeTest {
    private val edge = EdgeReference(FaceReference("F2/block.box0.side0"), FaceReference("F2/block.box0.top"))

    private fun Session.chamfer(): FeatureId {
        add("Chamfer", BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER))
        return part.features.last().id
    }

    private fun Session.pullTop(by: Double = 10.0) {
        view.select(scene.faces.first { it.face.name.value == "F2/block.box0.top" })
        val (key, handles) = checkNotNull(handlesShown(this))
        val handle = handles.single()
        dragTo(key, checkNotNull(handle.drag(handle.length + by)))
    }

    private fun Session.place(item: FeatureId, beside: FeatureId, after: Boolean) {
        placing(Selection.Feature(item), Drop.Beside(Selection.Feature(beside), after))?.let(::change)
    }

    /** The block's shape: its faces' names and bounds. */
    private fun Session.shape(): List<String> = evaluation.bodies.getValue(BodyId("F2/block")).faces.map { face ->
        "${face.name.value.replace(BLEND_ID, "blend[")} ${face.bounds.toString().replace(NEGATIVE_ZERO, "0.0")}"
    }.sorted()

    // The block's height set by a parameter of the part, so no size of the block's own moves its top.
    private fun fresh() = Session(sampleWithRisingBlock(), SampleModel.TITLE)

    @Test
    fun everyWayToTheSameElementsGivesTheSameShape() {
        val chamferedThenPulled = fresh().apply {
            chamfer()
            pullTop()
        }
        val pulledThenChamfered = fresh().apply {
            pullTop()
            chamfer()
        }
        val pulledInTwoSteps = fresh().apply {
            pullTop(4.0)
            chamfer()
            pullTop(6.0)
        }
        // The list reordered, then the chamfer added: it follows the moved top all the same.
        val rankedThenChamfered = fresh().apply {
            pullTop()
            place(FeatureId("F1"), FeatureId("F2"), after = true)
            chamfer()
        }
        val chamferDeletedAndMadeAgain = fresh().apply {
            val chamfer = chamfer()
            pullTop()
            delete(chamfer)
            chamfer()
        }
        val ways = listOf(chamferedThenPulled, pulledThenChamfered, pulledInTwoSteps, rankedThenChamfered, chamferDeletedAndMadeAgain)
        ways.forEach { assertEquals(emptyList(), it.evaluation.problems) }
        ways.forEach { way ->
            assertEquals(emptyList(), way.part.features.filter { it.definition is FaceMoveFeature }.map { it.name }, "no element added")
        }
        val shapes = ways.map { it.shape() }.distinct()
        assertEquals(1, shapes.size, "one shape:\n${shapes.joinToString("\n")}")
        val chamferFace = shapes.single().single { it.startsWith("blend[") }
        assertEquals(true, "z=28.0" in chamferFace && "z=30.0" in chamferFace, "the chamfer 2 mm at the new top: $chamferFace")
    }

    private companion object {
        // A blend's face's name opens with its id, which differs by how the elements were made.
        val BLEND_ID = Regex("""F[0-9]+\[""")

        // Nothing is nothing, whatever its sign.
        val NEGATIVE_ZERO = Regex("""-0\.0(?![0-9])""")
    }
}
