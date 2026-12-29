package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable

/** The small button of a row that does [word], "Fold", "Hide", to the thing it names after that. */
internal fun rowButton(word: String) = SemanticsMatcher("a row's button to $word") { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("$word ") }
}

/** The switch that lets a cut act on the volume [body], in the inspector's list of them. */
internal fun switchOf(body: String) = isToggleable() and hasAnyAncestor(hasTestTag("$ACTS_ON:$body"))

/** A row's fold arrow, whichever way it stands. */
internal val rowFold = SemanticsMatcher("a row's fold arrow") { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Fold ") || it.startsWith("Unfold ") }
}

/** What scrolls the rows of the elements panel. */
internal val elementRows = hasScrollToIndexAction() and hasAnyAncestor(hasTestTag(ELEMENTS_LIST))

/** Where a parameter's name is in its row: clear of the arrow before it and of the value after it. */
internal val MouseInjectionScope.onName get() = Offset(NAME_AT, LINE_AT)

/** The field a parameter's name is being typed in. */
internal val NAME_TYPED = hasSetTextAction() and hasAnyAncestor(
    SemanticsMatcher("a parameter's row") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$PARAMETER_ROW:") == true
    },
) and !hasAnyAncestor(
    SemanticsMatcher("a value's field") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$NUMBER_FIELD:") == true
    },
)

private const val NAME_AT = 50f
private const val LINE_AT = 18f
