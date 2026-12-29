package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec2
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sketches within sketches, and what follows a sketch, as the window shows and edits them. */
@OptIn(ExperimentalTestApi::class)
class SketchHierarchyTest {
    private val part = Session(Part(), "bracket")

    private fun circleSketch(): FeatureId {
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        part.view.sketch.open(null)
        return sketch
    }

    @Test
    fun aSketchCarriedOnToAnotherSketchsRowGoesInsideIt() {
        val outer = circleSketch()
        val inner = circleSketch()
        val carry = RowCarry(part)
        val row = Rect(0f, 100f, 200f, 132f)
        carry.stands(Into(null, outer), row)
        carry.take(Selection.Feature(inner))
        carry.pull(Offset(0f, 40f), row.center)
        assertEquals(Drop.Inside(Into(null, outer)), carry.over, "the outer sketch's row would take it")
        carry.letGo()
        assertEquals(outer, sketchOf(part, inner)?.parent)
        assertEquals(listOf(inner), relatedSketches(part, outer), "and it is drawn faded while the outer one is edited")
    }

    @Test
    fun splittingASketchsCurvesOffKeepsEveryExtrusionOfThemWhole() {
        // Two circles crossing, the lens they share extruded alone, and the whole sketch extruded too.
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(12.0, 0.0)), Vec2(22.0, 0.0)) }
        val lens = checkNotNull(regionAt(part.evaluation.sketches.getValue(sketch), Vec2(6.0, 0.0)))
        part.view.sketch.picked = listOf(SketchItem.Region(lens))
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        part.openSketch(sketch)
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        // Both circles go into a sketch of their own: both extrusions follow them there.
        part.openSketch(sketch)
        part.view.sketch.picked = sketchOf(part, sketch)!!.curves.map { SketchItem.Curve(it.id) }
        val workspace = Workspace(part)
        assertTrue(!workspace.runCommand(SketchCommands.SPLIT), "every curve picked is no split: the sketch itself")
        part.view.sketch.picked = listOf(SketchItem.Curve(sketchOf(part, sketch)!!.curves.first().id))
        assertTrue(workspace.runCommand(SketchCommands.SPLIT))
        assertEquals(emptyList(), part.evaluation.problems, "every extrusion still sweeps what it did")
        val lensExtrusion = part.part.features.first { it.definition is dittocad.model.document.ExtrudeFeature }.id
        assertTrue(part.part.frozenOf(lensExtrusion).isNotEmpty(), "the lens, torn between the two sketches, is kept as it was")
    }

    @Test
    fun anExtrusionsLinkToItsSketchIsCutAndPutBackFromItsInspector() = uiTest {
        val sketch = circleSketch()
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        val extrusion = part.part.features.last().id
        assertTrue(part.part.linksOf(extrusion).isNotEmpty(), "it follows its sketch")
        setContent { DittoTheme { PanelsAlone { LinksSection(part, extrusion) } } }
        assertEquals(1, onAllNodesWithTag(LINK_ROW).fetchSemanticsNodes().size)
        onNodeWithContentDescription(UNLINK_TITLE).performClick()
        waitForIdle()
        assertTrue(part.part.linksOf(extrusion).isEmpty(), "it no longer follows the sketch")
        assertTrue(part.part.frozenOf(extrusion).isNotEmpty(), "it keeps the outline, frozen from the sketch")
        onNodeWithContentDescription(RELINK_TITLE).performClick()
        waitForIdle()
        assertTrue(part.part.linksOf(extrusion).isNotEmpty(), "and follows it again")
    }

    @Test
    fun aSketchSplitOffIsNamedApartFromTheOneItCameOutOf() {
        part.newSketch()
        val sketch = checkNotNull(part.view.sketch.feature)
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(20.0, 0.0)), Vec2(25.0, 0.0)) }
        val circle = checkNotNull(sketchOf(part, sketch)).curves.last().id
        part.view.sketch.picked = listOf(SketchItem.Curve(circle))
        assertTrue(Workspace(part).runCommand(SketchCommands.SPLIT))
        val names = part.part.features.map { it.name }
        assertEquals(names.distinct(), names, "no two sketches share a name")
        assertEquals("sketch 2", part.part.features.single { sketchOf(part, it.id)?.parent == sketch }.name)
    }
}
