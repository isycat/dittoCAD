package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What every ditto app does alike, done in dittoCAD's own window: names of settings, menus, dialogs and what scrolls. */
@OptIn(ExperimentalTestApi::class)
class SharedBehaviourTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val files = object : DocumentFiles {
        override suspend fun pick(): OpenedFile? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm) = SavedFile(name, name)
    }
    private val workspace = Workspace(session, documentFiles = files)

    private fun ComposeUiTest.press(key: Key) {
        onAllNodes(isFocused(), useUnmergedTree = true).onLast().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun aSettingsNameCopiesItsValueAndPastesOneOverIt() = uiTest {
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        val rows = onAllNodes(
            SemanticsMatcher("a number's field") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$NUMBER_FIELD:") == true },
            useUnmergedTree = true,
        ).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].substringAfter(':') }
        val (from, to) = rows.distinct().filter {
            onAllNodes(hasText(it) and inInspector(), useUnmergedTree = true).fetchSemanticsNodes().size ==
                1
        }
        fun menuOf(name: String, item: String) {
            onNode(hasText(name) and inInspector(), useUnmergedTree = true).performMouseInput { click(center, MouseButton.Secondary) }
            waitForIdle()
            onNodeWithText(item).performClick()
            waitForIdle()
        }
        val steps = session.document
        menuOf(from, "Copy")
        assertEquals(steps, session.document)
        menuOf(to, "Paste")
        assertNotEquals(steps, session.document, "$from pasted over $to")
        session.undo()
        assertEquals(steps, session.document, "one step")
    }

    @Test
    fun f2RenamesAParameterWhoseRowHasTheKeyboard() = uiTest {
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        // Backwards from a parameter's value the keyboard comes to its row.
        typedIn(hasTestTag("$NUMBER_FIELD:thickness")).performMouseInput { click(center) }
        waitForIdle()
        onAllNodes(isFocused(), useUnmergedTree = true).onLast().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        waitForIdle()
        press(Key.F2)
        onNode(NAME_TYPED, useUnmergedTree = true).assertIsFocused()
    }

    @Test
    fun theArrowsGoThroughAMenusRowsEnterRunsTheLitOneAndEscapeClosesIt() = uiTest {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val before = session.part.features.size
        fun opened(): Int {
            onNodeWithContentDescription("model view").performMouseInput { click(Offset(4f, 4f), MouseButton.Secondary) }
            waitForIdle()
            val box = onNodeWithText("Add box").fetchSemanticsNode()
            return onAllNodes(hasClickAction()).fetchSemanticsNodes()
                .count {
                    it.root === box.root && it.boundsInRoot.left == box.boundsInRoot.left &&
                        it.boundsInRoot.top <= box.boundsInRoot.top
                }
        }
        repeat(opened()) { press(Key.DirectionDown) }
        press(Key.Escape)
        onNodeWithText("Add box").assertDoesNotExist()
        assertEquals(before, session.part.features.size, "Escape runs nothing")
        repeat(opened()) { press(Key.DirectionDown) }
        press(Key.Enter)
        onNodeWithText("Add box").assertDoesNotExist()
        assertEquals(before + 1, session.part.features.size, "Enter ran Add box")
    }

    private val second = Session(SampleModel.document(), "second")
    private val third = Session(SampleModel.document(), "third")

    /** The window with three documents, the third in front. */
    private fun ComposeUiTest.threeTabs() {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        for (more in listOf(second, third)) {
            workspace.open(Tab.Part(more))
            waitForIdle()
        }
        assertEquals(listOf(session, second, third), workspace.documents.toList())
    }

    private fun ComposeUiTest.onTab(title: String, act: MouseInjectionScope.() -> Unit) {
        onNode(hasText(title) and inTabs, useUnmergedTree = true).performMouseInput(act)
        waitForIdle()
    }

    /** Along the window's top, where the tabs are. */
    private val inTabs = SemanticsMatcher("in the title bar") { it.boundsInRoot.bottom <= 40f && it.boundsInRoot.height > 0f }

    private fun ComposeUiTest.keys(held: List<Key>, key: Key) {
        onAllNodes(isFocused(), useUnmergedTree = true).onLast().performKeyInput {
            held.forEach(::keyDown)
            pressKey(key)
            held.forEach(::keyUp)
        }
        waitForIdle()
    }

    @Test
    fun aTabComesForwardOnAClickAndClosesOnAMiddleClickAndFromItsMenu() = uiTest {
        threeTabs()
        onTab("second") { click(center) }
        assertEquals<Tab>(Tab.Part(second), workspace.shown)
        onTab("third") { click(center, MouseButton.Tertiary) }
        assertEquals(listOf(session, second), workspace.documents.toList(), "closed by a middle click")
        onTab("second") { click(center, MouseButton.Secondary) }
        onNodeWithText("Close").performClick()
        waitForIdle()
        assertEquals(listOf(session), workspace.documents.toList(), "closed from its menu")
    }

    @Test
    fun ctrlTabGoesByLastUseAndCtrlShiftTBringsTheLastClosedBack() = uiTest {
        threeTabs()
        onTab("sample model") { click(center) }
        keys(listOf(Key.CtrlLeft), Key.Tab)
        assertEquals<Tab>(Tab.Part(third), workspace.shown, "the one used before")
        onTab("third") { click(center, MouseButton.Tertiary) }
        assertEquals(2, workspace.documents.size)
    }

    @Test
    fun ctrlShiftTBringsTheFileClosedLastBack() = uiTest {
        val directory = Files.createTempDirectory(File("build/tmp").apply { mkdirs() }.toPath(), "reopen")
        val file = directory.resolve("plate.dittocad")
        Files.writeString(file, DocumentFormat.encode(session.document))
        val workspace = Workspace(session, documentFiles = DesktopFiles())
        setContent { DittoScreen(workspace) }
        checkNotNull(workspace.files).perform(FileRequest.OpenAt(file.toString()))
        waitForIdle()
        assertEquals(listOf("sample model", "plate"), workspace.documents.map { it.title })
        onTab("plate") { click(center, MouseButton.Tertiary) }
        assertEquals(listOf(session), workspace.documents.toList())
        keys(listOf(Key.CtrlLeft, Key.ShiftLeft), Key.T)
        settleUntil("the file open again") { workspace.documents.size == 2 }
        assertEquals("plate", workspace.front?.title)
        directory.toFile().deleteRecursively()
    }

    @Test
    fun tabsArePutInOrderByDragging() = uiTest {
        threeTabs()
        val to = onNode(hasText("sample model") and inTabs, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val from = onNode(hasText("third") and inTabs, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        onAllNodes(isRoot())[0].performMouseInput {
            moveTo(from.center)
            press()
            repeat(10) { moveBy(Offset((to.left - from.center.x) / 10, 0f)) }
            release()
        }
        waitForIdle()
        val order = listOf("sample model", "second", "third")
            .sortedBy { onNode(hasText(it) and inTabs, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left }
        assertEquals(listOf("third", "sample model", "second"), order)
    }

    @Test
    fun f6TakesTheKeyboardRoundTheWindowAndBack() = uiTest {
        val focused = object : WindowInfo {
            override val isWindowFocused = true
        }
        setContent { CompositionLocalProvider(LocalWindowInfo provides focused) { DittoScreen(workspace) } }
        waitForIdle()
        val stops = List(4) {
            press(Key.F6)
            // Long enough for the keyboard to have come home, had it been let go of.
            mainClock.advanceTimeBy(100)
            onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().last().boundsInRoot
        }
        assertTrue(stops[0].bottom <= 40f, "the title bar: $stops")
        assertTrue(workspace.at(Panel.ELEMENTS).contains(stops[1].center), "the elements: $stops")
        assertEquals(onNodeWithTag(APP_ROOT).fetchSemanticsNode().boundsInRoot, stops[2], "the view")
        assertEquals(stops[0], stops[3], "and round again")
    }

    @Test
    fun aClickBesideAPickedThingsSettingsClosesThem() = uiTest {
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        onNode(hasTestTag("$MATERIAL_FIELD:Material")).performClick()
        waitForIdle()
        onNodeWithTag(MATERIAL_POPUP).assertExists()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block", substring = true)).performClick()
        waitForIdle()
        onNodeWithTag(MATERIAL_POPUP).assertDoesNotExist()
    }

    @Test
    fun exportKeepsTabInsideIsDraggedByItsHeadingAndEscapeCancelsIt() = uiTest {
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(Commands.EXPORT))
        waitForIdle()
        val inside = hasAnyAncestor(hasTestTag(EXPORT_DIALOG))
        repeat(30) {
            press(Key.Tab)
            val focused = onAllNodes(isFocused() and (inside or hasTestTag(EXPORT_DIALOG)), useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(1, focused.size, "after ${it + 1} Tabs")
        }
        val at = onNodeWithTag(EXPORT_DIALOG).fetchSemanticsNode().boundsInWindow
        onNodeWithTag(EXPORT_DIALOG).performMouseInput {
            moveTo(Offset(width / 2f, 12f))
            press()
            moveBy(Offset(20f, 20f))
            moveBy(Offset(40f, 20f))
            release()
        }
        waitForIdle()
        val moved = onNodeWithTag(EXPORT_DIALOG).fetchSemanticsNode().boundsInWindow
        assertEquals(at.topLeft + Offset(60f, 40f), moved.topLeft, "carried by its heading")
        press(Key.Escape)
        assertNull(workspace.exporting)
    }

    @Test
    fun enterExports() = uiTest {
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(Commands.EXPORT))
        waitForIdle()
        assertNotNull(workspace.exporting)
        press(Key.Enter)
        settleUntil("the export written") { workspace.exporting == null }
    }

    /** The middle button held at [at] and moved down: how far up [what] moved in half a second. */
    private fun ComposeUiTest.middleButtonScrolls(at: Offset, what: () -> Float): Float {
        mainClock.autoAdvance = false
        val before = what()
        onAllNodes(isRoot())[0].performMouseInput {
            moveTo(at)
            press(MouseButton.Tertiary)
            moveTo(at + Offset(0f, 80f))
        }
        mainClock.advanceTimeBy(500)
        val by = before - what()
        onAllNodes(isRoot())[0].performMouseInput { release(MouseButton.Tertiary) }
        mainClock.advanceTimeBy(100)
        mainClock.autoAdvance = true
        waitForIdle()
        return by
    }

    @Test
    fun theMiddleButtonScrollsTheInspectorsPanels() = uiTest {
        setContent { Box(Modifier.size(1000.dp, 420.dp)) { DittoScreen(workspace) } }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        val scrolled = middleButtonScrolls(workspace.at(Panel.INSPECTOR).center) {
            onNode(hasText("Material") and inInspector(), useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        }
        assertTrue(scrolled > 0f, "$scrolled")
    }
}
