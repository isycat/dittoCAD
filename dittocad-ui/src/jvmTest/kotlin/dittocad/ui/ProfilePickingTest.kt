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
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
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
        val (six, inside) = five.adding("inside", SketchFeature(disc(80.0, 5)))
        six to listOf(base, top, foot, tower, inside)
    }
    private val session = Session(made.first, "profiles")
    private val workspace = Workspace(session, modelDrawing = testModelDrawing())
    private val base = made.second[0]
    private val top = made.second[1]
    private val foot = made.second[2]
    private val tower = made.second[3]
    private val inside = made.second[4]
    private val image = 800 to 600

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
    private val low = Input.Region(foot, region(foot, 80.0, 10.0))
    private val middle = Input.Region(inside, region(inside, 80.0, 10.0))

    private fun shown() = session.sketchesShown(session.view.camera, image)

    private fun Session.atTower(): Offset {
        val at = assertNotNull(view.camera.project(Vec3(80.0, 10.0, 5.0), image.first, image.second)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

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
        assertEquals(wanted, session.profileOrder())
        assertTrue(session.profileOutlines(wanted).all { it.isNotEmpty() })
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
        assertTrue(regionsShown(session))
        assertEquals(listOf(extrude.profile), session.profileOrder())
        // The arrow held from the start let go, as a click sets it: the next click picks.
        runOnIdle { session.view.startingHold?.letGo() }
        clicks(80.0, 10.0, 5.0)
        assertEquals(listOf(ProfileDefinition.Sketched(inside, listOf(middle.region))), session.profileOrder())
    }

    @Test
    fun aClickPicksTheSketchThatMadeTheVolumeAndAHoldStillOffersItsFace() = uiTest {
        session.view.setHidden(Showing(sketches = setOf(inside)), true)
        starts(SketchCommands.LOFT)
        holds(80.0, 10.0, 10.0)
        assertTrue("Region of foot" in listed())
        assertTrue(session.view.through?.picks.orEmpty().filterIsInstance<Pick.OnFace>().any { it.key.name.value == "${tower.value}.top" })
        onNodeWithTag("$THROUGH:0").performClick()
        waitForIdle()
        assertEquals(Selection.Regions(foot, listOf(low.region)), session.view.selection)
        clicks(80.0, 10.0, 10.0)
        assertEquals(Selection.Empty, session.view.selection)
    }

    @Test
    fun startingWithAHiddenSketchSelectedWaitsForAVisibleProfile() {
        session.view.setHidden(Showing(sketches = setOf(foot)), true)
        session.view.select(Selection.Feature(foot))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        assertTrue(session.awaitsSketches)
        assertEquals(Selection.Empty, session.view.selection)
    }

    @Test
    fun everyProfileCommandPicksThroughTheTowerInDepthOrderAndHonoursBothEyes() {
        SketchCommands.SWEEPS.forEach { command ->
            assertTrue(workspace.runCommand(command))
            assertTrue(regionsShown(session), command)
            assertTrue(curvesShown(session), command)
            val camera = session.view.camera
            val at = session.atTower()
            fun pick() = waitingRegionUnder(session, camera, image, at, null)
            assertTrue(shown().containsAll(listOf(inside, foot)))
            assertEquals(listOf(middle, low), regionsUnder(session, camera, image, at))
            assertEquals(middle, pick(), command)
            session.view.setHidden(Showing(sketches = setOf(inside)), true)
            assertFalse(inside in shown())
            assertEquals(low, pick(), command)
            session.view.setHidden(Showing(sketches = setOf(foot)), true)
            assertFalse(foot in shown())
            assertNull(pick(), command)
            session.view.select(Selection.Feature(foot))
            assertEquals(Selection.Empty, session.view.selection)
            session.cancelWaiting()
            session.view.setHidden(Showing(sketches = setOf(inside, foot)), false)
        }
    }

    @Test
    fun editingEachToolPicksAnotherSketchWithoutCarryingOverTheOldRegionNames() {
        val start = ProfileDefinition.Sketched(top, listOf(high))
        val path = lines(listOf(0.0 to 0.0, 0.0 to 40.0)).copy(plane = SketchPlane.XZ)
        val (part, along) = made.first.adding("path", SketchFeature(path))
        val tools = listOf(
            ExtrudeFeature(start, "5 mm"),
            RevolveFeature(start),
            SweepFeature(start, PathReference.Curves(along, path.curves.map { it.id })),
            LoftFeature(listOf(start, ProfileDefinition.Sketched(base, listOf(hub)))),
        )
        tools.forEach { tool ->
            val (drawing, feature) = part.adding("edited", tool)
            val edit = Session(drawing, "editing")
            edit.view.enter(null, feature)
            edit.view.camera = session.view.camera
            val camera = edit.view.camera
            val at = edit.atTower()
            fun pick() = regionUnder(edit, feature, camera, image, at)
            assertTrue(regionsShown(edit) && curvesShown(edit))
            assertTrue(edit.sketchesShown(camera, image).containsAll(listOf(inside, foot)))
            assertEquals(middle, pick())
            edit.view.setHidden(Showing(sketches = setOf(inside)), true)
            assertEquals(low, pick())
            val input = assertNotNull(edit.inputAt(feature, Under(null, region = pick())))
            edit.toggleInput(feature, input)
            val expected = ProfileDefinition.Sketched(foot, listOf(low.region))
            val order = edit.profileOrder()
            if (tool is LoftFeature) assertTrue(expected in order) else assertEquals(listOf(expected), order)
            edit.view.setHidden(Showing(sketches = setOf(foot)), true)
            assertFalse(foot in edit.sketchesShown(camera, image))
            assertNull(pick())
            assertNull(edit.inputAt(feature, Under(null, region = low)))
            assertEquals(order, edit.profileOrder())
            assertTrue(edit.profileOutlines(order)[order.indexOf(expected)].isEmpty())
        }
    }

    @Test
    fun profilesSeenOneBehindAnotherHaveSeparateNumbersEvenWithAHiddenProfileBetweenThem() {
        val at = session.atTower()
        val diameter = 22
        val labels = badgesApart(listOf(at, null, at), diameter)
        assertEquals(at, labels.first())
        assertNull(labels[1])
        assertTrue((assertNotNull(labels.last()) - at).getDistance() >= diameter)
    }

    @Test
    fun hidingAndRestoringAProfileKeepsTheEditedOrderAndItsNumbers() {
        assertTrue(workspace.runCommand(SketchCommands.LOFT))
        session.pickWaitingRegion(low)
        val first = ProfileDefinition.Sketched(foot, listOf(low.region))
        assertEquals(listOf(first), session.profileOrder())
        session.pickWaitingRegion(middle)
        val (id, loft) = loft()
        val reversed = loft.profiles.reversed()
        session.update(id) { it.copy(definition = loft.copy(profiles = reversed)) }
        val eye = Showing(sketches = setOf(inside))
        session.view.setHidden(eye, true)
        assertEquals(reversed, session.profileOrder())
        val outlines = session.profileOutlines(session.profileOrder())
        assertTrue(outlines.first().isEmpty())
        assertEquals(0.0, outlines.last().first().z)
        session.view.setHidden(eye, false)
        assertEquals(listOf(5.0, 0.0), session.profileOutlines(session.profileOrder()).map { it.first().z })
    }

    @Test
    fun aSketchWhoseEyeIsOffIsNeitherDrawnNorPicked() = uiTest {
        starts(SketchCommands.LOFT)
        val row = hasAnyAncestor(hasTestTag(VOLUME_ROW) and hasAnyDescendant(hasText("shared")))
        session.view.setHidden(Showing(sketches = setOf(base)), true)
        waitForIdle()
        assertFalse(base in shown())
        assertTrue(top in shown())
        clicks(30.0, 10.0)
        assertTrue(regionsPicked(session.view.selection).isEmpty(), "${session.view.selection}")
        onNode(hasContentDescription("Show") and row, useUnmergedTree = true).performClick()
        waitForIdle()
        assertTrue(base in shown(), "shown again")
    }

    @Test
    fun aHeldPressListsWhatTheToolTakesAndPicksOnlyWhatIsChosen() = uiTest {
        starts(SketchCommands.LOFT)
        holds(30.0, 10.0)
        assertEquals(listOf("Region of shared", "Top face of block", "Bottom face of block"), listed())
        assertEquals(Selection.Empty, session.view.selection, "letting go picks nothing: the list asks which")
        onNodeWithTag("$THROUGH:2").performClick()
        waitForIdle()
        assertEquals("Bottom face of block", describe(session, session.view.selection))
        assertNull(session.view.through)
        holds(30.0, 10.0)
        onNodeWithTag("$THROUGH:0").performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(Input.Region(base, right), session.view.regionHovered, "pointed at, it is lit")
        onNodeWithTag("$THROUGH:0").performClick()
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
        onNodeWithTag("$THROUGH:${session.view.through?.picks.orEmpty().size}").performClick()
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
        onNodeWithTag("$THROUGH:$at").performMouseInput {
            moveTo(center)
            moveBy(Offset(1f, 0f))
        }
        waitForIdle()
        assertEquals(SketchPlace.OnPlane(OriginPlane.XY), session.view.sketch.aimed, "lit where it is")
        onNodeWithTag("$THROUGH:$at").performClick()
        waitForIdle()
        assertNotNull(session.view.sketch.feature, "chosen, the sketch starts there")
    }
}

// Longer than a double click, and than a long press.
private const val APART = 2_000L
private const val HELD = 1_000L
