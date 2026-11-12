package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Marks the bar that shows a file being opened. */
const val OPENING_BAR = "opening-bar"

/**
 * A thin bar along the top of the window while a file is being opened: under way from the moment it is asked for,
 * then filling as the new tab's volumes are meshed, gone once the model shows. It says nothing in words and moves
 * nothing: it lies over the window's edge.
 */
@Composable
fun OpeningBar(workspace: Workspace, modifier: Modifier = Modifier) {
    val loading = workspace.front?.loading
    if (workspace.files?.opening != true && loading == null) return
    val colour = MaterialTheme.colorScheme.primary
    val bar = modifier.fillMaxWidth().height(BAR).testTag(OPENING_BAR)
    val share = loading?.share
    if (share == null) {
        LinearProgressIndicator(bar, color = colour, trackColor = Color.Transparent)
    } else {
        LinearProgressIndicator({ share }, bar, color = colour, trackColor = Color.Transparent)
    }
}

private val BAR = 2.dp
