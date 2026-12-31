package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput

/** The number field marked with [label] once it is typed in: a press gives it the keyboard where it rests as its text. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.numberField(label: String): SemanticsNodeInteraction = typedIn(hasTestTag("$NUMBER_FIELD:$label"))

/** The text of the number field marked with [label] while it is typed in, with no press of its own. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.numberText(label: String): SemanticsNodeInteraction =
    onNode(textOf(hasTestTag("$NUMBER_FIELD:$label")), useUnmergedTree = true)

/** The field of [axis], X, Y or Z, in the row of three named [label], once it is typed in. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.axisField(label: String, axis: String): SemanticsNodeInteraction =
    typedIn(hasContentDescription("$label ${axis.uppercase()}") and hasAnyAncestor(hasTestTag("$XYZ_FIELD:$label")))

/** The text typed in the one field [field] finds, which a press gives the keyboard where it rests. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.typedIn(field: SemanticsMatcher): SemanticsNodeInteraction {
    val text = textOf(field)
    if (onAllNodes(text, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
        onNode(field, useUnmergedTree = true).performMouseInput { click(center) }
        waitForIdle()
    }
    return onNode(text, useUnmergedTree = true)
}

/** The text field that [field] is, or that stands in it. */
internal fun textOf(field: SemanticsMatcher): SemanticsMatcher =
    SemanticsMatcher.keyIsDefined(SemanticsActions.SetText) and (field or hasAnyAncestor(field))

/** The action called [name], whether its row shows its name or only its icon. */
internal fun namedAction(name: String): SemanticsMatcher = (hasText(name) or hasContentDescription(name)) and hasClickAction() and
    SemanticsMatcher("stands in the window") { it.layoutInfo.isPlaced }

/** [title] as the inspector's first panel is titled, by what is picked. */
internal fun inspectorTitled(title: String): SemanticsMatcher =
    hasText(title) and !hasAnyAncestor(hasTestTag(STATUS_LINE)) and SemanticsMatcher("in the heading over what is picked") { node ->
        generateSequence(node.parent) { it.parent }.take(HEADING_DEPTH).any { over -> over.children.any { it.holds(MAIN_PANEL) } }
    }

private fun SemanticsNode.holds(tag: String): Boolean =
    config.getOrNull(SemanticsProperties.TestTag) == tag || children.any { it.holds(tag) }

// A heading that is a button holds the name; one that renames has it beside its button.
private const val HEADING_DEPTH = 2

/** Whether a text reads [value], whatever room stands between a number and its unit. */
internal fun reads(value: String): SemanticsMatcher = SemanticsMatcher("reads $value") { node ->
    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.squeezed() == value.squeezed() }
}

private fun String.squeezed() = filterNot(Char::isWhitespace)

/** The text typed in the field marked [tag], whichever part of the field takes the keys. */
internal fun typedInto(tag: String): SemanticsMatcher = hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag)))

/** The field of the search over everything, whatever it is opened on. */
internal fun paletteField(): SemanticsMatcher =
    hasSetTextAction() and hasContentDescription(Language.spoken.searchCommandsElementsAndParameters())

/**
 * The button called [name] of the action bar, or its row under More where the window has no room for it: opened there
 * first, so it is on the screen either way.
 */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.inBar(name: String): SemanticsNodeInteraction {
    if (onAllNodes(namedAction(name)).fetchSemanticsNodes().isEmpty()) {
        onNode(namedAction("More")).performClick()
        waitForIdle()
    }
    return onNode(namedAction(name))
}

/** Chooses [name] in the row of a few options named [label], which lists them where they don't fit side by side. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.choose(label: String, name: String) {
    if (onAllNodes(hasText(name)).fetchSemanticsNodes().isEmpty()) {
        onNode(hasAnyAncestor(hasTestTag("$CHOICE:$label")) and hasClickAction()).performClick()
        waitForIdle()
    }
    onNode(hasText(name)).performClick()
    waitForIdle()
}
