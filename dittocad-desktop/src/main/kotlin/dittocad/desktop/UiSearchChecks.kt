package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.Commands
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.ELEMENTS_SEARCH
import dittocad.ui.Tab
import dittocad.ui.available
import dittocad.ui.change
import dittocad.ui.closeSettings
import dittocad.ui.runKeys
import java.awt.event.KeyEvent

internal const val SEARCH_CHECK = "search-and-quick-actions"

/**
 * `search-and-quick-actions`: a new document with a box and a second volume. Ctrl+F opens the elements' search, its box
 * taking the keyboard; "box" typed there lists the box's row alone. The settings open with their search taking the
 * keyboard; "grid" typed there shows the Grid setting and hides the others. Frame all made a quick action, the palette
 * opened shows it numbered 1, and 1 pressed runs it.
 */
internal fun UiRun.searchAndQuickActions(): String {
    val (session, _) = boxDocument()
    step("a second volume, called other") {
        val box = session.part.features.first()
        session.change(session.part.adding("other", box.definition).first)
    }
    settled(session, "two volumes")
    if (!step("Ctrl+F") { workspace.runKeys("Ctrl+F") }) fail("$name: Ctrl+F does not search the elements")
    if (!settles("the elements' search taking the keyboard") { focused(ELEMENTS_SEARCH) }) {
        fail("$name: Ctrl+F leaves the elements' search without the keyboard")
    }
    typed("box")
    if (!settles("the box's row alone") { textsUnder(ELEMENTS_LIST).let { BOX in it && "other" !in it } }) {
        fail("$name: \"box\" searched lists ${step("reading the rows") { textsUnder(ELEMENTS_LIST) }}")
    }
    step("opening the settings") { workspace.openSettings() }
    searchSettings()
    typed("grid")
    if (!settles("the Grid setting alone") { textsShown().let { "Grid" in it && "Hold time" !in it } }) {
        fail("$name: \"grid\" searched in the settings does not show Grid alone")
    }
    // Back on the model, where Frame all can run: on the settings it stands greyed, as nothing can frame there.
    step("back on the model, Frame all a quick action, the palette opened") {
        workspace.closeSettings()
        workspace.tabs.firstOrNull { it is Tab.Part && it.session == session }?.let(workspace::show)
        workspace.quickActions.add(Commands.FRAME_ALL)
        workspace.paletteOpen = true
    }
    if (!settles("the quick action numbered 1") { "1" in textsShown() }) {
        fail("$name: the palette shows no quick action numbered 1")
    }
    if (!step("reading Frame all") { workspace.available(Commands.FRAME_ALL) }) fail("$name: Frame all cannot run on the model")
    key(KeyEvent.VK_1, '1', "1, the first quick action")
    if (!settles("the palette closed by the quick action") { !workspace.paletteOpen }) fail("$name: 1 did not run the quick action")
    return "Ctrl+F searched the elements, \"box\" finding its row alone; the settings' search found Grid; 1 ran the quick action"
}

internal fun UiRun.typed(text: String) = text.forEach { char -> key(KeyEvent.getExtendedKeyCodeForChar(char.code), char, "typing $char") }

internal fun UiRun.focused(tag: String): Boolean = nodesTagged(tag).any { it.config.getOrNull(SemanticsProperties.Focused) == true }

/** Whether what is named [called] for a screen reader has the keyboard. */
internal fun UiRun.focusedNamed(called: String): Boolean = nodes.any {
    called in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
        it.config.getOrNull(SemanticsProperties.Focused) == true
}

/** Clicks the search over the settings, at the top of the list of Preferences' pages, once it shows, for what is typed next. */
internal fun UiRun.searchSettings() {
    fun box() = nodes.firstOrNull { SETTINGS_SEARCH_NAME in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    if (!settles("the settings' search shown") { box() != null }) fail("$name: the settings open with no search")
    clickAt(step("the settings' search") { box()!!.boundsInRoot.center }, "the settings' search")
    if (!settles("the settings' search taking the keyboard") { box()?.config?.getOrNull(SemanticsProperties.Focused) == true }) {
        fail("$name: the settings' search clicked has no keyboard")
    }
}

// What the host calls its search over Preferences.
private const val SETTINGS_SEARCH_NAME = "Search settings"
