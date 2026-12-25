package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §14: while a tool takes profiles, every sketch whose eye is on is drawn, whatever covers it, and a
 * click in one of its regions picks that region alone; a press held still lists each there, one behind another.
 */
@OptIn(ExperimentalTestApi::class)
class ProfilePickingTest {
    /** Two squares 20 across sharing an edge, with a circle in the left one: a ring round a disc, and a square beside it. */
    private val shared = run {
        var sketch = SketchDefinition()
        fun point(x: Double, y: Double) = sketch.addingPoint(x, y).also { sketch = it.first }.second
        val corners = listOf(0.0 to 0.0, 20.0 to 0.0, 40.0 to 0.0, 40.0 to 20.0, 20.0 to 20.0, 0.0 to 20.0).map { (x, y) -> point(x, y) }
        (corners.zipWithNext() + (corners.last() to corners.first()) + (corners[1] to corners[4])).forEach { (from, to) ->
            sketch = sketch.addingCurve { SketchCurve.Line(it, from, to) }.first
        }
        val centre = point(10.0, 10.0)
        sketch.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first
    }

    private fun disc(x: Double, height: Int): SketchDefinition {
        val (sketch, centre) = SketchDefinition(origin = listOf("0 mm", "0 mm", "$height mm")).addingPoint(x, 10.0)
        return sketch.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first
    }

