package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.code.CodeTheme
import com.isycat.compose.code.HighlightKey
import com.isycat.compose.code.KotlinKeys
import com.isycat.compose.code.TextEffect
import com.isycat.compose.code.TokenStyle
import dittocad.code.Assist
import dittocad.code.CodeToken
import dittocad.code.Declaration
import dittocad.code.Suggestion
import dittocad.code.Suggestions
import dittocad.code.TokenKind
import dittocad.code.units.Quantity

/** Marks the script editor; its suggestions are this, a colon and their label. */
const val SCRIPT_EDITOR = "script-editor"

/** Marks the list of what may be written at the caret. */
const val SCRIPT_SUGGESTIONS = "script-suggestions"

/**
 * A script's code, edited as a code editor edits it: coloured by [theme] from the language's tokens ([Assist.tokens]),
 * its lines numbered beside it, its code from the top of the box; and, as a name or a dot is typed or Ctrl+Space is
 * pressed, what may be written at the caret ([Assist.suggestions]) listed there: Up and Down choose, Enter or Tab writes
 * the one chosen, Escape closes the list. Ctrl+Enter asks to [run] the code. Ctrl+B, or a click with Ctrl held, goes to
 * where the name at the caret is declared ([Assist.declarationAt]): in the code, it is selected there; a model
 * parameter is gone [toParameter]. Shift+F6 renames the name at the caret with every use of its declaration
 * ([Assist.renamed]), in a field over it: Enter renames, Escape leaves it. Where [theme] is not ready yet, the code
 * shows in the window's colours.
 */
