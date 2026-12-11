package dittocad.kernel

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A single face, edge or vertex is looked up in the maps the body keeps (Body.faceCalled, faceNamed, facesCalled,
 * facesAnswering, facesCalledAny, facesAnsweringAny, facesOn, edgesEnding), never found by walking every face or edge of the body: a walk per lookup turns
 * a k-step edit into k times the body's size.
 */
class LookupsRuleTest {
    @Test
    fun noLookupWalksTheWholeBody() {
        val root = File("..").canonicalFile
        val found = MODULES.flatMap { module ->
            File(root, "$module/src").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") && "Main" in it.path }
                .sortedBy { it.path }.flatMap { file ->
                    file.readLines().withIndex().filter { (_, line) -> SCANS.any { it.containsMatchIn(line) } }
                        .map { (index, line) -> "${file.relativeTo(root).invariantSeparatorsPath}:${index + 1}: ${line.trim()}" }
                }.toList()
        }
        assertEquals(emptyList(), found, "look these up in the body's maps instead of walking it")
    }

    private companion object {
        val MODULES = listOf("dittocad-kernel", "dittocad-model", "dittocad-exchange", "dittocad-ui", "dittocad-drawing")
        private const val ONE = """(first|firstOrNull|single|singleOrNull|find|any|none|filter|count)"""
        val SCANS = listOf(
            // One face by its own name.
            Regex("""\.faces\.$ONE \{ it\.name == [\w.()]+ }"""),
            // One face by a name it answers to.
            Regex("""\.faces\.$ONE \{ (it\.name == [\w.()]+ \|\| )?[\w.()]+ in it\.origins }"""),
            // The faces called by any of a group of names, or answering to any of them.
            Regex("""\.faces\.$ONE \{ (it|(\w+) ->) (it|\2)\.name in """),
            // The faces an edge lies on.
            Regex("""\.faces\.$ONE \{ \w+ in it\.edges }"""),
            // The edges at a vertex.
            Regex("""(?<!face)\.edges\.$ONE \{ it\.startVertex === (\w+) \|\| it\.endVertex === \2 }"""),
        )
    }
}
