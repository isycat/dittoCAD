package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import dittocad.viewport.Projection
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the window shows of the sample model, driven as a user would, off-screen. */
@OptIn(ExperimentalTestApi::class)
class WindowContentTest {
    private fun workspace() = Workspace(Session(SampleModel.document(), SampleModel.TITLE))

    private fun ComposeUiTest.texts(tag: String) =
        onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text } }

    @Test
    fun theElementsPanelShowsWhatThePartIsComposedOfAndOpensAnElementInPlace() = uiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        assertEquals(listOf("boss element"), texts(ELEMENT_ROW))
        assertEquals(listOf("plate extrude", "slots extrude"), texts(VOLUME_ROW), "the boss stands folded")
        onNode(rowButton("Unfold")).performClick()
        assertEquals(listOf("disc extrude", "bore extrude", "plate extrude", "slots extrude"), texts(VOLUME_ROW))
        onNode(rowButton("Edit")).performClick()
        assertEquals(ElementId("E1"), bracket.view.editing)
        onNodeWithTag(EDITING_PATH).assertExists()
        // The tree stands as it did; the context only dims what is outside it (regression case 697).
        assertEquals(listOf("disc extrude", "bore extrude", "plate extrude", "slots extrude"), texts(VOLUME_ROW), "the tree unchanged")
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag(EDITING_PATH))).performClick()
        assertEquals(null, bracket.view.editing, "the path goes back to the part")
        onNodeWithTag(EDITING_PATH).assertDoesNotExist()
    }

    @Test
    fun aClickOnAnAssemblysChevronFoldsWhatItHoldsAndAnotherOpensIt() = uiTest {
        val shown = workspace()
        val session = checkNotNull(shown.front)
        val (added, sub) = session.document.addingAssembly("Sub")
        session.changeDocument(added.addingPart("Held").let { (two, part) -> two.movingPart(part, sub) })
        setContent { DittoScreen(shown) }
        waitForIdle()
        val held = { onAllNodes(hasText("Held") and hasAnyAncestor(hasTestTag(ELEMENTS_LIST))).fetchSemanticsNodes().size }
        assertEquals(1, held(), "an assembly stands open")
        onNode(rowButton("Fold") and hasAnyAncestor(hasTestTag(ASSEMBLY_ROW))).performClick()
        waitForIdle()
        assertEquals(0, held(), "folded, its part is not listed")
        onNode(rowButton("Unfold") and hasAnyAncestor(hasTestTag(ASSEMBLY_ROW))).performClick()
        waitForIdle()
        assertEquals(1, held(), "opened again")
    }

    @Test
    fun aPlusOnTheElementsHeaderAddsAPartOrAnAssemblyAndNeitherIsInTheMenu() = uiTest {
        val shown = workspace()
        setContent { DittoScreen(shown) }
        onNodeWithTag(ADD_BUTTON).performClick()
        waitForIdle()
        onNodeWithText(ADD_PART_TITLE).assertExists()
        onNodeWithText(ADD_ASSEMBLY_TITLE).assertExists()
        onNode(hasTestTag("$ADD_MENU:0")).assertExists()
        onNodeWithText(ADD_ASSEMBLY_TITLE).performClick()
        waitForIdle()
        val front = checkNotNull(shown.front)
        assertEquals(listOf(ASSEMBLY), front.document.assemblies.map { it.name }, "an assembly of the document, not an element")
        onNode(hasTestTag(ASSEMBLY_ROW)).assertExists()
        onNodeWithContentDescription("New drawing").assertDoesNotExist()
        onNodeWithContentDescription(HOST_MENU, substring = true).performClick()
        waitForIdle()
        // The hamburger holds files and the app alone.
        onNodeWithText("Add part").assertDoesNotExist()
        onNodeWithText("New drawing").assertDoesNotExist()
    }

    @Test
    fun theEditingPathDoesNotRepeatTheDocumentsNameItsTabShows() = uiTest {
        val bracket = Session(BracketModel.document(), "bracket file")
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        bracket.view.enter(ElementId("E1"))
        waitForIdle()
        onNode(hasText("bracket file") and hasAnyAncestor(hasTestTag(EDITING_PATH))).assertDoesNotExist()
        onAllNodesWithText("bracket file").assertCountEquals(1)
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag(EDITING_PATH))).performClick()
        assertEquals(null, bracket.view.editing, "its first step is the way back out")
    }

    @Test
    fun thePartsNameIsShownOnceOnItsTabAndThePanelsAreTitledByWhatTheyShow() = uiTest {
        val workspace = workspace()
        workspace.front!!.let { it.view.select(Selection.Part(it.active)) }
        setContent { DittoScreen(workspace) }
        onAllNodesWithText(SampleModel.TITLE).assertCountEquals(1)
        onNodeWithText("Elements").assertExists()
        onNode(inspectorTitled("Part 1")).assertExists()
    }

    @Test
    fun aPanelTooShortForWhatItHoldsScrollsToTheRest() = uiTest {
        val workspace = workspace()
        val many = (1..30).fold(workspace.front!!.part) { part, n -> part.withParameter("length$n", "$n mm") }
        workspace.front!!.change(many)
        workspace.front!!.let { it.view.select(Selection.Part(it.active)) }
        setContent { DittoScreen(workspace) }
        val last = onNodeWithTag("$PARAMETER_ROW:length30")
        last.assertIsNotDisplayed()
        last.performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theStatusLineSaysTheEvaluationTime() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onNodeWithTag(STATUS_LINE).assertExists()
        onNodeWithText("Evaluated in", substring = true).assertExists()
    }

    @Test
    fun theStatusEndsBeforeTheActionBarHoweverWideTheBarGrowsInANarrowWindow() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { Box(Modifier.size(NARROW_WIDTH, NARROW_HEIGHT)) { DittoScreen(workspace) } }
        // A face picked: the bar holds what can be made and all the face's actions, and the status names the face.
        session.view.select(session.scene.faces.first { it.body == "F1" })
        waitForIdle()
        val status = onNodeWithTag(STATUS_LINE).getBoundsInRoot()
        val buttons = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SELECTION_ACTIONS)))
        val bar = List(buttons.fetchSemanticsNodes().size) { buttons[it].getBoundsInRoot() }
        val starts = bar.minOf { it.left }
        val frame = onNodeWithTag(SELECTION_ACTIONS).onChildren().fetchSemanticsNodes().map { it.boundsInRoot }
        val top = frame.minOf { it.top }.dp
        val first = frame.minOf { it.left }.dp
        assertTrue(status.right > status.left && (status.right <= first || status.bottom <= top), "the status $status clears $frame")
        // What finds no room goes under More: nothing of the bar is cut off at either side.
        assertTrue(starts >= 0.dp, "the bar starts at $starts")
        assertTrue(bar.maxOf { it.right } <= NARROW_WIDTH, "the bar ends at ${bar.maxOf { it.right }}")
        val eye = onNodeWithTag(VIEW_MENU).getBoundsInRoot()
        assertTrue(frame.maxOf { it.right }.dp <= eye.left || eye.bottom <= top, "the bar $frame clears the eye $eye")
    }

    @Test
    fun selectingACutShowsItsDefinitionAndASwitchForEachVolumeItCuts() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onAllNodesWithTag(VOLUME_ROW)[2].performClick()
        assertEquals(Selection.Feature(FeatureId("F3")), workspace.front?.view?.selection)
        onNode(switchOf("F1"), useUnmergedTree = true).assertIsOn()
        onNode(switchOf("F2/block"), useUnmergedTree = true).assertIsOn()
        onNodeWithTag("$NUMBER_FIELD:Radius").assert(hasText("hole") or hasAnyDescendant(hasText("hole")))
        onNode(reads("= 8 mm"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun theNumberFieldChecksAsItIsTypedAndTakesTheDefinitionOnlyOnEnter() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        val radius = numberField("Radius")
        radius.performTextReplacement("hole +")
        onNodeWithText("hole +").assertExists()
        assertEquals("hole", circle(session).radius, "nothing is taken while it does not check")
        radius.performTextReplacement("90 deg")
        onNodeWithText("this is an angle; a length is wanted").assertExists()
        radius.performTextReplacement("hole / 2 + 1 mm")
        radius.assertTextContains("hole / 2 + 1 mm")
        radius.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals("hole", circle(session).radius, "Escape puts the definition back")
        radius.performTextReplacement("hole / 2 + 1 mm")
        radius.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("hole / 2 + 1 mm", circle(session).radius, "the definition is kept as typed")
        assertTrue(session.canUndo)
    }

    private fun circle(session: Session) =
        ((session.part.feature(FeatureId("F3")).definition as ExtrudeFeature).profile as ProfileDefinition.Circle)

    @Test
    fun keysBoundWithoutAModifierLeaveTypingAlone() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        onNodeWithTag("$NUMBER_FIELD:Distance").performClick()
        numberField("Distance").performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isEmpty(), "H typed into a field hides nothing")
        numberField("Distance").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "a key with Ctrl reaches the keymap from a field")
    }

    @Test
    fun anEmptyPartOffersWhatToStartWithUntilDismissedOrStarted() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onNodeWithTag(START_LIST).assertDoesNotExist()
        workspace.newDocument()
        waitForIdle()
        onNodeWithTag(START_LIST).assertExists()
        onNodeWithText("Add box").performClick()
        waitForIdle()
        assertTrue(checkNotNull(workspace.front).part.features.isNotEmpty(), "a box is added")
        onNodeWithTag(START_LIST).assertDoesNotExist()
        workspace.newDocument()
        waitForIdle()
        onNodeWithContentDescription("Dismiss").performClick()
        onNodeWithTag(START_LIST).assertDoesNotExist()
    }

    @Test
    fun aPressHeldStillListsEveryFaceUnderItToPickOneThroughTheOthers() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        // Over the plate's top, which the bottom lies under.
        val pixel = checkNotNull(session.view.camera.project(dittocad.kernel.math.Vec3(20.0, 20.0, 20.0), size.width, size.height)).pixel
        view.performMouseInput {
            moveTo(Offset(pixel.x.toFloat(), pixel.y.toFloat()))
            press()
        }
        mainClock.advanceTimeBy(1_000)
        view.performMouseInput { release() }
        waitForIdle()
        val listed = checkNotNull(session.view.through).picks
        assertTrue(listed.size >= 2, "the top and what is under it: $listed")
        // Letting go is a click as any other (regression case 394): the top is picked, and the list stays to pick through.
        assertEquals(selectionOf(listed[0]), session.view.selection, "letting go picks what a click picks")
        heldRow(session, 1).performMouseInput {
            moveTo(center)
            moveBy(Offset(2f, 0f))
        }
        assertEquals(selectionOf(listed[1]), session.view.pointing, "pointing at an entry lights it")
        heldRow(session, 1).performClick()
        waitForIdle()
        assertEquals(selectionOf(listed[1]), session.view.selection, "a click picks the face behind")
        assertEquals(null, session.view.through)
    }

    @Test
    fun aPressHeldStillOnAnEdgeListsItsEdgeAndVerticesAndFacesEachNamedApart() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        // On the middle of the plate's top front edge (regression case 286).
        val pixel = checkNotNull(session.view.camera.project(dittocad.kernel.math.Vec3(35.0, 0.0, 20.0), size.width, size.height)).pixel
        view.performMouseInput {
            moveTo(Offset(pixel.x.toFloat(), pixel.y.toFloat()))
            press()
        }
        mainClock.advanceTimeBy(1_000)
        view.performMouseInput { release() }
        waitForIdle()
        val listed = checkNotNull(session.view.through).picks
        assertTrue(listed.any { it is Pick.OnEdge }, "the edge is listed: $listed")
        assertTrue(listed.any { it is Pick.OnFace }, "and the faces under it: $listed")
        assertTrue(
            listed.indexOfFirst {
                it is Pick.OnEdge
            } < listed.indexOfFirst { it is Pick.OnFace },
            "the edge before the faces: $listed",
        )
        val names = listed.indices.map {
            heldRow(session, it).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        }
        assertEquals(names.distinct(), names, "no two rows read the same")
        assertTrue("Edge between top and front faces of plate" in names, "$names")
        val edge = listed.indexOfFirst { it is Pick.OnEdge }
        heldRow(session, edge).performClick()
        waitForIdle()
        assertEquals(selectionOf(listed[edge]), session.view.selection, "a click picks the edge")
    }

    @Test
    fun aPickedFaceNamesWhatMadeItAsALinkThatSelectsItAndRenamesNothing() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        session.view.select(session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        setContent { DittoScreen(workspace) }
        onAllNodes(androidx.compose.ui.test.hasSetTextAction() and hasText("plate")).assertCountEquals(0)
        onNodeWithTag(MADE_BY).performClick()
        waitForIdle()
        assertEquals(Selection.Feature(dittocad.model.document.FeatureId("F1")), session.view.selection)
    }

    @Test
    fun anInfiniteExtentAndAnAddingTypeNeverCollide() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val plate = dittocad.model.document.FeatureId("F1")
        session.view.select(Selection.Feature(plate))
        setContent { DittoScreen(workspace) }
        onNodeWithText("Infinite").performClick()
        waitForIdle()
        val cut = session.part.feature(plate).definition as dittocad.model.document.ExtrudeFeature
        assertTrue(cut.operation is dittocad.model.document.Operation.Cut, "an infinite plate cuts: ${cut.operation}")
        assertTrue(session.evaluation.problems.none { "without end" in it.message }, "${session.evaluation.problems}")
    }

    @Test
    fun theEyeAtTheStatusLinesEndChoosesHowViewsProjectAndKeepsTheChoice() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        assertEquals(Projection.PERSPECTIVE_WITH_ORTHO_FACES, session.view.camera.projection, "the default")
        onNodeWithTag(VIEW_MENU).performClick()
        onNodeWithText(PROJECTION_TITLE).performClick()
        onNodeWithText("Orthographic").assertExists()
        onNodeWithText("Perspective").assertExists()
        onNodeWithText("Perspective with Ortho Faces").assertExists()
        onNodeWithText("Orthographic").performClick()
        waitForIdle()
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection)
        assertTrue(session.view.camera.orthographic, "the view is parallel")
        session.view.frameAll()
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection, "framing keeps the choice")
        workspace.newDocument()
        assertEquals(Projection.ORTHOGRAPHIC, checkNotNull(workspace.front).view.camera.projection, "a new part takes the choice")
        // The lasting preferences are in Settings, View, not in the eye's menu (regression case 499), but for what the
        // view orbits about, which the menu keeps too.
        onNodeWithTag(VIEW_MENU).performClick()
        listOf("Show only significant sizes", "Handles", "Smooth edges", "Selection through objects")
            .forEach { onNodeWithText(it).assertDoesNotExist() }
        onNodeWithText(ORBIT_TITLE).performClick()
        ORBITS.forEach { (_, title) -> onNodeWithText(title).assertExists() }
        onNodeWithText(ORBITS.first { it.first == OrbitAbout.CURSOR }.second).performClick()
        waitForIdle()
        assertEquals(OrbitAbout.CURSOR, session.view.orbitAbout, "the menu sets what the view orbits about")
        // A tick leaves the menu open, for the next.
        onNodeWithText(Language.spoken.grid()).assertExists()
        val next = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        assertEquals(Projection.ORTHOGRAPHIC, checkNotNull(next.front).view.camera.projection, "the choice is kept between runs")
        assertTrue(session.view.grid, "the grid shows at first")
        onNodeWithText(Language.spoken.grid()).performClick()
        waitForIdle()
        assertTrue(!session.view.grid, "the eye menu hides it")
        assertTrue(
            !checkNotNull(Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences).front).view.grid,
            "and that is kept",
        )
    }

    @Test
    fun thePaletteOpensWithItsFieldFocusedAndEscapeClosesIt() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.searchEverything()
        waitForIdle()
        assertTrue(workspace.paletteOpen)
        onNode(paletteField()).assertIsFocused()
        assertTrue(onAllNodesWithText("Ctrl").fetchSemanticsNodes().size > 1, "each with its keys")
        // The palette lists more commands than it shows at once: one further down found by typing it.
        onNode(paletteField()).performTextInput("Frame")
        onNodeWithText("Frame all").assertExists()
        onNode(paletteField()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "Escape clears what is typed first")
        onNode(paletteField()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(!workspace.paletteOpen, "Escape closes the palette")
    }

    /** One quick search: the host's search box opens the palette, which finds what the host's own would find too. */
    @Test
    fun theHostsSearchIsThePaletteAndFindsTheHostsCommands() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onNodeWithText("Search").performClick()
        waitForIdle()
        assertTrue(workspace.paletteOpen, "the search box opens the palette")
        onNode(paletteField()).assertIsFocused()
        onNode(paletteField()).performTextInput("Preferences")
        onAllNodesWithText("Preferences", useUnmergedTree = true).filterToOne(hasSetTextAction().not()).assertExists()
        repeat(2) { onNode(paletteField()).performKeyInput { pressKey(Key.Escape) } }
        waitForIdle()
        assertTrue(!workspace.paletteOpen)
    }

    @Test
    fun aCommandRunFromThePaletteActsOnThePartInFront() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        onNode(paletteField()).performTextInput("new document")
        onNode(paletteField()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2, workspace.documents.size, "New document ran")
        assertTrue(!workspace.paletteOpen)
    }

    @Test
    fun theStartCardIsGoneWhileANewSketchStartedFromItWaitsForItsPlane() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.newDocument()
        waitForIdle()
        onNode(hasText("New sketch") and hasAnyAncestor(hasTestTag(START_LIST))).performClick()
        waitForIdle()
        val view = checkNotNull(workspace.front).view
        assertTrue(view.sketch.placing, "the new sketch waits for its plane")
        onNodeWithTag(START_LIST).assertDoesNotExist()
        view.sketch.place(false)
        waitForIdle()
        onNodeWithTag(START_LIST).assertExists()
    }

    @Test
    fun theHostsStartShowsTheStartPageAndANewPartOpensBesideIt() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onNodeWithContentDescription(START_TITLE).performClick()
        waitForIdle()
        assertEquals(Tab.Start, workspace.shown)
        onNodeWithText(Language.spoken.oneEmptyPart()).performClick()
        assertEquals(3, workspace.tabs.size, "the part opens in a tab of its own")
        assertEquals(Tab.Start, workspace.tabs.first(), "the start page's tab stays")
        assertEquals(listOf(SampleModel.TITLE, "Untitled"), workspace.documents.map { it.title })
    }

    @Test
    fun theStartIsTheHostsIconAloneAndHasNoCloseButton() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.openStart()
        waitForIdle()
        assertTrue(onAllNodesWithText(Language.spoken.oneEmptyPart()).fetchSemanticsNodes().isNotEmpty(), "the start page shows")
        val start = onNodeWithContentDescription(START_TITLE)
        start.assertExists()
        onNodeWithContentDescription("Close $START_TITLE").assertDoesNotExist()
        assertTrue(start.fetchSemanticsNode().boundsInRoot.width <= with(density) { 64.dp.toPx() }, "icon-sized")
        assertFalse(workspace.runCommand(Commands.CLOSE_TAB), "Close tab does not run on it")
        assertEquals(Tab.Start, workspace.tabs.first(), "Ctrl+W leaves it")
    }

    @Test
    fun keysAreReboundOnTheHostsKeysPageByPressingThemAnyKeysAmongThem() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.openSettings()
        waitForIdle()
        onNodeWithText("Keyboard").performClick()
        waitForIdle()
        val frameAll = "${CadKeys.CONTEXT.id}/${Commands.FRAME_ALL}"
        onNodeWithTag("keys $frameAll F", useUnmergedTree = true).performScrollTo().performClick()
        onNodeWithText("Press the keys…").performKeyInput {
            pressKey(Key.G)
            pressKey(Key.Enter)
        }
        waitForIdle()
        assertEquals("G", workspace.keymap.keysFor(Commands.FRAME_ALL))
        assertTrue(!workspace.keymap.keymap.shipped, "Standard is shipped: the change is made in a copy of the person's own")
        // Keys the window runs commands from are recorded too, as nothing else hears them while the page has the keyboard.
        onNodeWithTag("keys $frameAll G", useUnmergedTree = true).performClick()
        onNodeWithText("Press the keys…").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.T) }
            pressKey(Key.Enter)
        }
        waitForIdle()
        assertEquals("Ctrl+T", workspace.keymap.keysFor(Commands.FRAME_ALL))
        assertEquals(null, workspace.keymap.keysFor(Commands.NEW_TAB), "taken from New tab, which the page says")
        assertTrue(
            onAllNodesWithTag("keys $frameAll Ctrl+T", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
            "and the keys page is still open, no new tab opened",
        )
    }

    @Test
    fun closingAPartWithChangesAsksWhatBecomesOfThemFirst() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.setParameter("hole", "6 mm")
        assertTrue(workspace.runCommand(Commands.CLOSE_TAB))
        waitForIdle()
        onNodeWithTag(CONFIRMATION).assertExists()
        onNodeWithText("Save").assertDoesNotExist()
        onNodeWithText("Cancel").performClick()
        assertEquals(Tab.Part(session), workspace.shown, "cancelling keeps the tab")
        assertTrue(workspace.runCommand(Commands.CLOSE_TAB))
        onNodeWithText("Don't save").performClick()
        assertTrue(workspace.tabs.single() is Tab.Start)
    }

    @Test
    fun thePaletteFindsThePartsFeaturesAndLeavesAnElementToSelectOneOutsideIt() = uiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(bracket)
        setContent { DittoScreen(workspace) }
        bracket.view.enter(ElementId("E1"))
        workspace.paletteOpen = true
        onNode(paletteField()).performTextInput("slots")
        onNode(paletteField()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(Selection.Feature(FeatureId("F4")), bracket.view.selection)
        assertEquals(null, bracket.view.editing, "the slots are the part's own, outside the boss")
    }

    @Test
    fun keysReachTheKeymapBeforeAnythingIsFocusedAndAfterAFieldIsLeft() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "Ctrl+Space opens the palette with no field focused")
        workspace.paletteOpen = false
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        numberField("Radius").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isNotEmpty(), "H hides the selection's bodies once the field has let the keyboard go")
    }

    @Test
    fun keysReachTheKeymapAfterThePaletteClosesAndARowIsClicked() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        onNode(paletteField()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(workspace.paletteOpen)
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block", substring = true)).performClick()
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isNotEmpty(), "H hides the clicked row's volume, the palette gone")
        // A button clicked keeps the keyboard no more than a row: Ctrl+Space opens the palette, not the button again.
        val features = session.part.features.size
        // A corner picked, the action bar's Point at vertex places a point at it at once, opening nothing to type in.
        val block = session.evaluation.solids.values.first()
        val corner = VertexKey(session.evaluation.solids.keys.first().value, block.edges.first().startVertex, emptySet())
        session.view.select(Selection.Vertices(listOf(corner)))
        waitForIdle()
        onNode(hasContentDescription("Point at vertex", substring = true)).performClick()
        waitForIdle()
        assertEquals(features + 1, session.part.features.size)
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen)
        assertEquals(features + 1, session.part.features.size, "the button was not clicked again")
    }

    @Test
    fun theMenuListsTheCommandsWithTheirKeysEachOnce() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        val elementsBefore = onAllNodesWithText(Language.spoken.elements()).fetchSemanticsNodes().size
        val inspectorBefore = onAllNodesWithText(Language.spoken.inspector()).fetchSemanticsNodes().size
        onNodeWithContentDescription(HOST_MENU, substring = true).performClick()
        onNodeWithText("Export…").assertExists()
        onNodeWithText("Ctrl+P").assertExists()
        // The host's New, Open, Save and Close stand for dittoCAD's own: none of them twice.
        onNodeWithText("New document").assertDoesNotExist()
        onNodeWithText("Close tab").assertDoesNotExist()
        // Panels fold from their own title bars, not from the app menu.
        assertEquals(
            elementsBefore,
            onAllNodesWithText(Language.spoken.elements()).fetchSemanticsNodes().size,
            "no Elements toggle in menu",
        )
        assertEquals(
            inspectorBefore,
            onAllNodesWithText(Language.spoken.inspector()).fetchSemanticsNodes().size,
            "no Inspector toggle in menu",
        )
        assertEquals(null, dittoHostSettings(null, dittoProgram("dittocad", NO_ICON) { workspace }).overPanels)
    }

    @Test
    fun aboutLeadsToTheLicencesOfWhatTheAppIsPackedWith() = uiTest {
        val workspace = workspace()
        val list = "\u001EFirst library\nFirst library (Someone)\nIts terms\n\u001ESecond library\nThe second's terms\n"
        setContent { DittoScreen(workspace, licences = { list }) }
        onNodeWithContentDescription(HOST_MENU, substring = true).performClick()
        onNodeWithText("About $APP_NAME").performClick()
        onNodeWithText("First library").assertDoesNotExist()
        onNodeWithText("Third-party licences").performClick()
        waitForIdle()
        onNodeWithText("Its terms", substring = true).assertExists()
        onNodeWithText("Second library").performClick()
        waitForIdle()
        onNodeWithText("The second's terms", substring = true).assertExists()
    }
}

/** What the host's menu button is described as, first. */
private const val HOST_MENU = "The menu"

// A window narrower than the tests' own, where the bar is widest against the status.
private val NARROW_WIDTH = 700.dp
private val NARROW_HEIGHT = 600.dp
