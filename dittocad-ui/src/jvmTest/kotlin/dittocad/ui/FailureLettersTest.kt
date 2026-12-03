package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Problem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * UX-33: a failure says where it is by lighting it, never by numbers. A face it cannot name in words is said by a
 * letter, `face A`, that the viewport shows on the face; and no failure the kernel or the evaluation writes names a face
 * or an edge by a number of its own.
 */
class FailureLettersTest {
    @Test
    fun aRefusalLettersTheFacesItNamesAndLightsThem() {
        val session = Session(Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first, "plate")
        session.refuse(Problem("F1.side0 cannot move past F1.side1", faces = listOf(FaceName("F1.side0"))))
        val refused = session.failures().first()
        assertEquals("face A cannot move past face B", refused.why)
        assertEquals(listOf("A" to FaceName("F1.side0"), "B" to FaceName("F1.side1")), refused.lettered)
        assertEquals(setOf(FaceName("F1.side0"), FaceName("F1.side1")), refused.faces, "both lit")
    }

    /** Every failure text the kernel and the evaluation write: none names a face, an edge or a corner by a number. */
    @Test
    fun noFailureTextNamesAFaceOrAnEdgeByANumber() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val sources = listOf("dittocad-kernel", "dittocad-model").flatMap { module ->
            File(root, "$module/src/commonMain").walk().filter { it.extension == "kt" }.toList()
        }
        assertTrue(sources.size > 100, "the sources found: ${sources.size}")
        val numbered = Regex("""\b(?:face|edge|corner|vertex|loop)s? #?\d""", RegexOption.IGNORE_CASE)
        val found = sources.flatMap { file ->
            file.readLines().withIndex().filter { (_, line) ->
                val code = line.trim()
                !code.startsWith("*") && !code.startsWith("//") &&
                    STRING.findAll(code).any { numbered.containsMatchIn(it.value) }
            }.map { (index, line) -> "${file.name}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), found, "failure texts naming a face or an edge by a number")
    }

    /** Every refusal the interface writes in place offers at least one thing to try. */
    @Test
    fun everyRefusalOffersSomethingToTry() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val sources = File(root, "dittocad-ui/src/commonMain").walk().filter { it.extension == "kt" }.toList()
        val call = "refuse(Problem("
        val bare = sources.flatMap { file ->
            val text = file.readText()
            generateSequence(text.indexOf(call)) { text.indexOf(call, it + 1).takeIf { next -> next >= 0 } }
                .takeWhile { it >= 0 }
                .filterNot { start -> "remedy =" in callAt(text, start + call.length) }
                .map { start -> "${file.name}:${text.take(start).count { it == '\n' } + 1}" }
                .toList()
        }
        assertEquals(emptyList(), bare, "refusals that offer nothing to try")
    }

    // The arguments of the call whose opening bracket ends just before [from], up to its closing bracket.
    private fun callAt(text: String, from: Int): String {
        var depth = 1
        val end = (from until text.length).first { index ->
            when (text[index]) {
                '(' -> depth++
                ')' -> depth--
            }
            depth == 0
        }
        return text.substring(from, end)
    }

    private companion object {
        val STRING = Regex(""""(?:[^"\\]|\\.)*"""")
    }
}
