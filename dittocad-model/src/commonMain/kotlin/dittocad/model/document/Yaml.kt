package dittocad.model.document

import it.krzeminski.snakeyaml.engine.kmp.api.LoadSettings
import it.krzeminski.snakeyaml.engine.kmp.api.lowlevel.Compose
import it.krzeminski.snakeyaml.engine.kmp.nodes.MappingNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.Node
import it.krzeminski.snakeyaml.engine.kmp.nodes.ScalarNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.SequenceNode
import it.krzeminski.snakeyaml.engine.kmp.nodes.Tag
import it.krzeminski.snakeyaml.engine.kmp.schema.CoreSchema
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/**
 * dittoCAD's files are YAML (owner, 2026-12-02: never JSON). A document is held in memory as kotlinx's element tree,
 * which its serializers and readers of older versions work on; [write] gives it as block YAML, written the same way
 * every time so one model always saves to the same bytes, and [read] takes any YAML 1.2 back to that tree. A scalar
 * keeps what it was: a quoted one is text, a plain one is read by YAML's core schema (a number, true or false, null or
 * text), so text that looks like a number is always written quoted and reads back as text.
 */
object Yaml {
    /** [tree] as block YAML: a mapping's keys in its order, two spaces deeper for each level, a newline at the end. */
    fun write(tree: JsonElement): String = buildString {
        when {
            tree is JsonObject && tree.isNotEmpty() -> mapping(tree, 0)
            tree is JsonArray && tree.isNotEmpty() && !flows(tree) -> sequence(tree, 0)
            else -> append(inline(tree))
        }
        if (!endsWith('\n')) append('\n')
    }

    /** The tree [text] holds, its first document; fails saying where the text is not YAML. */
    fun read(text: String): JsonElement {
        val node = Compose(SETTINGS).compose(text) ?: throw IllegalArgumentException("the file holds nothing")
        return elementOf(node)
    }

    private fun StringBuilder.mapping(tree: JsonObject, indent: Int, first: String = " ".repeat(indent)) {
        var lead = first
        tree.forEach { (key, value) ->
            append(lead).append(text(key)).append(':')
            value(value, indent)
            lead = " ".repeat(indent)
        }
    }

    private fun StringBuilder.sequence(tree: JsonArray, indent: Int, first: String = " ".repeat(indent)) {
        var lead = first
        tree.forEach { item ->
            append(lead).append('-')
            when {
                item is JsonObject && item.isNotEmpty() -> mapping(item, indent + 2, " ")
                item is JsonArray && item.isNotEmpty() && !flows(item) -> sequence(item, indent + 2, " ")
                else -> scalarAfter(item, indent + 2)
            }
            lead = " ".repeat(indent)
        }
    }

    /** What follows a key's colon: a nested block on the lines below, or the value on the same line. */
    private fun StringBuilder.value(value: JsonElement, indent: Int) {
        when {
            value is JsonObject && value.isNotEmpty() -> {
                append('\n')
                mapping(value, indent + 2)
            }
            value is JsonArray && value.isNotEmpty() && !flows(value) -> {
                append('\n')
                sequence(value, indent + 2)
            }
            else -> scalarAfter(value, indent + 2)
        }
    }

