package dittocad.ui

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the model and the kernel say when something cannot be made is said in every language: each sentence they have is
 * in [PROBLEM_CATALOGUE], and each language has its message.
 */
class ProblemCatalogueTest {
    @AfterTest
    fun backToEnglish() = Language.speak(Language.English)

    private val root = File("..").canonicalFile

    @Test
    fun `every language says every sentence`() {
        val ids = idsIn("en")
        assertTrue(ids.size > 600, "sentences: ${ids.size}")
        listOf("de", "sv", "zh-Hans", "zh-Hant", "ja", "ko").forEach { tag ->
            assertEquals(emptyList(), (ids - idsIn(tag)).toList(), "$tag lacks")
        }
    }

    @Test
    fun `a sentence is said in the language spoken with its names and sizes kept`() {
        val said = "the radius is too large for fillet 7: the fillet would run past 12 mm"
        assertEquals(said, FailureWords.said(said))
        Language.speak(Language.German)
        assertEquals("Der Radius ist zu groß für fillet 7: Die Verrundung würde über 12 mm hinauslaufen", FailureWords.said(said))
        Language.speak(Language.Japanese)
        assertEquals("半径がfillet 7には大きすぎます：フィレットが12 mmを越えてしまいます", FailureWords.said(said))
    }

    @Test
    fun `a blend that cannot be made is explained in the language spoken`() {
        Language.speak(Language.Swedish)
        val said = "the radius does not fit along this edge: it would leave the edge as it is"
        assertEquals("Får inte plats längs den här kanten (radius): kanten skulle förbli som den är", FailureWords.said(said))
        assertEquals(
            "Behåll storleken den hade, eller flytta ytorna bredvid",
            FailureWords.said("keep the size it had, or move the faces beside it"),
        )
    }

    @Test
    fun `a sentence made of pieces is said piece by piece and one it does not have stays as it was said`() {
        Language.speak(Language.Swedish)
        assertEquals("nothing like it was ever said", FailureWords.said("nothing like it was ever said"))
        assertEquals("Skapa en volym i delen", FailureWords.said("make a volume in the part"))
    }

    @Test
    fun `every sentence the model and the kernel start a failure with is in the catalogue`() {
        val known = PROBLEM_CATALOGUE.map { it.first.trim() }.toSet()
        val call = Regex("""(?:Problem|Failure|fail|SketchSetupFailure)\(\s*(?:FailureKind\.\w+,\s*)?"((?:[^"\\]|\\.)*)"""")
        val missing = listOf("dittocad-model", "dittocad-kernel", "dittocad-drawing")
            .flatMap { module -> File(root, "$module/src/commonMain").walkTopDown().filter { it.name.endsWith(".kt") }.toList() }
            .flatMap { file ->
                file.readLines().flatMap { line -> call.findAll(line).map { sentence(it.groupValues[1]) }.toList() }
            }
            .filter { it.any(Char::isLetter) && '$' !in it && it.trim() !in known }
            .distinct()
        assertEquals(emptyList(), missing, "sentences the catalogue lacks")
    }

    private fun sentence(literal: String): String = literal.replace("\\\"", "\"").replace(Regex("""\$\{[^}]*}|\$\w+"""), "{}").trim()

    private fun idsIn(tag: String): Set<String> = File("src/fluent/strings/$tag/problems.ftl").readLines().filter {
        it.startsWith("problem-")
    }.map { it.substringBefore(" = ") }.toSet()
}