    // The sketch with three regions lies under a block, which covers it from above; a disc stands 30 up, clear of it, and
    // a tower is extruded from a disc of its own.
    private val made = Part().adding("shared", SketchFeature(shared)).let { (one, base) ->
        val (two, top) = one.adding("top", SketchFeature(disc(60.0, 30)))
        val (three, foot) = two.adding("foot", SketchFeature(disc(80.0, 0)))
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("50 mm", "30 mm"), "5 mm", origin = listOf("-5 mm", "-5 mm", "5 mm"))
        val (four, _) = three.adding("block", block)
        val (five, tower) = four.adding("tower", ExtrudeFeature(ProfileDefinition.Sketched(foot), "10 mm"))
        five to listOf(base, top, foot, tower)
    }
    private val session = Session(made.first, "profiles")
    private val workspace = Workspace(session, modelDrawing = testModelDrawing())
    private val base = made.second[0]
    private val top = made.second[1]
    private val foot = made.second[2]
    private val tower = made.second[3]

    init {
        session.view.camera = Camera(Vec3(40.0, 10.0, 0.0), 220.0, -PI / 2, PI / 2)
        session.view.select(Selection.Empty)
    }

    private fun region(sketch: FeatureId, x: Double, y: Double) =
        assertNotNull(regionAt(session.evaluation.sketches.getValue(sketch), Vec2(x, y)), "a region at $x, $y")

    private val ring = region(base, 2.0, 2.0)
    private val hub = region(base, 10.0, 10.0)
    private val right = region(base, 30.0, 10.0)
    private val high = region(top, 60.0, 10.0)

    private fun ComposeUiTest.pixel(x: Double, y: Double, z: Double = 0.0): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun ComposeUiTest.clicks(x: Double, y: Double, z: Double = 0.0) {
        // Well after the last click, so this is a click of its own, not a double click.
        mainClock.advanceTimeBy(APART)
        val at = pixel(x, y, z)
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(at)
            click(at)
        }
        waitForIdle()
    }

    private fun ComposeUiTest.holds(x: Double, y: Double, z: Double = 0.0) {
        mainClock.advanceTimeBy(APART)
        val at = pixel(x, y, z)
        val view = onNodeWithContentDescription("model view")
        view.performMouseInput {
            moveTo(at)
            press()
        }
        mainClock.advanceTimeBy(HELD)
        view.performMouseInput { release() }
        waitForIdle()
    }

    private fun ComposeUiTest.starts(command: String) {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(workspace.runCommand(command))
        waitForIdle()
    }

    private fun loft() = session.part.features.last().let { it.id to assertIs<LoftFeature>(it.definition) }

    private fun ComposeUiTest.listed(): List<String> = session.view.through?.let { through ->
        through.listed.map { it.name } + through.picks.map { describe(session, selectionOf(it)).orEmpty() }
    }.orEmpty()

    @Test
    fun aClickInOneRegionPicksItAloneThroughWhatCoversIt() = uiTest {
        starts(SketchCommands.LOFT)
        clicks(30.0, 10.0)
        assertEquals(Selection.Regions(base, listOf(right)), session.view.selection, "the square beside the shared edge, no more")
        clicks(30.0, 10.0)
        assertEquals(Selection.Empty, session.view.selection, "clicked again, taken out")
        clicks(10.0, 10.0)
        assertEquals(Selection.Regions(base, listOf(hub)), session.view.selection, "the disc inside, not what is round it")
        clicks(10.0, 10.0)
        clicks(2.0, 2.0)
        assertEquals(Selection.Regions(base, listOf(ring)), session.view.selection, "what is round the disc")
        clicks(2.0, 2.0)
        clicks(40.0, 10.0)
        assertEquals(Selection.Regions(base, listOf(right)), session.view.selection, "on its outline, the region there")
        clicks(60.0, 10.0, 30.0)
        val (id, loft) = loft()
        val wanted = listOf(ProfileDefinition.Sketched(base, listOf(right)), ProfileDefinition.Sketched(top, listOf(high)))
        assertEquals(wanted, loft.profiles, "two are enough: the loft runs through those two regions")
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[id])
        assertEquals(2, loftOrder(session, id).size, "each numbered in its order")
        assertTrue(loftOrder(session, id).all { it.isNotEmpty() })
    }

    @Test
    fun twoRegionsOfOneSketchAreTwoProfilesWithAnotherPlanesBetweenThem() = uiTest {
        starts(SketchCommands.LOFT)
        clicks(30.0, 10.0)
        clicks(10.0, 10.0)
        assertNotNull(session.view.waiting, "two of one plane are not enough: nothing runs between them")
        assertEquals(setOf(Input.Region(base, right), Input.Region(base, hub)), regionsPicked(session.view.selection))
        clicks(60.0, 10.0, 30.0)
        val (_, loft) = loft()
        val sketches = loft.profiles.map { assertIs<ProfileDefinition.Sketched>(it).sketch }
        assertEquals(listOf(base, top, base), sketches, "the one in another plane goes between the two: ${loft.profiles}")
    }

    @Test
    fun aSketchPickedWholeInTheListIsNarrowedToTheRegionClicked() = uiTest {
        starts(SketchCommands.LOFT)
        session.view.select(session.besideWaiting(Selection.Feature(top)))
        session.view.select(session.besideWaiting(Selection.Feature(base)))
        waitForIdle()
        val (id, _) = loft()
        assertIs<FeatureOutcome.Failed>(session.evaluation.outcomes[id], "three regions are no one profile")
        clicks(10.0, 10.0)
        assertTrue(ProfileDefinition.Sketched(base, listOf(hub)) in loft().second.profiles, "${loft().second.profiles}")
        assertEquals(2, loft().second.profiles.size)
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[id])
    }

    @Test
    fun extrudeTakesTheOneRegionClickedToo() = uiTest {
        starts(SketchCommands.EXTRUDE)
        clicks(30.0, 10.0)
        val extrude = assertIs<ExtrudeFeature>(session.part.features.last().definition)
        assertEquals(ProfileDefinition.Sketched(base, listOf(right)), extrude.profile)
    }

    @Test
    fun aFlatFaceCoversTheSketchItWasMadeFromAlone() = uiTest {
        starts(SketchCommands.LOFT)
        clicks(80.0, 10.0, 10.0)
        val face = assertIs<Selection.Faces>(session.view.selection).faces.single()
        assertEquals("${tower.value}.top", face.name.value, "the tower's top, not the disc under it")
    }

    @Test
    fun aSketchWhoseEyeIsOffIsNeitherDrawnNorPicked() = uiTest {
        starts(SketchCommands.LOFT)
        val row = hasAnyAncestor(hasTestTag(VOLUME_ROW) and hasAnyDescendant(hasText("shared")))
        onNode(hasContentDescription("Hide") and row, useUnmergedTree = true).performClick()
        waitForIdle()
        assertFalse(base in session.sketchesShown)
        assertTrue(top in session.sketchesShown)
        clicks(30.0, 10.0)
        assertTrue(regionsPicked(session.view.selection).isEmpty(), "${session.view.selection}")
        onNode(hasContentDescription("Show") and row, useUnmergedTree = true).performClick()
        waitForIdle()
        assertTrue(base in session.sketchesShown, "shown again")
    }

    @Test
    fun aHeldPressListsWhatTheToolTakesAndPicksOnlyWhatIsChosen() = uiTest {
        starts(SketchCommands.LOFT)
        holds(30.0, 10.0)
        assertEquals(listOf("Region of shared", "Top face of block", "Bottom face of block"), listed())
        assertEquals(Selection.Empty, session.view.selection, "letting go picks nothing: the list asks which")
        onNodeWithTag("$THROUGH:1").performClick()
        waitForIdle()
        assertEquals("Bottom face of block", describe(session, session.view.selection))
        assertNull(session.view.through)
        holds(30.0, 10.0)
        onNodeWithTag("$HELD_ROW:0").performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(Input.Region(base, right), session.view.regionHovered, "pointed at, it is lit")
        onNodeWithTag("$HELD_ROW:0").performClick()
        waitForIdle()
        assertTrue(ProfileDefinition.Sketched(base, listOf(right)) in loft().second.profiles)
    }

    @Test
    fun aHeldPressListsSketchesAndTheirRegionsWithNoToolOpen() = uiTest {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        holds(30.0, 10.0)
        assertTrue("Region of shared" in listed(), "${listed()}")
        assertEquals("Top face of block", describe(session, session.view.selection), "letting go is a click as any other")
        onNodeWithTag("$HELD_ROW:0").performClick()
        waitForIdle()
        assertEquals(Selection.Regions(base, listOf(right)), session.view.selection)
        session.view.select(Selection.Empty)
        holds(40.0, 10.0)
        assertTrue("shared" in listed(), "on its outline, the sketch too: ${listed()}")
    }

    @Test
    fun placingASketchAHeldPressListsThePlanesThroughTheOriginBehindAFace() = uiTest {
        setContent { DittoScreen(workspace) }
        session.view.camera = Camera(Vec3(10.0, 10.0, 5.0), 150.0, -PI / 4, PI / 5)
        waitForIdle()
        workspace.runCommand(SketchCommands.NEW_SKETCH)
        waitForIdle()
        assertTrue(session.view.sketch.placing)
        holds(5.0, 5.0)
        val names = listed()
        assertTrue("The XY plane" in names, "$names")
        assertTrue(names.any { it.endsWith("face of block") }, "$names")
        assertTrue(session.view.sketch.placing, "letting go starts no sketch: the list asks where")
        val at = names.indexOf("The XY plane")
        onNodeWithTag("$HELD_ROW:$at").performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(SketchPlace.OnPlane(OriginPlane.XY), session.view.sketch.aimed, "lit where it is")
        onNodeWithTag("$HELD_ROW:$at").performClick()
        waitForIdle()
        assertNotNull(session.view.sketch.feature, "chosen, the sketch starts there")
    }
}

// Longer than a double click, and than a long press.
private const val APART = 2_000L
private const val HELD = 1_000L
