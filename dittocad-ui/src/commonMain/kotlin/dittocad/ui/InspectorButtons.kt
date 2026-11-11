package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The inspector's buttons at the foot of what it shows, each whole, going on to a new line where the panel is narrow (report 333). */
@Composable
fun InspectorButtons(content: @Composable FlowRowScope.() -> Unit) = FlowRow(
    Modifier.padding(top = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
    content = content,
)
