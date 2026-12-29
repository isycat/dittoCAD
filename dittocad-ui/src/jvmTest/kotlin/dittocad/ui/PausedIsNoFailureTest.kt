package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A feature left a no-op because what it acts on is gone is paused, which is often wanted or passing: no failure. Its row
 * says so as it did; it is never marked on the model nor counted as a problem, it waits behind the warning sign, and its
 * inspector card is a warning (regression case 693). Rows never grow with what they say (694); Edit, Suppress and Delete
 * are icons where their names do not fit (696).
 */
@OptIn(ExperimentalTestApi::class)
class PausedIsNoFailureTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    @Test
    fun aFeaturePausedOnAFaceGoneIsAWarningNeverAFailureOnTheModel() {
        val session = Session(block.adding("raise", FaceMoveFeature(FaceReference("F9.top"), "5 mm")).first, "block")
        val raise = session.part.features.last()
        assertTrue(session.pausedWhy(raise) != null, "its row still says it is paused")
        assertTrue(session.failures().none { it.feature == raise.id }, "no failure marked on the model")
        assertEquals(emptyList(), session.failedProblems(), "no problem counted")
        val warning = session.warnings().single { raise.name in it.words }
        assertTrue("paused" in warning.words, warning.words)
        val card = session.failureOf(session.evaluation.problems.single { it.feature == raise.id })
        assertTrue(card.paused, "its inspector card is a warning")
        assertEquals("${raise.name} is paused", card.what)
        assertTrue(card.fixes.any { it.label.startsWith("Pick a face in place of") }, "and still offers to pick a face")
    }

    @Test
    fun aRealFailureStaysAFailure() {
        val session = Session(block.adding("sunk", FaceMoveFeature(FaceReference("F1.top"), "-25 mm")).first, "block")
        val sunk = session.part.features.last()
        assertEquals(null, session.pausedWhy(sunk))
        assertTrue(session.failures().any { it.feature == sunk.id }, "shown on the model")
        assertFalse(session.failureOf(session.failedProblems().single()).paused)
    }

    @Test
    fun aRowNoteIsOneLineWhateverItSays() = uiTest {
        val long = "side 2 of \"plate\" cannot move 7 mm that way: the offsets of the faces round a corner do not meet at one point"
        setContent { MaterialTheme { Box(Modifier.width(160.dp)) { RowNote(long) } } }
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithTag(ROW_NOTE).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.single().lineCount, "one line; the whole in its tooltip")
    }

    @Test
    fun editSuppressAndDeleteAreIconsWhereTheirNamesDoNotFit() = uiTest {
        val named = listOf("Edit extrusion" to FixRole.EDIT, "Suppress extrusion" to FixRole.SUPPRESS, "Delete extrusion" to FixRole.DELETE)
        setContent {
            DittoTheme {
                Box(Modifier.width(200.dp)) {
                    FailureCard(
                        Failure(
                            "extrusion failed",
                            null,
                            fixes = named.map { (label, role) ->
                                Fix(label, role) {}
                            },
                        ),
                        inline = true,
                    )
                }
            }
        }
        named.forEach { (title, _) -> onNodeWithContentDescription(title).fetchSemanticsNode() }
    }
}
