package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A selected extrusion converted to code and back from the selection's actions, as one step each: the volume stays the
 * same, and the fillet on its edge keeps rounding that edge under the names the new form gives its faces.
 */
class ConvertCommandTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
    private val fillet = BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), "2 mm", BlendShape.FILLET)
    private val session = Session(Part().adding("block", block).first.adding("round", fillet).first, "block")
    private val workspace = Workspace(session)

    private fun volume() = session.evaluation.bodies.values.sumOf { MassProperties.of(it).volume }

    private fun look() = workspace.commands.first { it.id == CONVERT }.lookIn(workspace).title

    @Test
    fun anExtrusionConvertsToCodeAndBackKeepingWhatReadsIt() {
        assertFalse(workspace.available(CONVERT), "not without an element selected")
        val before = volume()
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertEquals(CONVERT_TO_CODE, look())
        assertTrue(workspace.runCommand(CONVERT))
        assertEquals(CodeFeature("val block by volume(box(40.mm, 40.mm, 20.mm))\n"), session.part.feature(FeatureId("F1")).definition)
        val rounded = assertIs<BlendFeature>(session.part.feature(FeatureId("F2")).definition)
        assertEquals(EdgeReference(FaceReference("F1/block.box0.side0"), FaceReference("F1/block.box0.top")), rounded.edges.single())
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(before, volume(), 1e-9)
        assertEquals(CONVERT_TO_VISUAL, look())
        assertTrue(workspace.runCommand(CONVERT))
        assertEquals(block, session.part.feature(FeatureId("F1")).definition)
        assertEquals(fillet, session.part.feature(FeatureId("F2")).definition)
        session.undo()
        assertIs<CodeFeature>(session.part.feature(FeatureId("F1")).definition, "each conversion is one step")
    }

    @Test
    fun askingWhetherAnElementConvertsRewritesNothingOfThePart() {
        session.view.select(Selection.Feature(FeatureId("F1")))
        // What the selection's actions ask at every edit, as each step of a drag: whether it converts, not what to.
        assertTrue(workspace.available(CONVERT))
        val asked = assertIs<FeatureConversion.Done>(session.selectedConversion())
        assertFalse(asked.made, "asked whether, the part in its other form is not made")
        assertIs<CodeFeature>(asked.part.feature(FeatureId("F1")).definition, "asked for, it is")
        assertTrue(asked.made)
    }

    @Test
    fun aDragOfAnotherFeatureAsksNoScriptWhetherTheSelectedOneConverts() {
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.available(CONVERT))
        val worked = session.conversions.worked
        // Each step of the fillet's size dragged, the selection's actions asked again, as the action bar asks.
        listOf("2.5 mm", "3 mm", "3.5 mm", "4 mm").forEach { radius ->
            session.update(FeatureId("F2")) { it.copy(definition = fillet.copy(size = radius)) }
            assertTrue(workspace.available(CONVERT))
        }
        assertEquals(worked, session.conversions.worked, "nothing it reads changed: no script run")
        session.update(FeatureId("F1")) { it.copy(definition = block.copy(distance = "25 mm")) }
        assertTrue(workspace.available(CONVERT))
        assertEquals(worked + 1, session.conversions.worked, "the feature itself changed: asked again")
    }

    @Test
    fun whetherAScriptConvertsIsAskedOnAnInterpreterOfItsOwnNeverTheEngines() {
        // Report 481: asked on the window's thread on the engine's interpreter, it met the engine's own runs.
        assertTrue(session.conversions.scripts !== session.scripts)
    }

    @Test
    fun aScriptWithNoVisualFormCannotBeConverted() {
        val pair = "volume(\"a\", box(1.mm, 1.mm, 1.mm))\nvolume(\"b\", box(1.mm, 1.mm, 1.mm).move(5.mm, 0.mm, 0.mm))"
        val scripted = Session(Part().adding("pair", CodeFeature(pair)).first, "pair")
        scripted.view.select(Selection.Feature(FeatureId("F1")))
        assertFalse(Workspace(scripted).available(CONVERT))
    }
}
