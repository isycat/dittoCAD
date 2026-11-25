package dittocad.code.kotlin

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendFork
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.ParameterRenaming
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.renamingParameter
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ParameterRenameTest {
    private val scripts = KotlinScripts()

    private val part = Part().withParameter("t", "5 mm").withParameter("double", "t * 2")
        .adding(
            "plate",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "t*4"), "t", origin = listOf("t", "0 mm", "0 mm")),
        ).first
        .adding(
            "holes",
            PatternFeature(
                dittocad.model.document.FeatureId("F1"),
                Placement.Along(spacing = "double + 1 mm"),
                "2",
                Operation.Add(),
            ),
        ).first
        .adding("block", CodeFeature("val t2 = t * 2\nvolume(\"t\", box(t, t2, 1.mm)) // t stays in a comment\n")).first

    private fun evaluated(document: Document) = Evaluator(scripts = scripts).evaluate(document, document.parts.single().id)

    @Test
    fun aChamfersSecondDistanceFollowsTheNewNameOfTheParameterItReads() {
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val half = FaceReference("F1.side1")
        val blend = BlendFeature(
            listOf(edge),
            "t",
            BlendShape.CHAMFER,
            second = "t * 2",
            along = FaceReference("F1.top"),
            forks = listOf(BlendFork(half, "t", linked = false, second = "t / 2")),
        )
        val document = Document.of(part.adding("bevel", blend).first)
        val renamed = assertIs<ParameterRenaming.Renamed>(document.renamingParameter(part.id, "t", "lip", scripts)).document
        val now = renamed.parts.single().features.last().definition as BlendFeature
        assertEquals(listOf("lip", "lip * 2"), listOf(now.size, now.second))
        assertEquals(listOf("lip", "lip / 2"), now.forks.single().let { listOf(it.size, it.second) })
    }

    @Test
    fun everyExpressionAndScriptThatReadsAPartsParameterFollowsItsNewName() {
        val document = Document.of(part)
        val renamed = assertIs<ParameterRenaming.Renamed>(document.renamingParameter(part.id, "t", "thickness", scripts)).document
        val now = renamed.parts.single()
        assertEquals(listOf("thickness", "double"), now.parameters.map { it.name })
        assertEquals("thickness * 2", now.parameters[1].expression)
        val plate = now.features[0].definition as ExtrudeFeature
        assertEquals(
            listOf("thickness", "thickness*4", "thickness"),
            listOf(plate.distance, (plate.profile as ProfileDefinition.Rectangle).height, plate.origin[0]),
        )
        val code = (now.features[2].definition as CodeFeature).source
        assertEquals(
            "val t2 = thickness * 2\nvolume(\"t\", box(thickness, t2, 1.mm)) // t stays in a comment\n",
            code,
            "names read, not strings or comments",
        )
        val before = evaluated(document)
        val after = evaluated(renamed)
        assertTrue(after.problems.isEmpty(), "${after.problems}")
        assertEquals(before.bodies.keys, after.bodies.keys, "the same model")
    }

    @Test
    fun aDocumentsParameterIsRenamedWhereverAPartReadsItButNotWhereAPartHidesIt() {
        val reads = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("w", "w"), "w")).first
        val document = Document.of(reads).withParameter("w", "10 mm")
        val (two, second) = document.addingPart("other")
        val hiding = two.updatingPart(second) {
            it.withParameter("w", "3 mm").adding("own", ExtrudeFeature(ProfileDefinition.Circle("w"), "w")).first
        }
        val renamed = assertIs<ParameterRenaming.Renamed>(hiding.renamingParameter(null, "w", "width", scripts)).document
        assertEquals(listOf("width"), renamed.parameters.map { it.name })
        assertEquals("width", (renamed.parts[0].features.single().definition as ExtrudeFeature).distance)
        assertEquals(hiding.parts[1], renamed.parts[1], "the part with its own w reads its own")
    }

    @Test
    fun aRenameThatWouldChangeWhatSomethingReadsIsRefused() {
        val document = Document.of(part)
        fun refused(to: String) = assertIs<ParameterRenaming.Refused>(document.renamingParameter(part.id, "t", to, scripts)).reason
        assertTrue("already" in refused("double"), refused("double"))
        assertTrue("not a name" in refused("2t"), refused("2t"))
        assertTrue("'block'" in refused("t2"), "the script declares t2 where it reads t: ${refused("t2")}")
        assertTrue("maths" in refused("PI"), refused("PI"))
    }
}