    /** A value on the line it starts: inline, or text of several lines as a literal block indented to [indent]. */
    private fun StringBuilder.scalarAfter(value: JsonElement, indent: Int) {
        val block = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::literalBlock)
        if (block == null) {
            append(' ').append(inline(value)).append('\n')
            return
        }
        val (header, lines) = block
        append(' ').append(header).append('\n')
        lines.forEach { line ->
            if (line.isNotEmpty()) append(" ".repeat(indent)).append(line)
            append('\n')
        }
    }

    /** A list of numbers, words and other plain values, written on one line as `[1, 2, 3]`. */
    private fun flows(array: JsonArray): Boolean = array.all { it is JsonPrimitive && (!it.isString || '\n' !in it.content) }

    private fun inline(value: JsonElement): String = when (value) {
        is JsonNull -> "null"
        is JsonPrimitive -> if (value.isString) text(value.content) else number(value.content)
        is JsonObject -> if (value.isEmpty()) "{}" else value.entries.joinToString(", ", "{", "}") { (k, v) -> "${text(k)}: ${inline(v)}" }
        is JsonArray -> value.joinToString(", ", "[", "]", transform = ::inline)
    }

    /**
     * A number as every platform writes it the same: platforms spell the same double differently (`1.0E-7` on the JVM,
     * `1e-7` in the browser), so a decimal is rewritten from its own digits, which are exact on each: plain from 0.001 up
     * to 10 million (`0.5`, `1250.0`), else one digit, a point, the rest and `E` and the exponent (`1.0E-7`). Whole
     * numbers and anything else (true, false) are kept as they are.
     */
    internal fun number(content: String): String {
        val (sign, whole, fraction, exponent) = DECIMAL.matchEntire(content)?.destructured ?: return content
        if (fraction.isEmpty() && exponent.isEmpty() && '.' !in content) return content
        val all = whole + fraction
        val lead = all.length - all.trimStart('0').length
        val digits = all.trimStart('0').trimEnd('0')
        if (digits.isEmpty()) return "${sign}0.0"
        val point = whole.length - lead + (exponent.toIntOrNull() ?: 0)
        val magnitude = point - 1
        val body = when {
            magnitude !in PLAIN_MAGNITUDES -> "${digits.first()}.${digits.drop(1).ifEmpty { "0" }}E$magnitude"
            point <= 0 -> "0." + "0".repeat(-point) + digits
            point >= digits.length -> digits + "0".repeat(point - digits.length) + ".0"
            else -> digits.substring(0, point) + "." + digits.substring(point)
        }
        return sign + body
    }

    /** Text as a plain scalar where it reads back as the same text everywhere, else double-quoted. */
    private fun text(value: String): String = if (PLAIN.matches(value) && value !in RESERVED) value else quoted(value)

    private fun quoted(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\t' -> append("\\t")
                c == '\r' -> append("\\r")
                c < ' ' || c.unsafe() ->
                    append("\\u").append(c.code.toString(radix = 16).padStart(length = 4, padChar = '0'))
                else -> append(c)
            }
        }
        append('"')
    }

    /**
     * Text of several lines as a literal block: its header (`|`, `|-` or `|+` by how many newlines end it) and its
     * lines; null where a block would not read back as the same text, as one whose first line starts with a space or
     * which holds characters a block cannot.
     */
    private fun literalBlock(value: String): Pair<String, List<String>>? {
        val body = value.trimEnd('\n')
        val lines = body.split('\n')
        // Its first line with something on it sets the block's indentation, so it may not start with white space; the
        // lines before it are empty.
        val content = lines.firstOrNull { it.isNotEmpty() }
        val fits = '\n' in value && value.none(::blockCannotHold) && content != null && content.first() !in " \t"
        if (!fits) return null
        val ends = value.length - body.length
        val header = when (ends) {
            0 -> "|-"
            1 -> "|"
            else -> "|+"
        }
        return header to (if (ends > 1) lines + List(ends - 1) { "" } else lines)
    }

    /** Whether a literal block cannot hold [c] as it is: a control character other than a newline or a tab, or [unsafe]. */
    private fun blockCannotHold(c: Char) = (c < ' ' && c != '\n' && c != '\t') || c.unsafe()

    @OptIn(ExperimentalSerializationApi::class)
    private fun elementOf(node: Node): JsonElement = when (node) {
        is MappingNode -> JsonObject(
            LinkedHashMap<String, JsonElement>().also { entries ->
                node.value.forEach { tuple ->
                    val key = tuple.keyNode as? ScalarNode ?: throw IllegalArgumentException("a key is not text")
                    entries[key.value] = elementOf(tuple.valueNode)
                }
            },
        )
        is SequenceNode -> JsonArray(node.value.map(::elementOf))
        is ScalarNode -> when (node.tag) {
            Tag.NULL -> JsonNull
            Tag.BOOL -> JsonPrimitive(node.value.lowercase() == "true")
            Tag.INT, Tag.FLOAT -> JsonUnquotedLiteral(node.value)
            else -> JsonPrimitive(node.value)
        }
        else -> throw IllegalArgumentException("unexpected YAML ${node.nodeType}")
    }

    /** Characters written escaped wherever they stand, since a reader may drop or break a line at them. */
    private fun Char.unsafe() = code == DEL || code in C1 || code == LINE || code == PARAGRAPH || code == BOM

    private const val DEL = 0x7f
    private val C1 = 0x80..0x9f
    private const val LINE = 0x2028
    private const val PARAGRAPH = 0x2029
    private const val BOM = 0xfeff

    // Core schema, so a plain 1 is a number and a quoted "1" text; no limit on a file's size; no duplicate keys.
    private val SETTINGS = LoadSettings(schema = CoreSchema(), codePointLimit = Int.MAX_VALUE, useMarks = true)

    // Text written plain: words, names and ids that no YAML reader takes for anything but text, and values with their
    // unit, as 12.5 mm: a digit first is never an indicator, and no number, truth or null holds a space.
    private val PLAIN = Regex("[A-Za-z_][A-Za-z0-9_ ./()+-]*(?<! )|[0-9][A-Za-z0-9_ ./()+-]* [A-Za-z0-9_ ./()+-]*(?<! )")

    private val DECIMAL = Regex("(-?)(\\d+)(?:\\.(\\d*))?(?:[eE]([+-]?\\d+))?")
    private val PLAIN_MAGNITUDES = -3..6

    // Plain words YAML 1.2 or 1.1 readers take for null or a truth value.
    private val RESERVED = setOf(
        "null", "Null", "NULL", "true", "True", "TRUE", "false", "False", "FALSE",
        "y", "Y", "yes", "Yes", "YES", "n", "N", "no", "No", "NO", "on", "On", "ON", "off", "Off", "OFF",
    )
}