@Composable
fun ScriptEditor(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    assist: Assist,
    parameters: Map<String, Quantity>,
    theme: CodeTheme?,
    run: () -> Unit,
    modifier: Modifier = Modifier,
    toParameter: (String) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val palette = theme?.palette
    val background = palette?.background ?: colors.surfaceContainerHigh
    val foreground = palette?.foreground ?: colors.onSurface
    val textStyle = codeStyle(theme).copy(color = foreground)
    val typing = LocalTyping.current
    val density = LocalDensity.current
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var offered by remember { mutableStateOf<Suggestions?>(null) }
    var chosen by remember { mutableIntStateOf(0) }
    // Where the code starts across the editor, past its line numbers: where the list of suggestions is placed from.
    var fieldLeft by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    val tokens = remember(value.text, parameters.keys) { assist.tokens(value.text, parameters.keys) }
    val highlighting = remember(tokens, theme) { Highlighting(tokens, theme) }

    fun close() {
        offered = null
    }

    fun offer(text: String, caret: Int) {
        val found = assist.suggestions(text, caret, parameters)
        offered = found.takeIf { it.items.isNotEmpty() }
        chosen = 0
    }

    fun write(suggestion: Suggestion) {
        val replacing = offered?.replacing ?: return
        val text = value.text.replaceRange(replacing.start, replacing.end, suggestion.insert)
        onValue(TextFieldValue(text, TextRange(replacing.start + suggestion.insert.length)))
        close()
    }

    // A press with Ctrl held, so the caret it moves goes on to the declaration; and the name being renamed, if one is.
    var pressedWithCtrl by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Renaming?>(null) }

    fun goToDeclaration(text: String, caret: Int) {
        when (val found = assist.declarationAt(text, caret, parameters.keys)) {
            is Declaration.InSource -> onValue(TextFieldValue(text, TextRange(found.span.start, found.span.end)))
            is Declaration.OfModel -> toParameter(found.name)
            null -> Unit
        }
    }

    fun startRenaming() {
        val caret = value.selection.start
        val found = assist.declarationAt(value.text, caret) as? Declaration.InSource ?: return
        val name = value.text.substring(found.span.start, found.span.end)
        close()
        renaming = Renaming(caret, TextFieldValue(name, TextRange(0, name.length)))
    }

    fun rename(to: String) {
        val asked = renaming ?: return
        renaming = null
        val renamed = assist.renamed(value.text, asked.caret, to.trim()) ?: return
        onValue(TextFieldValue(renamed, TextRange(asked.caret.coerceAtMost(renamed.length))))
    }

    fun keyed(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        val list = offered
        return when {
            ctrl && event.key == Key.Enter -> run().let { true }
            ctrl && event.key == Key.B -> goToDeclaration(value.text, value.selection.start).let { true }
            event.isShiftPressed && event.key == Key.F6 -> startRenaming().let { true }
            ctrl && event.key == Key.Spacebar -> offer(value.text, value.selection.start).let { true }
            list == null -> false
            event.key == Key.DirectionDown -> true.also { chosen = (chosen + 1) % list.items.size }
            event.key == Key.DirectionUp -> true.also { chosen = (chosen - 1 + list.items.size) % list.items.size }
            event.key == Key.Enter || event.key == Key.Tab -> true.also { write(list.items[chosen]) }
            event.key == Key.Escape -> true.also { close() }
            else -> false
        }
    }

    val caretLine = value.text.substring(0, value.selection.start.coerceIn(0, value.text.length)).count { it == '\n' } + 1
    val numbers = gutterNumbers(value.text, layout)
    Box(modifier.background(background, MaterialTheme.shapes.small).testTag(SCRIPT_EDITOR)) {
        Row(Modifier.verticalScroll(scroll).padding(vertical = CODE_INSET)) {
            // Line numbers, in the editor's own text, so they stand level with the lines they number; none beside where
            // a long line wraps on.
            Text(
                buildAnnotatedString {
                    numbers.forEachIndexed { row, number ->
                        val style = SpanStyle(
                            color = if (number ==
                                caretLine
                            ) {
                                palette?.lineNumberCaret ?: foreground
                            } else {
                                palette?.lineNumber ?: colors.outline
                            },
                        )
                        if (number != null) withStyle(style) { append(number.toString()) }
                        if (row < numbers.lastIndex) append('\n')
                    }
                },
                style = textStyle.copy(textAlign = TextAlign.End),
                modifier = Modifier.background(
                    palette?.gutter ?: background,
                ).padding(start = CODE_INSET, end = GUTTER_GAP).widthIn(min = GUTTER_WIDTH),
            )
            CompositionLocalProvider(
                LocalTextSelectionColors provides
                    TextSelectionColors(palette?.caret ?: colors.primary, palette?.selection ?: colors.primary.copy(alpha = 0.3f)),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { next ->
                        val typed = next.text != value.text
                        if (pressedWithCtrl && !typed && next.selection.collapsed) {
                            pressedWithCtrl = false
                            goToDeclaration(next.text, next.selection.start)
                            return@BasicTextField
                        }
                        onValue(next)
                        val before = next.text.getOrNull(next.selection.start - 1)
                        when {
                            !typed -> close()
                            before != null && (before.isLetterOrDigit() || before == '_' || before == '.') -> offer(
                                next.text,
                                next.selection.start,
                            )
                            else -> close()
                        }
                    },
                    textStyle = textStyle,
                    cursorBrush = SolidColor(palette?.caret ?: colors.primary),
                    visualTransformation = highlighting,
                    onTextLayout = { layout = it },
                    modifier = Modifier.weight(1f).padding(end = CODE_INSET)
                        .onPlaced { fieldLeft = it.positionInParent().x.toInt() }
                        .drawBehind {
                            // The caret's line, as the theme marks it.
                            val shown = layout ?: return@drawBehind
                            val line = shown.getLineForOffset(value.selection.start.coerceIn(0, shown.layoutInput.text.length))
                            val top = shown.getLineTop(line)
                            drawRect(
                                palette?.caretRow ?: Color.Transparent,
                                Offset(0f, top),
                                Size(
                                    size.width,
                                    shown.getLineBottom(line) - top,
                                ),
                            )
                        }
                        .onPreviewKeyEvent(::keyed)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.type == PointerEventType.Press) pressedWithCtrl = event.keyboardModifiers.isCtrlPressed
                                }
                            }
                        }
                        .onFocusChanged {
                            typing(it.isFocused)
                            if (!it.isFocused) close()
                        },
                )
            }
        }
        val asked = renaming
        val laidOut = layout
        if (asked != null && laidOut != null) {
            val at = laidOut.getCursorRect(asked.caret.coerceIn(0, laidOut.layoutInput.text.length))
            val inset = with(density) { CODE_INSET.roundToPx() }
            Popup(
                offset = IntOffset(fieldLeft + at.left.toInt(), inset + at.bottom.toInt() - scroll.value),
                onDismissRequest = { renaming = null },
                properties = PopupProperties(focusable = true),
            ) {
                RenameField(asked.name, textStyle, theme, { renaming = asked.copy(name = it) }, ::rename) { renaming = null }
            }
        }
        val list = offered
        val shown = layout
        if (list != null && shown != null) {
            val caret = shown.getCursorRect(list.replacing.start.coerceIn(0, shown.layoutInput.text.length))
            val inset = with(density) { CODE_INSET.roundToPx() }
            Popup(
                offset = IntOffset(fieldLeft + caret.left.toInt(), inset + caret.bottom.toInt() - scroll.value),
                onDismissRequest = ::close,
                properties = PopupProperties(focusable = false),
            ) {
                SuggestionList(list.items, chosen, theme, textStyle, ::write)
            }
        }
    }
}

