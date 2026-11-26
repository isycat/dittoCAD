package dittocad.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * No lookup by id scans a list (PERF-51): a part, assembly, drawing, feature, element, sketch curve, command or any other
 * thing kept by its id is found by a map of them, made once where it is kept, and a face by its name through its body's
 * ([dittocad.kernel.topology.Body.faceOfName]) or its scene's ([dittocad.viewport.Scene.keyNamed]). A scan by id costs
 * the length of the list each time, and every item of it where asked for each item. Any code of dittoCAD's own that finds
 * one by going along the list fails here.
 */
class LookupByIdRuleTest {
    @Test
    fun nothingIsLookedUpByIdAlongAList() {
        val roots = File("..").canonicalFile.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("dittocad-") }
        val scans = roots.flatMap { module -> SOURCES.map { File(module, it) } }.filter { it.isDirectory }
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList() }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { at, line ->
                    "${file.relativeTo(File("..").canonicalFile)}:${at + 1}".takeIf { RULES.any { it.containsMatchIn(line) } }
                }
            }
            .sorted()
        assertEquals(emptyList(), scans, "looked up by id along a list")
    }

    private companion object {
        val SOURCES = listOf("src/commonMain/kotlin", "src/jvmMain/kotlin", "src/wasmJsMain/kotlin", "src/main/kotlin")
        const val ALONG = """\.(firstOrNull|first|find|singleOrNull|single|indexOfFirst|indexOfLast|lastOrNull|last|any|none|count)"""
        val RULES = listOf(
            // Anything by its id: { it.id == x }, { p -> p.id == x }.
            Regex("""$ALONG\s*\{\s*(it|(\w+)\s*->\s*\3)\.id\s*==[^|{}]*}"""),
            // A face by its name, on a body or among a scene's faces.
            Regex("""faces\??$ALONG\s*\{\s*(it|(\w+)\s*->\s*\3)(\.face)?\.name(\.value)?\s*==[^|{}]*}"""),
            Regex("""$ALONG\s*\{\s*it\.body\s*==[^|{}]*&&\s*it\.face\.name(\.value)?\s*==[^|{}]*}"""),
        )
    }
}
