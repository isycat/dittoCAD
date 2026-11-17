package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every effect that scrolls or reveals, in dittoCAD and in compose-lib, does it in a frame of its own
 * ([com.isycat.compose.components.inFrameOfItsOwn]) before its first scroll: started while the composition that asked
 * for it is still being applied, a scroll measures a list anew inside it, the runtime refuses and the recomposer stops,
 * the window's panels left as they were (the elements panel on Wabeco, 2026-11-17).
 */
class EffectScrollsTest {
    @Test
    fun everyEffectThatScrollsWaitsForAFrameOfItsOwnFirst() {
        val faults = sources().flatMap { file -> scrollsTooSoon(file.readText()).map { "${file.relativeTo(root).path}: $it" } }
        assertEquals(emptyList(), faults)
    }

    @Test
    fun anEffectThatScrollsAtOnceIsFound() {
        val early = "LaunchedEffect(wanted) {\n    if (wanted != null) list.reveal(index, faded)\n}\n"
        val waits = "LaunchedEffect(wanted) {\n    inFrameOfItsOwn()\n    list.scrollToItem(index)\n}\n"
        assertEquals(listOf("line 2 scrolls before a frame of its own"), scrollsTooSoon(early))
        assertEquals(emptyList(), scrollsTooSoon(waits))
    }

    private val root = File("..").canonicalFile

    private fun sources(): List<File> = (
        root.listFiles().orEmpty().filter {
            it.name.startsWith("dittocad-")
        } + root.resolve("compose-lib")
        )
        .flatMap { module -> module.resolve("src").listFiles().orEmpty().filter { it.name.endsWith("Main") || it.name == "main" } }
        .flatMap { it.walkTopDown().filter { file -> file.extension == "kt" }.toList() }
}

/** The lines of [source] where a `LaunchedEffect` scrolls or reveals before [com.isycat.compose.components.inFrameOfItsOwn]. */
internal fun scrollsTooSoon(source: String): List<String> {
    val faults = ArrayList<String>()
    EFFECT.findAll(source).forEach { start ->
        val open = source.indexOf('{', start.range.last)
        if (open < 0) return@forEach
        var depth = 0
        var end = open
        while (end < source.length) {
            if (source[end] == '{') depth++
            if (source[end] == '}' && --depth == 0) break
            end++
        }
        val body = source.substring(open, end)
        val scroll = SCROLL.find(body) ?: return@forEach
        val waited = body.indexOf("inFrameOfItsOwn()").takeIf { it >= 0 }
        if (waited == null || waited > scroll.range.first) {
            faults += "line ${source.substring(0, open + scroll.range.first).count { it == '\n' } + 1} scrolls before a frame of its own"
        }
    }
    return faults
}

private val EFFECT = Regex("""\bLaunchedEffect\s*\(""")
private val SCROLL =
    Regex(
        """\.(scrollToItem|animateScrollToItem|scrollTo|animateScrollTo|scrollBy|animateScrollBy|bringIntoView|reveal|requestScrollToItem)\(""",
    )
