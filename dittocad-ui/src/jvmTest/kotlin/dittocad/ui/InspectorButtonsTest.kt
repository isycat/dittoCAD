package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The inspector's buttons stay whole and go on to a new line where the panel is narrow (report 333). */
@OptIn(ExperimentalTestApi::class)
class InspectorButtonsTest {
    @Test
    fun buttonsTooWideForOneLineGoOnToTheNextEachWhole() = runComposeUiTest {
        setContent {
            DittoTheme {
                Box(Modifier.width(NARROW)) {
                    InspectorButtons {
                        Button(onClick = {}, Modifier.testTag("Edit")) { Text("Edit") }
                        LABELS.drop(1).forEach { OutlinedButton(onClick = {}, Modifier.testTag(it)) { Text(it) } }
                    }
                }
            }
        }
        val bounds = LABELS.associateWith { onNodeWithTag(it).getUnclippedBoundsInRoot() }
        val edit = checkNotNull(bounds["Edit"])
        bounds.forEach { (label, it) -> assertEquals(edit.height, it.height, "$label on one line, as tall as Edit") }
        assertTrue(bounds.values.any { it.top > edit.top }, "what does not fit goes on to the next line")
    }

    private companion object {
        val LABELS = listOf("Edit", "Unlink", "Link again", "Delete")
        val NARROW = 220.dp
    }
}
