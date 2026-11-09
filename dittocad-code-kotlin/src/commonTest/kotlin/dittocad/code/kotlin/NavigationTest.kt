package dittocad.code.kotlin

import dittocad.code.Declaration
import dittocad.code.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where a script's names lead, and a name renamed with every use of its declaration. */
class NavigationTest {
    private val scripts = KotlinScripts()

    private val source = """
        val size by param(40.mm)
        fun twice(x: Length) = x * 2
        val gap = twice(size)
        for (i in 0 until 2) volume("b${'$'}i", box(size, gap, size).move((i * 10).mm, 0.mm, 0.mm))
    """.trimIndent()

    private fun span(of: String, from: Int = 0) = source.indexOf(of, from).let { Span(it, it + of.length) }

    @Test
    fun aNameLeadsToWhereItIsDeclaredOrToTheModelsParameter() {
        val use = source.indexOf("twice(size)")
        assertEquals(Declaration.InSource(span("size")), scripts.declarationAt(source, use + "twice(".length + 1))
        assertEquals(Declaration.InSource(span("twice")), scripts.declarationAt(source, use + 2), "a call leads to the function")
        assertEquals(Declaration.InSource(span("x", source.indexOf("twice("))), scripts.declarationAt(source, source.indexOf("x * 2")))
        assertEquals(Declaration.InSource(span("size")), scripts.declarationAt(source, source.indexOf("size")), "a declaration is itself")
        assertEquals(Declaration.OfModel("w"), scripts.declarationAt("volume(\"b\", box(w, w, w))", 17, setOf("w")))
        assertNull(scripts.declarationAt(source, source.indexOf("box")), "the library's functions are not the script's")
        assertNull(scripts.declarationAt(source, source.indexOf("move")), "nor a member after a dot")
    }

    @Test
    fun aRenameChangesTheDeclarationAndEveryUseOfItAlone() {
        val renamed = scripts.renamed(source, source.indexOf("twice(size)") + 7, "side")
        assertEquals(source.replace("size", "side"), renamed)
        val loop = scripts.renamed(source, source.indexOf("i in"), "k")
        assertEquals(
            source.replace("(i in", "(k in").replace("b${'$'}i", "b${'$'}k").replace("(i * 10)", "(k * 10)"),
            loop,
            "string templates too",
        )
        val shadowed = "val a = 1\nval b = listOf(1).map { a -> a + 1 }\nval c = a + 2"
        assertEquals(
            "val n = 1\nval b = listOf(1).map { a -> a + 1 }\nval c = n + 2",
            scripts.renamed(shadowed, 4, "n"),
            "the lambda's own a stays",
        )
        assertNull(scripts.renamed(source, source.indexOf("gap"), "size"), "a name already read there")
        assertNull(scripts.renamed(source, source.indexOf("gap"), "val"), "a word Kotlin keeps")
        assertNull(scripts.renamed(source, source.indexOf("box"), "cube"), "the library's own names")
    }
}
