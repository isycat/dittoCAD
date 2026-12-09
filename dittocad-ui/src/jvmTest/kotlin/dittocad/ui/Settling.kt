package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi

/**
 * The window's frames run until [done] holds, waiting between them for the work it handed off its thread to be handed
 * back ([OffWindow]), and, with none of that left, for the next piece of the work behind it to end; never for a time. Fails, naming [what], once nothing is left to run and [done] still does not hold:
 * what it waited for will never come.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.settleUntil(what: String, done: () -> Boolean) {
    while (true) {
        // Read before the window runs: work that ends after it has looked is seen as an ending, never as nothing left.
        val endings = OffWindow.endings
        waitForIdle()
        if (done()) return
        when {
            !OffWindow.quiet -> OffWindow.awaitQuiet()
            // What it waits for may be what the work behind the window finds, as the collisions: its next piece ended.
            !OffWindow.idle -> OffWindow.awaitEnding(endings)
            else -> check(OffWindow.endings != endings) { "$what never came: the window has nothing left to do" }
        }
    }
}