/**
 * The number beside each row the editor draws [text] in: a line's number on its first row, none on the rows a long line
 * wraps onto, as [layout] lays them out; one row a line while the text has not been laid out yet.
 */
internal fun gutterNumbers(text: String, layout: TextLayoutResult?): List<Int?> {
    val logical = text.count { it == '\n' } + 1
    if (layout == null || layout.layoutInput.text.text != text) return (1..logical).toList()
    var line = 0
    return (0 until layout.lineCount).map { row ->
        val start = layout.getLineStart(row)
        if (start == 0 || text.getOrNull(start - 1) == '\n') ++line else null
    }
}

/** A name being renamed: where the caret was, and the new name as typed so far. */
private data class Renaming(val caret: Int, val name: TextFieldValue)

/** The new name for a rename, taking the keyboard: Enter [renames] to it, Escape [leaves] it as it was. */
@Composable
private fun RenameField(
    name: TextFieldValue,
    textStyle: TextStyle,
    theme: CodeTheme?,
    onName: (TextFieldValue) -> Unit,
    renames: (String) -> Unit,
    leaves: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = name,
        onValueChange = onName,
        singleLine = true,
        textStyle = textStyle.copy(color = theme?.palette?.widgetForeground ?: colors.onSurface),
        cursorBrush = SolidColor(theme?.palette?.caret ?: colors.primary),
        modifier = Modifier.background(theme?.palette?.widget ?: colors.surfaceContainerHighest, MaterialTheme.shapes.small)
            .border(1.dp, colors.primary, MaterialTheme.shapes.small)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .widthIn(min = RENAME_WIDTH)
            .focusRequester(focus)
            .testTag(SCRIPT_RENAME)
            .onPreviewKeyEvent { event ->
                when {
                    event.type != KeyEventType.KeyDown -> false
                    event.key == Key.Enter -> true.also { renames(name.text) }
                    event.key == Key.Escape -> true.also { leaves() }
                    else -> false
                }
            },
    )
}

/** What may be written at the caret, the [chosen] one marked, each with its signature beside it; a click writes it. */
@Composable
private fun SuggestionList(items: List<Suggestion>, chosen: Int, theme: CodeTheme?, textStyle: TextStyle, write: (Suggestion) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val palette = theme?.palette
    val foreground = palette?.widgetForeground ?: colors.onSurface
    val listScroll = rememberScrollState()
    Column(
        Modifier.widthIn(max = SUGGESTIONS_WIDTH).width(IntrinsicSize.Max).heightIn(max = SUGGESTIONS_HEIGHT)
            .background(palette?.widget ?: colors.surfaceContainerHighest, MaterialTheme.shapes.small)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
            .verticalScroll(listScroll)
            .padding(vertical = 2.dp)
            .testTag(SCRIPT_SUGGESTIONS),
    ) {
        items.forEachIndexed { index, item ->
            Row(
                Modifier.fillMaxWidth()
                    .background(if (index == chosen) palette?.widgetSelection ?: colors.primaryContainer else Color.Transparent)
                    .clickable { write(item) }
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .testTag("$SCRIPT_SUGGESTIONS:${item.label}"),
            ) {
                Text(item.label, style = textStyle.copy(color = foreground), maxLines = 1)
                Text(
                    item.signature,
                    style = textStyle.copy(color = foreground.copy(alpha = SIGNATURE_ALPHA)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp).weight(1f, fill = false),
                )
            }
        }
    }
}

/** The editor's text: monospaced, at the theme's size where it gives one, a little smaller than the window's otherwise. */
@Composable
private fun codeStyle(theme: CodeTheme?): TextStyle {
    val font = theme?.font
    val size = font?.size?.coerceIn(MIN_FONT, MAX_FONT) ?: DEFAULT_FONT
    val height = when {
        font == null -> size * DEFAULT_SPACING
        font.lineHeightPixels -> font.lineSpacing * size / font.size
        else -> size * font.lineSpacing
    }
    return MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = height.sp)
}

/**
 * A script's text coloured by [theme], each token by the kind of text its key names: the same text, so offsets map one
 * to one.
 */
