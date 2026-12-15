package dittocad.kernel

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The same document and the same edit give the same result every run. Faces, edges, vertices and the other shapes of a
 * body hash by identity, so a hash set or map of them is walked in an order that changes from run to run; a set of faces
 * gathered so and read in its order made one face move of the buggy refused on some runs and made on others. Every set
 * and map in the headless modules keeps the order its keys were put in (LinkedHashSet, LinkedHashMap, mutableSetOf,
 * mutableMapOf); a plain HashSet or HashMap is not used there, even for keys that hash by value, so that none is left
 * for a key that does not.
 */
class HashOrderRuleTest {
    @Test
    fun everySetAndMapKeepsTheOrderItsKeysCameIn() {
        val root = File("..").canonicalFile
        val files = MODULES.flatMap { module ->
            File(root, "$module/src").listFiles().orEmpty().filter { it.isDirectory && it.name.endsWith("Main") }.sortedBy { it.name }
                .flatMap { main -> main.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }.toList() }
        }
        // The kernel's own sources are among them: a rule that read nothing would pass whatever the code did.
        assertTrue(files.any { it.name == "Topology.kt" }, "no sources read from $root")
        val found = files.flatMap { file ->
            file.readLines().withIndex().filter { (_, line) ->
                val code = line.trimStart()
                !code.startsWith("//") && !code.startsWith("*") && !code.startsWith("import ") && UNORDERED.any { it.containsMatchIn(line) }
            }.map { (index, line) -> "${file.relativeTo(root).invariantSeparatorsPath}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), found, "keep the order keys came in: LinkedHashSet, LinkedHashMap, mutableSetOf, mutableMapOf")
    }

    private companion object {
        val MODULES = listOf(
            "dittocad-numbers",
            "dittocad-kernel",
            "dittocad-exchange",
            "dittocad-model",
            "dittocad-constraints",
            "dittocad-drawing",
        )
        val UNORDERED = listOf(
            Regex("""(?<![\w.])(java\.util\.)?Hash(Set|Map)\s*[(<]"""),
            Regex("""::Hash(Set|Map)\b"""),
            Regex("""\bhash(Set|Map)Of\b"""),
            Regex("""\.toHashSet\(\)"""),
        )
    }
}
