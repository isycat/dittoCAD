package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The model is a function of its elements (owner reports 314, 315): the sample's block chamfered on its top edge and
 * its top face pulled up 10 mm gives one shape however that was reached, the chamfer always after the extension that
 * placed its face, its size kept at the new top.
 */
class SameElementsSameShapeTest {
    private val edge = EdgeReference(FaceReference("F2/block.box0.side0"), FaceReference("F2/block.box0.top"))

    private fun Session.chamfer(): FeatureId {
        add("Chamfer", BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER))
        return part.features.last().id
    }

    private fun Session.pullTop(): FeatureId {
        view.select(scene.faces.first { it.face.name.value == "F2/block.box0.top" })
        val (key, handles) = checkNotNull(handlesShown(this))
        val handle = handles.single()
        dragTo(key, checkNotNull(handle.drag(handle.length + 10.0)))
        return part.features.last().id
    }

    private fun Session.place(item: FeatureId, beside: FeatureId, after: Boolean) {
        placing(Selection.Feature(item), Drop.Beside(Selection.Feature(beside), after))?.let(::change)
    }

    /** What the elements list shows, by kind, and the block's shape: its faces' names and bounds. */
    private fun Session.outcome(): Pair<List<String>, List<String>> {
        val listed = listed(null).map { item -> part.features.single { it.id == (item as Selection.Feature).id }.name }
        val block = evaluation.bodies.getValue(BodyId("F2/block"))
        return listed to block.faces.map { face ->
            "${face.name.value.replace(BLEND_ID, "blend[")} ${face.bounds.toString().replace(NEGATIVE_ZERO, "0.0")}"
        }.sorted()
    }

    // The block's height set by a parameter of the part, so pulling its top adds the extension these ways order.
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
        // The list reordered first, every element ranked, then the chamfer added: it goes after what placed its face.
        val rankedThenChamfered = fresh().apply {
            val extension = pullTop()
            place(FeatureId("F1"), extension, after = true)
            chamfer()
        }
        val reorderedEitherWay = fresh().apply {
            val chamfer = chamfer()
            val extension = pullTop()
            place(extension, chamfer, after = true)
            place(extension, chamfer, after = false)
            place(extension, chamfer, after = true)
        }
        val deletedAndPulledAgain = fresh().apply {
            val chamfer = chamfer()
            val extension = pullTop()
            place(extension, chamfer, after = true)
            delete(extension)
            pullTop()
        }
        val ways = listOf(chamferedThenPulled, pulledThenChamfered, rankedThenChamfered, reorderedEitherWay, deletedAndPulledAgain)
        ways.forEach { assertEquals(emptyList(), it.evaluation.problems) }
        val shapes = ways.map { it.outcome().second }.distinct()
        assertEquals(1, shapes.size, "one shape:\n${shapes.joinToString("\n")}")
        val chamferFace = shapes.single().single { it.startsWith("blend[") }
        assertEquals(true, "z=28.0" in chamferFace && "z=30.0" in chamferFace, "the chamfer 2 mm at the new top: $chamferFace")
        ways.forEach { way ->
            val names = way.outcome().first
            assertEquals(true, names.indexOf("extension") < names.indexOf("Chamfer"), "the chamfer listed after the extension: $names")
        }
    }

    private companion object {
        // A blend's face's name opens with its id, which differs by how the elements were made.
        val BLEND_ID = Regex("""F[0-9]+\[""")

        // Nothing is nothing, whatever its sign.
        val NEGATIVE_ZERO = Regex("""-0\.0(?![0-9])""")
    }
}
