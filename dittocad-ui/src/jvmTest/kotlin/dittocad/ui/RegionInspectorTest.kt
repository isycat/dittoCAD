package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A region picked in a sketch shows its own inspector: its area, perimeter and holes, and Extrude, Cut and Revolve of
 * it (regression case 197). The sweeps act on profiles: the regions picked, or every region of a sketch picked whole, and
 * none is named as an operation on the sketch (report 265).
 */
@OptIn(ExperimentalTestApi::class)
class RegionInspectorTest {
    private val part = Session(Part(), "plate")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    /** A 30 by 20 rectangle with a hole of radius 4 in it, the sketch open. */
    private fun plate() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        workspace.runKeys("C")
        pointer().click(pixel(15.0, 10.0), adding = false)
        pointer().click(pixel(19.0, 10.0), adding = false)
    }

    @Test
    fun aPickedRegionShowsWhatItMeasuresAndSweepsAlone() = uiTest {
        plate()
        val regions = regionsOf(part.evaluation.sketches.getValue(sketch))
        val holed = regions.single { it.profile.holes.isNotEmpty() }
        part.view.sketch.picked = listOf(SketchItem.Region(holed.name))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        fun shows(text: String) = onNode(reads(text) and inInspector()).assertExists(text)
        onAllNodes(hasText("Region")).onFirst().assertIsDisplayed()
        // Drawn by clicks, its sizes are where the pointer fell, to four places: near 30 by 20 and 4, not exactly.
        val measured = measuresOf(listOf(holed))
        assertEquals(30.0 * 20 - PI * 16, measured.area, 0.05)
        assertEquals(100 + 2 * PI * 4, measured.perimeter, 0.01)
        shows(Units.shown.area(measured.area))
        shows(Units.shown.length(measured.perimeter))
        shows("1")
        onNode(hasText("Extrude") and hasAnyAncestor(hasTestTag(REGIONS_SECTION))).performClick()
        waitForIdle()
        val made = part.part.features.last().definition as ExtrudeFeature
        assertEquals(listOf(holed.name), (made.profile as ProfileDefinition.Sketched).regions, "it sweeps the region picked alone")
    }

    @Test
    fun aSketchPickedWholeSweepsAllItsProfilesAndNoOperationIsOnTheSketch() {
        plate()
        workspace.runKeys("Escape")
        part.view.sketch.open(null)
        part.view.select(Selection.Feature(sketch))
        val offered = workspace.commands.filter { it.forSelection && it.onPicks(workspace) }
        assertTrue(offered.none { "the sketch" in it.title }, offered.joinToString { it.title })
        assertEquals(
            listOf("Extrude", "Cut", "Revolve", "Sweep"),
            offered.filter { it.id in SketchCommands.SWEEPS }.map { it.title },
        )
        assertTrue(workspace.runCommand(SketchCommands.CUT))
        assertNull(((part.part.features.last().definition as ExtrudeFeature).profile as ProfileDefinition.Sketched).regions)
    }
}
