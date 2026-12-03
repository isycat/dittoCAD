package dittocad.model

import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.levelFor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A composite element whose Combine children made its volumes one solid is that one solid to everything after it: a
 * fillet or chamfer of an edge where its pieces meet, or of any other edge of it, a shell, a draft, a face moved and a
 * cut of it all go after the composite, as on any solid, since the solid is there only once the composite is made.
 */
class CompositeAsOneSolidTest {
    private fun box(x: String, y: String, z: String, at: List<String> = listOf("0 mm", "0 mm", "0 mm")) =
        ExtrudeFeature(ProfileDefinition.Rectangle(x, y), z, origin = at)

    private val floor = box("40 mm", "20 mm", "2 mm")
    private val wall = box("40 mm", "2 mm", "10 mm", listOf("0 mm", "0 mm", "2 mm"))

    /** An L: a floor and a wall standing on it in one composite element, each a volume of its own or, [nested], each in an element of its own. */
    private fun tray(nested: Boolean = false): Part {
        val (start, tray) = Part().addingElement("tray")
        if (!nested) return start.adding("floor", floor, element = tray).first.adding("wall", wall, element = tray).first
        val (floored, a) = start.addingElement("floor", tray)
        val (walled, b) = floored.addingElement("wall", tray)
        return walled.adding("floor", floor, element = a).first.adding("wall", wall, element = b).first
    }

    /** The edge where the wall stands on the floor, and an edge of the floor alone. */
    private val join = EdgeReference(FaceReference("F1.top"), FaceReference("F2.side2"))
    private val floorEdge = EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side2"))

    private fun kinds(): List<FeatureDefinition> = listOf(
        BlendFeature(listOf(join), "1 mm"),
        BlendFeature(listOf(join), "1 mm", BlendShape.CHAMFER),
        BlendFeature(listOf(floorEdge), "1 mm"),
        BlendFeature(listOf(floorEdge), "1 mm", BlendShape.CHAMFER),
        ShellFeature("0.5 mm", open = listOf(FaceReference("F2.top"))),
        DraftFeature(listOf(FaceReference("F2.side2")), "3 deg"),
        FaceMoveFeature(FaceReference("F2.side2"), "1 mm"),
        ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "20 mm",
            origin = listOf("18 mm", "0 mm", "0 mm"),
            operation = Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
        ),
    )

    @Test
    fun everyFeatureOnTheCompositeGoesAfterItAndApplies() {
        listOf(false, true).forEach { nested ->
            val part = tray(nested)
            val evaluation = Evaluator().evaluate(part)
            kinds().forEach { definition ->
                val level = part.levelFor(definition, null, evaluation)
                assertEquals(null, level, "nested $nested, $definition: after the composite")
                val made = Evaluator().evaluate(part.adding("it", definition, element = level).first)
                assertEquals(emptyList(), made.problems.map { it.said }, "nested $nested, $definition")
                assertEquals(1, made.bodies.size, "nested $nested, $definition: one solid")
            }
        }
    }

    @Test
    fun aPatternAndAMirrorOfTheCompositeRepeatItsWholeSolid() {
        listOf(false, true).forEach { nested ->
            val part = tray(nested)
            val evaluation = Evaluator().evaluate(part)
            val whole = evaluation.solids.values.single()
            listOf(
                PatternFeature(FeatureId("F1"), Placement.Along(Axis.X, "50 mm"), "2", Operation.NewBody, BodyId("F1")),
                MirrorFeature(FeatureId("F1"), PlaneReference.Principal(), Operation.NewBody, BodyId("F1")),
            ).forEach { definition ->
                val level = part.levelFor(definition, null, evaluation)
                assertEquals(null, level, "nested $nested, $definition: after the composite")
                val made = Evaluator().evaluate(part.adding("it", definition, element = level).first)
                assertEquals(emptyList(), made.problems.map { it.said }, "nested $nested, $definition")
                assertEquals(2, made.bodies.size, "nested $nested, $definition: the solid and its copy")
                made.solids.values.forEach { body ->
                    assertEquals(whole.faces.size, body.faces.size, "nested $nested, $definition: the whole L each time")
                }
            }
        }
    }

    @Test
    fun editingInsideTheCompositeAFeatureOnItsSolidStillComesAfterIt() {
        val part = tray()
        val evaluation = Evaluator().evaluate(part)
        val tray = part.elements.single().id
        assertEquals(null, part.levelFor(BlendFeature(listOf(join), "1 mm"), tray, evaluation))
    }
}
