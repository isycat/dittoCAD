package dittocad.kernel

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * No number is chosen: a named number is a format's or a standard's own value, the shape of a structure, or one of those
 * still to be replaced listed in docs/arbitrary-numbers.tsv by what it is. The list only shrinks: a named number not on
 * it fails, and so does a line of it whose number is gone, so it is taken off as it is replaced.
 */
class ArbitraryNumbersRuleTest {
    @Test
    fun everyNamedNumberIsListedAndTheListHoldsNoNumberGone() {
        val root = File("..").canonicalFile
        val found = (RESULTS + INTERFACE).flatMap { module -> namedNumbers(root, module) }
        val listed = File(root, LIST).readLines().drop(1).filter { it.isNotBlank() }
        val (missing, gone) = (found - listed.toSet()) to (listed - found.toSet())
        assertEquals(emptyList(), missing.sorted(), "named numbers not in $LIST: replace each, never add it")
        assertEquals(emptyList(), gone.sorted(), "lines of $LIST whose number is gone: take them off")
        assertEquals(found.size, listed.size, "$LIST lists each number once")
    }

    private fun namedNumbers(root: File, module: String): List<String> = SOURCES.flatMap { source ->
        File(root, "$module/src/$source").takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile && it.name.endsWith(".kt") }
            ?.sortedBy { it.path }?.toList().orEmpty()
    }.flatMap { file ->
        val path = file.relativeTo(root).invariantSeparatorsPath
        file.readLines().mapNotNull { CONST.matchEntire(it) }.filter { NUMBER.matches(it.groupValues[2]) }.mapNotNull { found ->
            val (name, value) = found.groupValues[1] to found.groupValues[2]
            val kind = kindOf(path, name)
            "$kind\t$path\t$name\t$value".takeIf { module in RESULTS || kind in INTERFACE_KINDS }
        }
    }

    private fun kindOf(path: String, name: String): String = when {
        FORMAT.containsMatchIn("$path $name") -> "format"
        STRUCTURE.matches(name) -> "structure"
        TIME.containsMatchIn(name) -> if (path.startsWith("dittocad-ui/")) "design" else "time"
        ITERATIONS.containsMatchIn(name) -> "iterations"
        "SAMPLES" in name -> "samples"
        CAPS.containsMatchIn(name) -> "caps"
        else -> "thresholds"
    }

    private companion object {
        const val LIST = "docs/arbitrary-numbers.tsv"

        // Modules whose numbers change what is made, measured, read or written.
        val RESULTS = listOf(
            "dittocad-kernel",
            "dittocad-model",
            "dittocad-exchange",
            "dittocad-constraints",
            "dittocad-drawing",
            "dittocad-numbers",
            "dittocad-code",
            "dittocad-code-kotlin",
        )

        // The interface's own sizes, colours and timings are its design; its caps, steps, samples and waits are listed.
        val INTERFACE = listOf("dittocad-ui", "dittocad-render", "dittocad-viewport", "dittocad-desktop", "dittocad-web")
        val INTERFACE_KINDS = setOf("caps", "iterations", "samples", "time")
        val SOURCES = listOf("commonMain", "jvmMain", "wasmJsMain")

        val CONST = Regex("""\s*(?:private |internal )?const val ([A-Z][A-Z0-9_]*)\s*(?::\s*\w+\s*)?=\s*(.+?)\s*""")
        val NUMBER = Regex("""-?[0-9][0-9_.]*(e-?[0-9]+)?[fFL]?(\s*(shl|\*|/)\s*[0-9.]+)?""")
        val FORMAT = Regex(
            """archive/|picture/PictureSize|Sha256|f3d/Sab|CAP_HEIGHT|TextGlyphs|Part21\.kt (MOST_(DIGITS|EXPONENT)|HEX)|""" +
                """BigIntFunctions|Decimals\.kt MAX_EXACT_POWER|CHANNEL""",
        )
        val STRUCTURE = Regex(
            "VERTICES|CORNERS|TRIANGLE|CORNER_NUMBERS|MOST|PAIR_SHIFT|PAIR_MASK|BITS|SHIFT|MASK|AXES|DIMENSIONS|" +
                "COORDINATES|HOMOGENEOUS|TEN|HALF|TWO|THREE|FOUR|ONE",
        )
        val TIME = Regex("MILLIS|SECONDS|NANOS")
        val ITERATIONS = Regex("STEPS|HALVINGS|ITERATIONS|PASSES|TRIES|RETRIES|SETTLING|ROUNDS|HOPS")
        val CAPS = Regex("BUDGET|WORK$|_WORK|LIMIT|MOST|MAX|CAP|CELLS|DEPTH|ALLOWANCE|ROOM|CAPACITY|LONGEST|FURTHEST|COUNT")
    }
}
