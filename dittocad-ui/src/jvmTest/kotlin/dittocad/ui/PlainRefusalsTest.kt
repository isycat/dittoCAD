package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Problem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a refusal says is of the model, never of the kernel's own working: in every language, for every sentence the
 * kernel has; its card says what to try, the large heads-up only what failed.
 */
class PlainRefusalsTest {
    @AfterTest
    fun backToEnglish() = Language.speak(Language.English)

    private fun filleted(radius: String): Session {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        return Session(block.adding("Fillet", BlendFeature(listOf(edge), radius)).first, "block")
    }

    @Test
    fun aSearchThatDidNotSettleIsSaidWithoutItsNumbers() {
        assertEquals("This shape cannot be made here yet", FailureWords.said(LOST))
        assertEquals("face A cannot be drawn", FailureWords.said("face A cannot be drawn: $LOST"))
        assertEquals("the radius is too large for this", FailureWords.said("the radius is too large for this; its last steps 3 mm"))
        Language.speak(Language.German)
        assertEquals("Diese Form kann hier noch nicht erzeugt werden", FailureWords.said(LOST))
    }

    @Test
    fun noSentenceOfTheKernelsWorkingReachesTheUserInAnyLanguage() = Language.entries.forEach { language ->
        Language.speak(language)
        val said = PROBLEM_CATALOGUE.map { (sentence, _) -> sentence.replace("{}", "12 mm") }.map { it to FailureWords.said(it) }
        assertEquals(emptyList(), said.filter { (_, words) -> PlainRefusals.ofWorking(words) }, "$language")
        assertTrue(said.none { (_, words) -> words.isBlank() }, "$language")
    }

    @Test
    fun itsCardSaysWhatToTryAndTheReportKeepsItAll() {
        val session = filleted("4 mm")
        val fillet = session.part.features.last()
        val failure = session.failureOf(Problem(LOST, fillet.id))
        assertEquals("This shape cannot be made here yet", failure.why)
        assertEquals("a smaller size, or fewer edges at a time", failure.hint)
    }

    @Test
    fun applyingOneThatFailedNamesItInTheHeadsUpAndLeavesTheReasonToItsCard() {
        val session = filleted("90 mm")
        val fillet = session.part.features.last().id
        session.openFeatureEditor(fillet)
        session.applyTool()
        assertTrue(session.toolOpen, "it stays open, its values there to change")
        assertEquals("Fillet failed", assertNotNull(session.view.announced).name)
        assertNotNull(session.failures().single().why)
    }

    private companion object {
        const val LOST = "the curve where two surfaces cross at 48.3693\u00b0 was lost: Newton's method did not settle on it from " +
            "12.4676 mm off the surfaces and 17.8868 mm past a border, its last steps 910.5878 mm 2130.8662 mm 1140.3345 mm; " +
            "its last two points lie 1140.3345 mm apart, a surface 0 mm and 0 mm from them with its nearest points 1140.3345 mm apart"
    }
}
