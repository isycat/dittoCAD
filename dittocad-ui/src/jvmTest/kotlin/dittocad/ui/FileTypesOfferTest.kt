package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dittocad.model.document.Part
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * dittoCAD asks once, in a bar under its title bar, whether the dittoCAD running now should open .dittocad, .step, .stp and .stepx
 * files on a double click; "Don't ask again" is kept, and shown in Settings (report 298).
 */
@OptIn(ExperimentalTestApi::class)
class FileTypesOfferTest {
    /** A system whose files nothing opens until [takeThem] is asked, or that fails when [fails]. */
    private class System(var opens: Boolean = false, val fails: Boolean = false) : FileOpeners {
        var taken = 0

        override fun opensThem() = opens

        override fun takeThem() {
            if (fails) error("access denied")
            taken++
            opens = true
        }
    }

    private fun offer(system: FileOpeners?, preferences: Preferences = RunPreferences()) =
        FileTypesOffer(preferences, system, Dispatchers.Unconfined)

    @Test
    fun itAsksWhereTheFilesAreNotOpenedByItAndTakesThemWhenAccepted() = runBlocking {
        val system = System()
        val offer = offer(system)
        offer.look()
        assertTrue(offer.asking)
        offer.accept()
        assertEquals(1, system.taken)
        assertFalse(offer.asking)
        offer.look()
        assertFalse(offer.asking, "it opens them now")
    }

    @Test
    fun itDoesNotAskWhereItOpensThemAlreadyOrCannotAsk() = runBlocking {
        offer(System(opens = true)).let {
            it.look()
            assertFalse(it.asking)
        }
        offer(null).let {
            it.look()
            assertFalse(it.asking)
            assertFalse(it.possible, "Settings does not show a choice there is none of")
        }
    }

    @Test
    fun dontAskAgainIsKeptAndSettingsCanTurnItBackOn() = runBlocking {
        val preferences = RunPreferences()
        val offer = offer(System(), preferences)
        offer.look()
        offer.dontAskAgain()
        assertFalse(offer.asking)
        val next = offer(System(), preferences)
        assertFalse(next.offering, "kept for the next start")
        next.look()
        assertFalse(next.asking)
        next.offering(true)
        next.look()
        assertTrue(next.asking)
    }

    @Test
    fun notNowAsksAgainNextTime() = runBlocking {
        val preferences = RunPreferences()
        offer(System(), preferences).let {
            it.look()
            it.decline()
            assertFalse(it.asking)
        }
        offer(System(), preferences).let {
            it.look()
            assertTrue(it.asking)
        }
    }

    @Test
    fun aFailureSaysWhy() = runBlocking {
        val offer = offer(System(fails = true))
        offer.look()
        offer.accept()
        assertTrue(offer.asking)
        assertEquals("Could not make dittoCAD open its files: access denied", offer.failure)
    }

    @Test
    fun theBarAsksUnderTheTitleBarAndItsButtonTakesThem() = uiTest {
        val system = System()
        val workspace = Workspace(Session(Part(), "plate"), fileOpeners = system)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        settleUntil("the file types offer asking") { workspace.fileTypes.asking }
        onNode(hasTestTag(FILE_TYPES_BAR)).assertExists()
        onNode(hasText(workspace.fileTypes.question)).assertExists()
        // A compact notice bar: one line of text, its actions small links on it, no buttons taller than the words.
        val height = onNode(hasTestTag(FILE_TYPES_BAR)).getBoundsInRoot().let { it.bottom - it.top }
        assertTrue(height <= 37.dp, "the bar is $height tall")
        onNode(hasText("Open them with dittoCAD")).performClick()
        settleUntil("the file types offer answered") { !workspace.fileTypes.asking }
        assertEquals(1, system.taken)
        onNode(hasTestTag(FILE_TYPES_BAR)).assertDoesNotExist()
    }

    @Test
    fun theBarsDontAskAgainPutsTheOfferAwayForGood() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(Part(), "plate"), fileOpeners = System(), preferences = preferences)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        settleUntil("the file types offer asking") { workspace.fileTypes.asking }
        onNode(hasText("Don't ask again")).performClick()
        waitForIdle()
        onNode(hasTestTag(FILE_TYPES_BAR)).assertDoesNotExist()
        assertFalse(FileTypesOffer(preferences, System()).offering, "kept for the next start")
    }
}
