package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val PLATFORM_MENU_WIDTH = 280.dp

/** docs/ux-standards.md §10: a label is never cut short or wrapped; a menu is as wide as its widest row. */
@OptIn(ExperimentalTestApi::class)
class MenuRowTest {
    @Test
    fun aLongTitleStaysOnOneLineAndTheMenuWidensForIt() = uiTest {
        val long = "Switch between moving, rotating and scaling, whatever the menu's usual width"
        setContent {
            Column(Modifier.width(IntrinsicSize.Max)) {
                MenuRow("Cut", onClick = {}, trailing = { Text("Ctrl+X") })
                MenuRow(long, onClick = {}, trailing = { Text("Ctrl+Shift+M") })
            }
        }
        // The title's own text, one line as a short one is.
        val short = onNodeWithText("Cut", useUnmergedTree = true).getBoundsInRoot()
        val title = onNodeWithText(long, useUnmergedTree = true).getBoundsInRoot()
        assertEquals(short.bottom - short.top, title.bottom - title.top, "one line, as a short title is")
        // The row, wider than the 280 dp the platform's menus stop at, its keys after its title.
        val row = onNodeWithText(long).getBoundsInRoot()
        assertTrue(row.right - row.left > PLATFORM_MENU_WIDTH, "the menu widens for it: ${row.right - row.left}")
        val keys = onNodeWithText("Ctrl+Shift+M", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(keys.left >= title.right, "its keys stand after it, not over it")
    }
}
