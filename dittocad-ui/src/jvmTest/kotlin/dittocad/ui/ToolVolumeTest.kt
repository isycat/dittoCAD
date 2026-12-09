package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Joining
import dittocad.viewport.Picking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The sample's through hole, a cut: its tool volume drawn as the model is, see-through, once it is selected or opened,
 * its faces picked like any others and showing the cut's sizes; and the hidden runs of a picked edge.
 */
@OptIn(ExperimentalTestApi::class)
class ToolVolumeTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val hole = FeatureId("F3")
    private val tool = Session.TOOL + hole.value

    private fun toolFace(round: Boolean) = sample.view.shown.faces.first {
        it.body == tool && (if (round) it.face.surface is Cylinder else it.face.surface is Plane)
    }

    @Test
    fun aSelectedCutShowsItsToolSeeThroughWithTheModelAndItsHandles() {
        assertTrue(sample.view.drawing.tools.isEmpty(), "no tool while the cut is not selected")
        sample.view.select(Selection.Feature(hole))
        assertEquals(listOf(tool), sample.view.drawing.tools.map { it.id })
        assertTrue(sample.view.shown.bodies.any { it.id == tool }, "painted in order with the model")
        assertTrue(sample.view.drawing.seeThrough(tool))
        assertFalse(sample.view.drawing.seeThrough("F1"), "the plate stays solid")
        val (feature, handles) = assertNotNull(handlesShown(sample), "the cut's handles")
        assertEquals(hole, feature)
        assertTrue(handles.isNotEmpty())
        sample.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(sample.view.drawing.tools.isEmpty(), "a volume of its own has no tool")
    }

    /**
     * With the document seen whole, a cut picked in the list shows its tool as it does in its part, where the part
     * stands; isolated, it shows its tool too.
     */
    @Test
    fun aCutPickedShowsItsToolInTheAssemblyAndInIsolatedView() {
        val alone = Document.of(SampleModel.document())
        val (two, other) = alone.addingPart("Other")
        val placed = Joining.placing(two, mapOf(alone.parts.first().id to Transform.translation(Vec3(0.0, 0.0, 30.0))))
        val session = Session(placed, "two parts").also { assertTrue(other != it.active) }
        session.view.enterPart(null)
        session.view.select(Selection.Feature(hole))
        val shown = assertNotNull(session.view.drawing.tools.singleOrNull(), "the cut's tool, seen whole").body
        val plate = session.view.shown.bodies.first { it.id == "F1" }.body
        assertTrue(shown.bounds.overlaps(plate.bounds), "where the plate it cuts is drawn")
        sample.view.select(Selection.Feature(hole))
        sample.view.isolate(sample.view.shownBy(Selection.Feature(hole)))
        assertTrue(sample.view.isolated)
        assertEquals(listOf(tool), sample.view.drawing.tools.map { it.id }, "isolated, its tool is drawn")
        assertTrue(sample.view.shown.bodies.any { it.id == tool }, "and shown")
    }

    @Test
    fun aPickThatLeavesTheToolShownAsItWasKeepsTheDrawing() {
        val drawn = sample.view.drawing
        sample.view.select(Selection.Feature(FeatureId("F1")))
        assertSame(drawn, sample.view.drawing, "a volume picked: nothing drawn changes, nothing is made again")
        sample.view.select(Selection.Feature(hole))
        val withTool = sample.view.drawing
        assertTrue(withTool !== drawn && withTool.tools.isNotEmpty(), "a cut picked: its tool is drawn")
        sample.view.select(Pick.OnFace(sample.view.shown.faces.first { it.body == tool }))
        assertSame(withTool, sample.view.drawing, "a face of that tool picked: the same tool, the same drawing")
    }

    @Test
    fun aToolFaceIsPickedLikeAnyAndItsCutsSizesAreEditedThere() = uiTest {
        sample.view.select(Selection.Feature(hole))
        val wall = toolFace(round = true)
        assertTrue(sample.view.reaches(wall))
        sample.view.select(Pick.OnFace(wall))
        assertEquals(listOf(tool), sample.view.drawing.tools.map { it.id }, "shown while one of its faces is picked")
        assertEquals("Cylindrical face of through hole", describe(sample, sample.view.selection))
        assertEquals(hole, featureOf(sample.view.selection))
        assertNotNull(handlesShown(sample), "the handle that moves the wall")
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$NUMBER_FIELD:Radius").performTextReplacement("5")
        onNodeWithTag("$NUMBER_FIELD:Radius").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val radius = sample.view.drawing.tools.single().body.faces.firstNotNullOf { it.surface as? Cylinder }.radius
        assertEquals(5.0, radius, 1e-9, "the cut made anew at the radius set on its tool's face")
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    @Test
    fun inTheCutsContextItsToolIsReachedAndNothingIsMadeThatNamesIt() {
        sample.view.enter(null, hole)
        val top = toolFace(round = false)
        assertTrue(sample.view.reaches(top), "picked like any other face")
        sample.view.select(Pick.OnFace(top))
        assertNull(sample.flatFacePicked(), "a tool's face is no body's, for a volume to follow")
        assertFalse(workspace.runsOnPicks(SketchCommands.EXTRUDE), "no volume extruded from it")
        assertFalse(workspace.runsOnPicks(Commands.CUT_WITH_FACE), "nor a cut by its plane")
        val rim = Pickables(sample.view.shown).edges.first { it.key.body == tool }.key
        sample.view.select(Selection.Edges(listOf(rim)))
        assertFalse(workspace.runsOnPicks(Commands.FILLET), "nor a blend of its edges")
    }

    @Test
    fun aPickedEdgeIsDrawnInRunsSeenAndHidden() {
        val shown = sample.view.shown
        val aim = Aim(shown, Picking(shown), sample.view.camera, WIDTH to HEIGHT, SNAP)
        val edges = Pickables(shown).edges.filter { it.key.body == "F1" }
        val behind = edges.first { it.key.edge.bounds.minY > BACK && it.key.edge.bounds.maxZ < BOTTOM }
        val front = edges.first { it.key.edge.bounds.maxY < FRONT && it.key.edge.bounds.minZ > TOP }
        val hidden = runsOf(behind.points, aim)
        assertTrue(hidden.isNotEmpty() && hidden.none { it.seen }, "the plate's bottom back edge, all behind the plate")
        val seen = runsOf(front.points, aim)
        assertTrue(seen.isNotEmpty() && seen.all { it.seen }, "its top front edge, all in view")
    }

    private companion object {
        const val WIDTH = 1200
        const val HEIGHT = 800
        const val SNAP = 10f
        const val BACK = 39.0
        const val FRONT = 1.0
        const val BOTTOM = 1.0
        const val TOP = 19.0
    }
}
