package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * The one line that parts a panel's sections and a menu's groups: as wide as what holds it, [HEADING_RULE] thick, in
 * the outline colour. No other divider is drawn (ValueTextTest), so every rule in the app is the same.
 */
@Composable
fun Rule(modifier: Modifier = Modifier) =
    HorizontalDivider(modifier.fillMaxWidth().testTag(RULE), thickness = HEADING_RULE, color = MaterialTheme.colorScheme.outlineVariant)

/**
 * The one upright line: between a bar's groups of buttons, as tall as a bar's button with a little room each side, or,
 * [modifier] given, between two panes, as tall as they are; [HEADING_RULE] thick, in the outline colour.
 */
@Composable
fun UprightRule(modifier: Modifier = Modifier.padding(horizontal = UPRIGHT_ROOM).height(UPRIGHT_TALL)) = VerticalDivider(
    modifier.testTag(RULE),
    thickness = HEADING_RULE,
    color = MaterialTheme.colorScheme.outlineVariant,
)

private val UPRIGHT_ROOM = 4.dp
private val UPRIGHT_TALL = 28.dp

/** Marks a heading's words, and each [Rule]. */
const val HEADING = "heading"
const val RULE = "rule"
