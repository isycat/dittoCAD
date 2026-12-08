package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.SearchField

/** What the settings are searched for: blank, every setting shows on its own page. */
internal val LocalSettingsQuery = compositionLocalOf { "" }

/** The heading of the settings a row stands under, which it is found by as much as by its own words. */
internal val LocalSettingsGroup = compositionLocalOf { "" }

/**
 * Whether [query] finds [texts]: each of its words is in them, or in a word that means the same of one of them
 * ([SYNONYMS]), whatever its case. A blank query finds everything.
 */
fun finds(query: String, vararg texts: String): Boolean = finds(query, texts.asList())

/** Whether [query] finds [texts], as the other [finds] says. */
fun finds(query: String, texts: List<String>): Boolean {
    val wanted = query.lowercase().split(' ').filter { it.isNotBlank() }
    if (wanted.isEmpty()) return true
    val said = texts.joinToString(" ").lowercase()
    val meant = SYNONYMS.filterKeys { it in said }.values.joinToString(" ")
    return wanted.all { it in said || it in meant }
}

/**
 * Other words for what settings are called, so a setting is found by what the user calls it: each key, wherever it is in
 * a setting's words, finds it by the words given for it.
 */
private val SYNONYMS get() = mapOf(
    "orbit" to Language.spoken.rotateTurnSpinPivot(),
    "projection" to Language.spoken.perspectiveOrthographicOrthoCamera(),
    Language.spoken.smoothEdges() to Language.spoken.antialiasingAntiAliasingAliasingMsaaJaggies(),
    "grid" to "floor",
    "handles" to Language.spoken.arrowsGizmoManipulator(),
    Language.spoken.tangentEdges() to Language.spoken.smoothEdgesLines(),
    "sizes" to Language.spoken.dimensionsMeasurements(),
    Language.spoken.selectionThrough() to Language.spoken.pickBehindOccluded(),
    Language.spoken.t3dMouse3() to Language.spoken.spacemouseSpacenavigator3dconnexionSixAxis(),
    Language.spoken.codeTheme2() to Language.spoken.coloursColorsSchemeSyntaxHighlightingEditor(),
    Language.spoken.holdTime2() to Language.spoken.longPressDelay(),
    Language.spoken.linkWhenSnapping2() to Language.spoken.snapAttachConstraint(),
    Language.spoken.bugReports2() to Language.spoken.feedbackCrashLog(),
    "mcp" to Language.spoken.aiAssistantClaudeServerAutomation(),
    "panel" to Language.spoken.layoutDockWindow(),
    "inspector" to "properties",
    Language.spoken.commandBox() to Language.spoken.searchPalette(),
    "shortcuts" to Language.spoken.keysKeybindingsKeyBindingsHotkeysKeyboard(),
    "quicklist" to Language.spoken.quickListFavouritesFavoritesMenu(),
    "files" to Language.spoken.fileAssociationExtensionOpenWith(),
    Language.spoken.meshExport2() to Language.spoken.stl3mfObjTrianglesTessellation(),
    "slicers" to Language.spoken.printPrintingPrinterPrusaCuraBambu(),
)

/** Whether the setting [title] shows: always, but while searching only where the search finds it or its heading. */
@Composable
internal fun settingShown(title: String): Boolean = finds(LocalSettingsQuery.current, title, LocalSettingsGroup.current)

/** [text] with every word of the search found in it lit, as a search's matches are. */
@Composable
internal fun searched(text: String): AnnotatedString = lit(text, LocalSettingsQuery.current, MaterialTheme.colorScheme.primary)

/** [text] with each place a word of [query] is found in it on a background of [colour]. */
internal fun lit(text: String, query: String, colour: Color): AnnotatedString = AnnotatedString.Builder(text).apply {
    val lower = text.lowercase()
    query.lowercase().split(' ').filter { it.isNotBlank() }.forEach { word ->
        var at = lower.indexOf(word)
        while (at >= 0) {
            addStyle(SpanStyle(background = colour.copy(alpha = MATCH_ALPHA)), at, at + word.length)
            at = lower.indexOf(word, at + word.length)
        }
    }
}.toAnnotatedString()

private const val MATCH_ALPHA = 0.3f

/**
 * A group of settings under its heading [title]. While searching, it shows only the rows the search finds, and nothing,
 * not even its heading, where it finds none.
 */
@Composable
internal fun SettingsGroup(title: String, first: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val searching = LocalSettingsQuery.current.isNotBlank()
    CompositionLocalProvider(LocalSettingsGroup provides title) {
        Layout(
            {
                Text(
                    searched(title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = if (first) 14.dp else GROUP_GAP, bottom = 6.dp),
                )
                Column(content = content)
            },
        ) { (heading, rows), given ->
            val loose = given.copy(minHeight = 0)
            val head = heading.measure(loose)
            val body = rows.measure(loose)
            val shown = !searching || body.height > 0
            val width = if (given.hasBoundedWidth) given.maxWidth else maxOf(head.width, body.width)
            layout(width, if (shown) head.height + body.height else 0) {
                if (shown) {
                    head.place(0, 0)
                    body.place(0, head.height)
                }
            }
        }
    }
}

private val GROUP_GAP = 38.dp

/** A note under a setting, shown while searching only where the search finds it or its heading. */
@Composable
internal fun SettingNote(text: String) {
    if (settingShown(text)) Caption(text)
}

/**
 * The box the settings are searched in, at their top, taking the keyboard as they open: what is typed finds settings on
 * every page; Escape empties it, and empty, leaves Escape to the window.
 */
@Composable
internal fun SettingsSearchBox(query: String, onQuery: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    // It takes the keyboard as the settings open, so a setting is found by typing its name.
    LaunchedEffect(Unit) { focus.requestFocus() }
    SearchBox(query, onQuery, "Search settings", focus, Modifier.testTag(SETTINGS_SEARCH))
}

/**
 * The one box anything is searched in, the settings as much as the elements: what is typed filters as it is typed,
 * Escape empties it, and empty, does [onEmptyEscape], where there is one, else leaves Escape to the window.
 */
@Composable
fun SearchBox(
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    onEmptyEscape: (() -> Unit)? = null,
    height: Int = SEARCH_HEIGHT,
) = SearchField(
    query,
    onQuery,
    modifier.typingField { it.hasFocus }.onPreviewKeyEvent { event ->
        val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
        when {
            escape && query.isNotEmpty() -> onQuery("")
            escape && onEmptyEscape != null -> onEmptyEscape()
        }
        escape && (query.isNotEmpty() || onEmptyEscape != null)
    },
    placeholder = placeholder,
    focusRequester = focus,
    height = height,
)

/** A search box's height where nothing beside it sets another: compose-lib's. */
private const val SEARCH_HEIGHT = 40

/** Marks the box the settings are searched in. */
const val SETTINGS_SEARCH = "settings-search"
