package dittocad.code.kotlin

import dittocad.code.Span
import dittocad.code.SuggestionKind
import dittocad.code.TokenKind
import dittocad.code.units.Quantity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The editor's help (regression case 113): tokens to colour a script by, and what may be written at a caret. */
class AssistTest {
    private val scripts = KotlinScripts()

    private fun kinds(source: String, parameters: Set<String> = emptySet()) =
        scripts.tokens(source, parameters).map { it.span.of(source) to it.kind }

    @Test
    fun aScriptsTokensSayWhatEachPieceIs() {
        val source = """
            // a block
            val size by param(40.mm)
            fun twice(x: Length): Length = x * 2
            volume("b", box(size, thickness, 1_000.mm).move(1.5e3.mm, 0.mm, 0.mm)) /* done */
        """.trimIndent()
        val tokens = kinds(source, setOf("thickness"))
        assertEquals("// a block" to TokenKind.COMMENT, tokens.first())
        assertEquals("/* done */" to TokenKind.COMMENT, tokens.last())
        fun kind(text: String) = tokens.filter { it.first == text }.map { it.second }.distinct().single()
        assertEquals(TokenKind.KEYWORD, kind("val"))
        assertEquals(TokenKind.KEYWORD, kind("by"))
        assertEquals(TokenKind.KEYWORD, kind("fun"))
        assertEquals(TokenKind.PARAMETER, kind("size"), "declared by param")
        assertEquals(TokenKind.PARAMETER, kind("thickness"), "the model's")
        assertEquals(TokenKind.FUNCTION, kind("param"))
        assertEquals(TokenKind.FUNCTION, kind("twice"))
        assertEquals(TokenKind.FUNCTION, kind("volume"))
        assertEquals(TokenKind.FUNCTION, kind("move"))
        assertEquals(TokenKind.STRING, kind("\"b\""))
        assertEquals(TokenKind.NUMBER, kind("1_000"))
        assertEquals(TokenKind.NUMBER, kind("1.5e3"))
        assertEquals(TokenKind.UNIT, kind("mm"))
        assertEquals(TokenKind.IDENTIFIER, kind("Length"))
        assertEquals(TokenKind.IDENTIFIER, kind("x"))
        assertEquals(TokenKind.OPERATOR, kind("*"))
        // Every character of the source is in a token or is white space between them.
        val covered = scripts.tokens(source).joinToString("") { it.span.of(source) }
        assertEquals(source.filterNot { it.isWhitespace() }, covered.filterNot { it.isWhitespace() })
    }

    @Test
    fun halfTypedCodeIsReadToTheEndWithoutFailing() {
        val halfTyped = listOf("volume(\"b", "box(10.", "/* open", "val x = \"\${box(", "a | b # c") +
            listOf("fun f(x: ", "`va", "0x", "1e", "\"\"\"raw")
        halfTyped.forEach { source ->
            val tokens = scripts.tokens(source)
            assertTrue(tokens.isNotEmpty(), source)
            assertEquals(source.trimEnd().length, tokens.last().span.end, "read to the end: $source")
        }
        assertEquals(listOf("volume" to TokenKind.FUNCTION, "(" to TokenKind.OPERATOR, "\"b" to TokenKind.STRING), kinds("volume(\"b"))
    }

    private fun labels(source: String, caret: Int = source.length, parameters: Map<String, Quantity> = emptyMap()) =
        scripts.suggestions(source, caret, parameters).items.map { it.label }

    @Test
    fun aNameSuggestsWhatIsInScopeThenTheModelThenTheLibrary() {
        val source = "val size by param(40.mm)\nval gap = 2.mm\nfun twice(x: Length) = x * 2\nval later = 1\n"
        val caret = source.indexOf("val later")
        val suggestions = scripts.suggestions(
            source.substring(0, caret) + "\n" + source.substring(caret),
            caret,
            mapOf("thickness" to Quantity.length(20.0)),
        )
        val labels = suggestions.items.map { it.label }
        assertEquals(listOf("gap", "size", "thickness", "twice"), labels.take(4), "the script's own, the model's, then its functions")
        assertTrue("later" !in labels, "a value is read only after it is declared")
        assertTrue("x" !in labels, "a function's parameter only in it")
        assertTrue(listOf("box", "cylinder", "volume", "param", "xParam", "sqrt", "PI").all { it in labels }, labels.toString())
        val thickness = suggestions.items.single { it.label == "thickness" }
        assertEquals(SuggestionKind.PARAMETER, thickness.kind)
        assertEquals("Length = 20 mm", thickness.signature)
        val box = suggestions.items.single { it.label == "box" }
        assertEquals("box(" to "box(width: Length, depth: Length, height: Length): Volume", box.insert to box.signature)
        assertEquals("val gap = 2.mm", suggestions.items.single { it.label == "gap" }.signature)
    }

