package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.host.OverPlace
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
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
        assertEquals(listOf("boss"), texts(ELEMENT_ROW))
        assertEquals(listOf("plate extrude", "slots extrude"), texts(VOLUME_ROW), "the boss stands folded")
        onNodeWithContentDescription("Unfold").performClick()
        assertEquals(listOf("disc extrude", "bore extrude", "plate extrude", "slots extrude"), texts(VOLUME_ROW))
        onNodeWithContentDescription("Edit").performClick()
        assertEquals(ElementId("E1"), bracket.view.editing)
        onNodeWithTag(EDITING_PATH).assertExists()
        // The tree stands as it did; the context only dims what is outside it (regression case 697).
        assertEquals(listOf("disc extrude", "bore extrude", "plate extrude", "slots extrude"), texts(VOLUME_ROW), "the tree unchanged")
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag(EDITING_PATH))).performClick()
        assertEquals(null, bracket.view.editing, "the path goes back to the part")
        onNodeWithTag(EDITING_PATH).assertDoesNotExist()
    }

    @Test
    fun eachLevelOfTheEditingPathIsMarkedAsWhatItIsSoRepeatedNamesReadApart() = uiTest {
        // The document titled as its element is named, as an imported part's levels often are (regression case 302).
        val bracket = Session(BracketModel.document(), "boss")
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        bracket.view.enter(ElementId("E1"))
        waitForIdle()
        val marked = SemanticsMatcher("marked with its level") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it in PATH_LEVELS }
        }
        val levels = onAllNodes(hasAnyAncestor(hasTestTag(EDITING_PATH)) and marked)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(PATH_LEVELS, levels)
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
        onNode(hasContentDescription("Fold") and hasAnyAncestor(hasTestTag(ASSEMBLY_ROW))).performClick()
        waitForIdle()
        assertEquals(0, held(), "folded, its part is not listed")
        onNode(hasContentDescription("Unfold") and hasAnyAncestor(hasTestTag(ASSEMBLY_ROW))).performClick()
        waitForIdle()
        assertEquals(1, held(), "opened again")
    }

    @Test
    fun aPlusOnTheElementsHeaderAddsAPartOrAnAssemblyAndNeitherIsInTheMenu() = uiTest {
        val shown = workspace()
        setContent { DittoScreen(shown) }
        onNode(hasContentDescription(ADD) and hasAnyAncestor(hasTestTag("$PANEL:Elements"))).performClick()
        waitForIdle()
        onNodeWithText(ADD_PART_TITLE).assertExists()
        onNodeWithText(ADD_ASSEMBLY_TITLE).assertExists()
        onNode(hasTestTag(ADD_MENU)).assertExists()
        onNodeWithText(ADD_ASSEMBLY_TITLE).performClick()
        waitForIdle()
        val front = checkNotNull(shown.front)
        assertEquals(listOf(ASSEMBLY), front.document.assemblies.map { it.name }, "an assembly of the document, not an element")
        onNode(hasTestTag(ASSEMBLY_ROW)).assertExists()
        onNode(hasContentDescription("New drawing") and hasAnyAncestor(hasTestTag("$PANEL:Elements"))).assertDoesNotExist()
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
        onNodeWithContentDescription("Back to Part 1", substring = true).performClick()
        assertEquals(null, bracket.view.editing, "the way back out stays")
    }

    @Test
    fun thePartsNameIsShownOnceOnItsTabAndThePanelsAreTitledByWhatTheyShow() = uiTest {
        val workspace = workspace()
        workspace.front!!.let { it.view.select(Selection.Part(it.active)) }
        setContent { DittoScreen(workspace) }
        onAllNodesWithText(SampleModel.TITLE).assertCountEquals(1)
        onNode(hasText("Elements") and hasAnyAncestor(hasTestTag("$PANEL:Elements"))).assertExists()
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag("$PANEL_TITLE:Inspector"))).assertExists()
    }

    @Test
    fun aPanelTooShortForWhatItHoldsShowsThatThereIsMoreBelowAndScrollsToIt() = uiTest {
        val workspace = workspace()
        val many = (1..30).fold(workspace.front!!.part) { part, n -> part.withParameter("length$n", "$n mm") }
        workspace.front!!.change(many)
        workspace.front!!.let { it.view.select(Selection.Part(it.active)) }
        setContent { DittoScreen(workspace) }
        onAllNodesWithContentDescription("Scroll up").assertCountEquals(0)
        onNodeWithContentDescription("Scroll down").performClick()
        waitForIdle()
        onNodeWithContentDescription("Scroll up").assertExists()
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
        val bar = onNodeWithTag(CREATE_BAR).getBoundsInRoot()
        assertTrue(status.right <= bar.left, "the status ends at ${status.right}, the bar starts at ${bar.left}")
    }

    @Test
    fun selectingACutShowsItsDefinitionAndASwitchForEachVolumeItCuts() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        onAllNodesWithTag(VOLUME_ROW)[2].performClick()
        assertEquals(Selection.Feature(FeatureId("F3")), workspace.front?.view?.selection)
        onNodeWithTag("$ACTS_ON:F1").assertIsOn()
        onNodeWithTag("$ACTS_ON:F2/block").assertIsOn()
        onNodeWithTag("$NUMBER_FIELD:Radius").assertTextContains("hole", substring = true)
        onNodeWithTag("$NUMBER_FIELD:Radius").assertTextContains(drawn("= 8 mm"), substring = true)
    }

    @Test
    fun theNumberFieldChecksAsItIsTypedAndTakesTheDefinitionOnlyOnEnter() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        val radius = onNodeWithTag("$NUMBER_FIELD:Radius")
        radius.performTextReplacement("hole +")
        onNodeWithText("hole +").assertExists()
        assertEquals("hole", circle(session).radius, "nothing is taken while it does not check")
        radius.performTextReplacement("10")
        radius.assertTextContains(drawn("= 10 mm"), substring = true)
        radius.performTextReplacement("90 deg")
        onNodeWithText("this is an angle; a length is wanted").assertExists()
        radius.performTextReplacement("hole / 2 + 1 mm")
        radius.assertTextContains(drawn("= 5 mm"), substring = true)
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
        onNodeWithTag("$NUMBER_FIELD:Distance").performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isEmpty(), "H typed into a field hides nothing")
        onNodeWithTag("$NUMBER_FIELD:Distance").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "a key with Ctrl reaches the keymap from a field")
    }

    @Test
    fun aPanelsTitleBarFoldsItOnAClickAndCarriesItOnADragToFloatOrDockAndWhereItIsIsKept() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        setContent { DittoScreen(workspace) }
        val title = onNodeWithTag("$PANEL_TITLE:${Panel.ELEMENTS.title}")
        title.performClick()
        assertEquals("left,collapsed,272", preferences["panel.elements"], "a click on the title bar folds it")
        title.performClick()
        assertEquals("left,open,272", preferences["panel.elements"], "and opens it again")
        // A click with a little shake in it is still a click: the title bar holds still within its dead zone.
        title.performMouseInput {
            press()
            moveBy(Offset(3f, 2f))
            release()
        }
        waitForIdle()
        assertEquals("left,collapsed,272", preferences["panel.elements"], "a shaky click folds it and moves nothing")
        title.performClick()
        // Carried into the middle, it floats where it is let go.
        title.performMouseInput {
            press()
            moveBy(Offset(300f, 150f))
            release()
        }
        waitForIdle()
        val floating = checkNotNull(workspace.panels[Panel.ELEMENTS].at) { "it floats" }
        assertTrue(floating.x > 200.dp && floating.y > 100.dp, "where it was let go: $floating")
        // Carried to the far edge, it docks there.
        title.performMouseInput {
            press()
            moveBy(Offset(5000f, 0f))
            release()
        }
        waitForIdle()
        assertEquals(OverPlace(PanelSide.RIGHT, collapsed = false, width = 272.dp), workspace.panels[Panel.ELEMENTS])
        assertEquals(workspace.panels[Panel.ELEMENTS], Workspace(checkNotNull(workspace.front), preferences).panels[Panel.ELEMENTS], "kept")
        onAllNodesWithContentDescription("Move to the left").assertCountEquals(0)
    }

    @Test
    fun panelsKeepTheOrderTheyAreDockedIn() {
        val preferences = RunPreferences()
        val places = dittoPanels(preferences)
        assertEquals(Panel.entries, places.order.map(Panel::of))
        places.move(Panel.INSPECTOR.over, Panel.ELEMENTS.over)
        assertEquals(listOf(Panel.INSPECTOR, Panel.ELEMENTS, Panel.GIT), places.order.map(Panel::of))
        assertEquals(listOf(Panel.INSPECTOR, Panel.ELEMENTS, Panel.GIT), dittoPanels(preferences).order.map(Panel::of), "kept")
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
        onNodeWithTag("$THROUGH:1").performMouseInput { moveTo(center) }
        assertEquals(selectionOf(listed[1]), session.view.pointing, "pointing at an entry lights it")
        onNodeWithTag("$THROUGH:1").performClick()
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
            onNodeWithTag("$THROUGH:$it").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        }
        assertEquals(names.distinct(), names, "no two rows read the same")
        assertTrue("Edge between top and front faces of plate" in names, "$names")
        val edge = listed.indexOfFirst { it is Pick.OnEdge }
        onNodeWithTag("$THROUGH:$edge").performClick()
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
        onNodeWithText("Orthographic").assertExists()
        onNodeWithText("Perspective").assertExists()
        onNodeWithText("Perspective with Ortho Faces").assertExists()
        // As compact as every other menu's rows.
        onNodeWithTag("$VIEW_MENU:RESET").assertHeightIsEqualTo(MENU_ITEM_HEIGHT)
        onNodeWithTag("$VIEW_MENU:${Projection.ORTHOGRAPHIC.name}").assertHeightIsEqualTo(MENU_ITEM_HEIGHT)
        onNodeWithTag("$VIEW_MENU:${Projection.ORTHOGRAPHIC.name}").performClick()
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection)
        assertTrue(session.view.camera.orthographic, "the view is parallel")
        session.view.frameAll()
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection, "framing keeps the choice")
        workspace.newDocument()
        assertEquals(Projection.ORTHOGRAPHIC, checkNotNull(workspace.front).view.camera.projection, "a new part takes the choice")
        // The lasting preferences are in Settings, View, not in the eye's menu (regression case 499), but for what the
        // view orbits about, which the menu keeps too (owner, 2026-11-19).
        onNodeWithTag(VIEW_MENU).performClick()
        listOf("Show only significant sizes", "Handles", "Smooth edges", "Selection through objects")
            .forEach { onNodeWithText(it).assertDoesNotExist() }
        onNodeWithText(ORBIT_TITLE).assertExists()
        ORBITS.forEach { (about, _) -> onNodeWithTag("$VIEW_MENU:$ORBIT_CHOICE:${about.name}").assertExists() }
        onNodeWithTag("$VIEW_MENU:$ORBIT_CHOICE:${OrbitAbout.CURSOR.name}").performClick()
        assertEquals(OrbitAbout.CURSOR, session.view.orbitAbout, "the menu sets what the view orbits about")
        onNodeWithTag(VIEW_MENU).performClick()
        onNodeWithTag("$VIEW_MENU:GRID").assertExists()
        val next = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        assertEquals(Projection.ORTHOGRAPHIC, checkNotNull(next.front).view.camera.projection, "the choice is kept between runs")
        assertTrue(session.view.grid, "the grid shows at first")
        onNodeWithTag("$VIEW_MENU:GRID").performClick()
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).assertIsFocused()
        onNodeWithText("Ctrl+T").assertExists()
        // The palette lists more commands than it shows at once: one further down found by typing it.
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("Frame")
        onNodeWithText("Frame all").assertExists()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Escape) }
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).assertIsFocused()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("Preferences")
        onAllNodesWithText("Preferences", useUnmergedTree = true).filterToOne(hasSetTextAction().not()).assertExists()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(!workspace.paletteOpen)
    }

    @Test
    fun aCommandRunFromThePaletteActsOnThePartInFront() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("new document")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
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
        onNodeWithContentDescription("$START_TITLE:", substring = true).performClick()
        waitForIdle()
        assertEquals(Tab.Start, workspace.shown)
        onAllNodesWithTag(START_CHOICE)[0].performClick()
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
        assertTrue(onAllNodesWithTag(START_CHOICE).fetchSemanticsNodes().isNotEmpty(), "the start page shows")
        val start = onNodeWithContentDescription("$START_TITLE:", substring = true)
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("slots")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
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
        onNodeWithTag("$NUMBER_FIELD:Radius").performKeyInput { pressKey(Key.Escape) }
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Escape) }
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
        val elementsBefore = onAllNodesWithText(Panel.ELEMENTS.title).fetchSemanticsNodes().size
        val inspectorBefore = onAllNodesWithText(Panel.INSPECTOR.title).fetchSemanticsNodes().size
        onNodeWithContentDescription(HOST_MENU, substring = true).performClick()
        onNodeWithText("Export…").assertExists()
        onNodeWithText("Ctrl+P").assertExists()
        // The host's New, Open, Save and Close stand for dittoCAD's own: none of them twice.
        onNodeWithText("New document").assertDoesNotExist()
        onNodeWithText("Close tab").assertDoesNotExist()
        // Panels fold from their own title bars, not from the app menu.
        assertEquals(elementsBefore, onAllNodesWithText(Panel.ELEMENTS.title).fetchSemanticsNodes().size, "no Elements toggle in menu")
        assertEquals(inspectorBefore, onAllNodesWithText(Panel.INSPECTOR.title).fetchSemanticsNodes().size, "no Inspector toggle in menu")
        assertEquals(null, dittoHostSettings(null, dittoProgram("dittocad") { workspace }).overPanels)
    }
}

/** What the host's menu button is described as, first. */
private const val HOST_MENU = "The menu"

// A window narrower than the tests' own, where the bar is widest against the status.
private val NARROW_WIDTH = 700.dp
private val NARROW_HEIGHT = 600.dp

/** What the editing path marks its first levels as (regression case 302); the document is on its tab, not here. */
private val PATH_LEVELS = listOf("Part", "Element")
