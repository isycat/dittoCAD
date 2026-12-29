package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto

/**
 * The one line that parts a panel's sections and a menu's groups: as wide as what holds it, [RULE_THICK] thick, in
 * the outline colour. No other divider is drawn (ValueTextTest), so every rule in the app is the same.
 */
@Composable
fun Rule(modifier: Modifier = Modifier, color: Color = Ditto.colors.outlineVariant) =
    Spacer(modifier.fillMaxWidth().testTag(RULE).height(RULE_THICK).background(color))

/**
 * The one upright line: between a bar's groups of buttons, as tall as a bar's button with a little room each side, or,
 * [modifier] given, between two panes, as tall as they are; [RULE_THICK] thick, in the outline colour.
 */
@Composable
fun UprightRule(
    modifier: Modifier = Modifier.padding(horizontal = UPRIGHT_ROOM).height(UPRIGHT_TALL),
    color: Color = Ditto.colors.outlineVariant,
) = Spacer(modifier.testTag(RULE).width(RULE_THICK).background(color))

private val UPRIGHT_ROOM = 4.dp
private val UPRIGHT_TALL = 28.dp

/** Marks a heading's words, and each [Rule]. */
const val HEADING = "heading"
const val RULE = "rule"

private val RULE_THICK = 1.dp