    @Test
    fun whatIsTypedNarrowsTheSuggestionsAndIsWhatTheyReplace() {
        val source = "val size by param(40.mm)\nvolume(\"b\", box(si"
        val suggestions = scripts.suggestions(source, source.length)
        assertEquals(Span(source.length - 2, source.length), suggestions.replacing)
        assertEquals(listOf("size", "sign", "sin", "sinh"), suggestions.items.map { it.label }.take(4))
        assertTrue(suggestions.items.all { it.label.startsWith("si", ignoreCase = true) })
    }

    @Test
    fun afterADotComeUnitsOrTheFunctionsCalledOnValues() {
        assertEquals(listOf("mm", "m"), labels("box(10.m"))
        assertEquals(UNITS_BY_KOTLIN_NAME.keys.toList(), labels("box(10."))
        val members = labels("box(1.mm, 1.mm, 1.mm).")
        assertTrue(listOf("move", "rotateZ", "cut").all { it in members }, members.toString())
        assertTrue("box" !in members, "not a function of a value")
    }

    @Test
    fun afterADotComesWhatTheValueBeforeItHas() {
        // `cut` by solids or a plane, and by a plane beside it; `mirror` in a plane, and in a plane beside it.
        val solid = listOf("chamfer", "cut", "cut", "draft", "fillet", "mirror", "mirror", "move", "on", "pattern", "rotateZ", "shell")
        assertEquals(
            listOf("at"),
            labels("volume(\"b\", box(1.mm, 1.mm, 1.mm).pattern(3, around(Z, 90.deg)."),
            "a placement is moved by `at`",
        )
        assertEquals(solid, labels("volume(\"b\", box(1.mm, 1.mm, 1.mm).move(1.mm, 0.mm, 0.mm)."), "a member's call returns a solid")
        assertEquals(emptyList(), labels("volume(\"b\", box(1.mm, 1.mm, 1.mm))."), "volume(...) gives nothing to call on")
        val source = "val size by param(40.mm)\nval plate = box(size, size, 2.mm)\nval block by volume(plate.cut(plate))\n"
        assertEquals(solid, labels(source + "plate."), "a val is what it is set to")
        assertEquals(solid, labels(source + "block."), "a volume's property reads as its solid")
        assertEquals(emptyList(), labels(source + "size."), "a length has no members to call, nor units")
        assertEquals(emptyList(), labels(source + "40.mm."), "a unit on a number makes a length")
        assertEquals(listOf("pow") + UNITS_BY_KOTLIN_NAME.keys, labels("2.5."), "a decimal number has pow and the units")
        assertEquals(UNITS_BY_KOTLIN_NAME.keys.toList(), labels("val n = 3\nn."), "a whole number the units")
        assertEquals(listOf("pow") + UNITS_BY_KOTLIN_NAME.keys, labels("ratio.", parameters = mapOf("ratio" to Quantity.number(0.5))))
        assertEquals(solid, labels("fun peg(r: Length): Volume = cylinder(r, 2.mm)\npeg(1.mm)."), "a function returns what it says")
        val unknown = labels("listOf(1).first().")
        assertTrue("move" in unknown && "mm" in unknown, "what the source does not tell keeps every member and unit: $unknown")
    }

    @Test
    fun blocksLambdasAndLoopsHaveTheirOwnNames() {
        val source = "val all = listOf(1, 2).map { (a, b) -> a }\nfor ((i, v) in all.withIndex()) {\n    \n}\nval after = 0\n"
        val inLoop = labels(source, source.indexOf("    ") + 4)
        assertTrue("i" in inLoop && "v" in inLoop && "all" in inLoop, inLoop.toString())
        assertTrue("a" !in inLoop && "after" !in inLoop, inLoop.toString())
        val inLambda = labels(source, source.indexOf("a }"))
        assertTrue("a" in inLambda && "b" in inLambda, inLambda.toString())
    }

    @Test
    fun nothingIsSuggestedInAStringOrAComment() {
        assertEquals(emptyList(), labels("volume(\"bo"))
        assertEquals(emptyList(), labels("// bo"))
        assertEquals(emptyList(), labels("/* bo"))
        assertTrue(labels("val s = \"x\"\nb").isNotEmpty(), "after a closed string")
    }
}
