package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every colour words are written in reads on every surface a panel, a menu or a dialog stands on, at the 4.5 to 1 that
 * WCAG asks of body text: the dark scheme's text roles, and the accents written as words (what a volume adds, what is
 * construction). Outline colours are for lines and borders, 3.1 to 4.2 to 1 on these surfaces: no text is written in
 * them, in dittoCAD or in compose-lib.
 */
class TextContrastTest {
    private val scheme = DittoColorScheme

    private val writing = mapOf(
        "onSurface" to scheme.onSurface,
        "onSurfaceVariant" to scheme.onSurfaceVariant,
        "primary" to scheme.primary,
        "error" to scheme.error,
        "Included" to Included,
        "Constructing" to Constructing,
    )

    private val surfaces = mapOf(
        "surface" to scheme.surface,
        "surfaceContainerLow" to scheme.surfaceContainerLow,
        "surfaceContainer" to scheme.surfaceContainer,
        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
        "surfaceContainerHighest" to scheme.surfaceContainerHighest,
        "surfaceBright" to scheme.surfaceBright,
    )

    @Test
    fun everyTextColourReadsOnEverySurface() {
        val faint = writing.flatMap { (word, ink) ->
            surfaces.mapNotNull { (place, under) ->
                contrast(ink, under).takeIf { it < BODY_TEXT }?.let { "$word on $place: ${"%.1f".format(it)} to 1" }
            }
        } + listOf(
            "onPrimary on primary" to contrast(scheme.onPrimary, scheme.primary),
            "onPrimaryContainer on primaryContainer" to contrast(scheme.onPrimaryContainer, scheme.primaryContainer),
            "onSecondaryContainer on secondaryContainer" to contrast(scheme.onSecondaryContainer, scheme.secondaryContainer),
        ).filter { it.second < BODY_TEXT }.map { (pair, ratio) -> "$pair: ${"%.1f".format(ratio)} to 1" }
        assertEquals(emptyList(), faint)
    }

    @Test
    fun noTextIsWrittenInAnOutlineColour() {
        val faults = sources().flatMap { file ->
            textInOutline(file.readText()).map { "${file.relativeTo(root).path}: $it" }
        }
        assertEquals(emptyList(), faults)
    }

    @Test
    fun textInAnOutlineColourIsFound() {
        val faint = "Row {\n    Text(\n        name,\n        color = colors.outline,\n    )\n}\n"
        val border = "Box(Modifier.border(1.dp, colors.outline)) {\n    Text(name, color = colors.onSurfaceVariant)\n}\n"
        assertEquals(listOf("line 2 writes text in an outline colour"), textInOutline(faint))
        assertEquals(emptyList(), textInOutline(border))
    }

    private val root = File("..").canonicalFile

    private fun sources(): List<File> = (
        root.listFiles().orEmpty().filter {
            it.name.startsWith("dittocad-")
        } + root.resolve("compose-lib")
        )
        .flatMap { module -> module.resolve("src").listFiles().orEmpty().filter { it.name.endsWith("Main") || it.name == "main" } }
        .flatMap { it.walkTopDown().filter { file -> file.extension == "kt" }.toList() }

    private companion object {
        const val BODY_TEXT = 4.5
    }
}

/** WCAG's contrast between [a] and [b]: their relative luminances, each and a twentieth, the lighter over the darker. */
internal fun contrast(a: Color, b: Color): Double {
    val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (light + DARKEST) / (dark + DARKEST)
}

private const val DARKEST = 0.05

/** The lines of [source] where a call that writes text (Text, SpanStyle, TextStyle) is given an outline colour. */
internal fun textInOutline(source: String): List<String> = WRITES.findAll(source).mapNotNull { call ->
    val open = call.range.last
    val close = closing(source, open) ?: return@mapNotNull null
    val arguments = source.substring(open, close)
    // Only the call's own arguments: a lambda after it, or a nested call's, has text of its own to be judged.
    if (OUTLINE.containsMatchIn(topLevel(arguments))) {
        "line ${source.substring(0, call.range.first).count {
            it == '\n'
        } + 1} writes text in an outline colour"
    } else {
        null
    }
}.toList()

private val WRITES = Regex("""\b(Text|SpanStyle|TextStyle|BasicText)\(""")
private val OUTLINE = Regex("""\.outline\b(?!Variant)|\.outlineVariant\b""")

/** Where the parenthesis opened at [open] in [source] closes, or null where it never does. */
private fun closing(source: String, open: Int): Int? {
    var depth = 0
    for (at in open until source.length) {
        when (source[at]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return at
        }
    }
    return null
}

/** [arguments] with what lies inside braces left out: the call's own arguments, not a content lambda's. */
private fun topLevel(arguments: String): String {
    var depth = 0
    return arguments.filter { char ->
        when (char) {
            '{' -> depth++
            '}' -> depth--
        }
        depth == 0
    }
}
