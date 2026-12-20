package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward

/** The commands that step between tabs by when they were used, as JetBrains' IDEs and VS Code do (regression case 585). */
object TabCommands {
    const val NEXT_TAB = "view.next-tab"
    const val PREVIOUS_TAB = "view.previous-tab"
    private val VIEW: String get() = Language.spoken.view()

    val ALL: List<Command> get() = listOf(
        Command(NEXT_TAB, Language.spoken.tabUsedBefore(), VIEW, Icons.AutoMirrored.Outlined.ArrowForward, available = {
            it.tabs.size > 1
        }) {
            it.stepTab(back = false)
        },
        Command(PREVIOUS_TAB, Language.spoken.tabUsedLongestAgo(), VIEW, Icons.AutoMirrored.Outlined.ArrowBack, available = {
            it.tabs.size >
                1
        }) {
            it.stepTab(back = true)
        },
    )
}

/**
 * Brings to front the tab used before the one in front, as Ctrl+Tab does; [back], the one used longest ago, as
 * Ctrl+Shift+Tab does.
 */
fun Workspace.stepTab(back: Boolean) {
    val used = usedTabs.filter { it in tabs } + tabs.filter { it !in usedTabs }
    val next = (if (back) used.drop(1).lastOrNull() else used.getOrNull(1)) ?: return
    open(next)
}