internal class Highlighting(private val tokens: List<CodeToken>, private val theme: CodeTheme?) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (theme == null) return TransformedText(text, OffsetMapping.Identity)
        val styled = AnnotatedString.Builder(text).apply {
            tokens.forEachIndexed { index, token ->
                if (token.span.end > text.length) return@forEachIndexed
                val written = text.text.substring(token.span.start, token.span.end)
                val before = tokens.getOrNull(index - 1)?.span?.let { text.text.substring(it.start, it.end.coerceAtMost(text.length)) }
                spanOf(theme.style(keyOf(token.kind, written, before)))?.let { addStyle(it, token.span.start, token.span.end) }
            }
        }.toAnnotatedString()
        return TransformedText(styled, OffsetMapping.Identity)
    }

    override fun equals(other: Any?): Boolean = other is Highlighting && other.tokens == tokens && other.theme === theme

    override fun hashCode(): Int = tokens.hashCode() * HASH + (theme?.hashCode() ?: 0)
}

/** A theme's style as Compose draws text: its colour, background, weight, slant and line; null for none of them. */
internal fun spanOf(style: TokenStyle): SpanStyle? {
    if (style == TokenStyle.PLAIN) return null
    val decoration = when (style.effect) {
        TextEffect.UNDERLINE, TextEffect.BOLD_UNDERLINE, TextEffect.WAVE -> TextDecoration.Underline
        TextEffect.STRIKEOUT -> TextDecoration.LineThrough
        else -> null
    }
    return SpanStyle(
        color = style.foreground ?: Color.Unspecified,
        background = style.background ?: Color.Unspecified,
        fontWeight = if (style.bold) FontWeight.Bold else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = decoration,
    )
}

/**
 * The kind of text a token of [kind], written [written], after [before], is to a theme: a keyword as Kotlin's grammars
 * tell them apart, a function where it is declared or called, a script's parameter as the top-level property it is, a
 * unit as the property it is on its number, each bracket and separator as itself.
 */
internal fun keyOf(kind: TokenKind, written: String, before: String?): HighlightKey = when (kind) {
    TokenKind.KEYWORD -> when (written) {
        in CONTROL -> KotlinKeys.CONTROL_KEYWORD
        in DECLARING -> KotlinKeys.DECLARING_KEYWORD
        "true", "false", "null" -> KotlinKeys.LITERAL_KEYWORD
        "this", "super" -> KotlinKeys.SELF_KEYWORD
        in MODIFIERS -> KotlinKeys.MODIFIER_KEYWORD
        else -> KotlinKeys.KEYWORD
    }
    TokenKind.NUMBER -> KotlinKeys.NUMBER
    TokenKind.UNIT -> KotlinKeys.EXTENSION_PROPERTY
    TokenKind.STRING -> KotlinKeys.STRING
    TokenKind.COMMENT -> if (written.startsWith("/*")) KotlinKeys.BLOCK_COMMENT else KotlinKeys.LINE_COMMENT
    TokenKind.FUNCTION -> if (before == "fun") KotlinKeys.FUNCTION_DECLARATION else KotlinKeys.FUNCTION_CALL
    TokenKind.PARAMETER -> KotlinKeys.PACKAGE_PROPERTY
    TokenKind.IDENTIFIER -> KotlinKeys.IDENTIFIER
    TokenKind.OPERATOR -> when (written) {
        "(", ")" -> KotlinKeys.PARENTHESIS
        "{", "}" -> KotlinKeys.BRACES
        "[", "]" -> KotlinKeys.BRACKETS
        "," -> KotlinKeys.COMMA
        ";" -> KotlinKeys.SEMICOLON
        "." -> KotlinKeys.DOT
        else -> KotlinKeys.OPERATION_SIGN
    }
}

private val CONTROL = setOf("if", "else", "when", "for", "while", "do", "return", "break", "continue", "try", "catch", "finally", "throw")
private val DECLARING = setOf("val", "var", "fun", "class", "object", "interface", "typealias", "package", "import", "constructor", "init")
private val MODIFIERS = setOf(
    "abstract", "companion", "const", "data", "enum", "infix", "inline", "internal", "lateinit", "open", "operator", "override",
    "private", "protected", "public", "sealed", "suspend", "tailrec", "vararg",
)

private val CODE_INSET = 6.dp
private val GUTTER_WIDTH = 18.dp
private val GUTTER_GAP = 8.dp
private val SUGGESTIONS_WIDTH = 560.dp
private val SUGGESTIONS_HEIGHT = 220.dp
private val RENAME_WIDTH = 120.dp

/** Marks the field a name is renamed in. */
const val SCRIPT_RENAME = "script-rename"
private const val SIGNATURE_ALPHA = 0.6f
private const val DEFAULT_FONT = 13f
private const val DEFAULT_SPACING = 1.4f
private const val MIN_FONT = 10f
private const val MAX_FONT = 16f
private const val HASH = 31
