package dittocad.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 489, checked in the exe: a value typed live is taken as typing pauses, and Escape puts it back whole, the
 * model as it was and nothing of the edit left to undo; Enter keeps it as a step.
 */
class LiveValueEscapeTest {
    private val session =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first, "block")
    private val block = FeatureId("F1")

    private fun distance() = (session.part.feature(block).definition as ExtrudeFeature).distance

    private fun edit() = ValueEdit(distance(), distance(), takesUnchanged = false).also { edit ->
        edit.session = session
        edit.focused = true
        edit.check = { FieldCheck.Valid(null, "$it mm") }
        edit.onCommit = { written ->
            session.change(
                session.part.updating(block) {
                    it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = written))
                },
            )
        }
    }

    private fun ValueEdit.type(text: String) {
        value = value.copy(text = text)
        preview()
    }

    @Test
    fun escapeAfterValuesTakenLiveLeavesNothingToUndo() {
        val edit = edit()
        edit.type("35")
        assertEquals("35 mm", distance())
        // A later pause takes the next value from the box going on, as the definition changed under it.
        edit.goOn(distance(), distance())
        edit.type("36")
        assertEquals("36 mm", distance())
        edit.putBack()
        assertEquals("20 mm", distance())
        assertEquals(emptyList(), session.undoSteps, "nothing of the edit left to undo")
    }

    /**
     * A box whose definition stays as it opened, as a tapped handle's does, taken live into a value, then typed back to
     * the one it opened with: the model goes back as it stood, nothing left to undo (owner, 2026-11-24: rotated into an
     * error, 0 typed back did nothing).
     */
    @Test
    fun theValueABoxOpenedWithTypedBackPutsTheModelBack() {
        val opened = distance()
        val edit = edit()
        edit.type("35")
        assertEquals("35 mm", distance())
        edit.type("20")
        assertEquals(opened, distance(), "typed back, it stands as it did")
        assertEquals(emptyList(), session.undoSteps, "nothing of the edit left to undo")
        edit.type("36")
        assertEquals("36 mm", distance(), "and it goes on taking what is typed")
    }

    /** A value set from elsewhere while its box holds it selected whole, as a drag's each step sets it, stays selected whole. */
    @Test
    fun aValueSelectedWholeStaysSoAsItIsSetAnew() {
        val edit = edit()
        edit.value = edit.value.copy(selection = valueRange(distance()))
        edit.goOn("20.35 mm", "20.35 mm")
        assertEquals(TextFieldValue("20.35 mm", TextRange(0, "20.35".length)), edit.value)
        edit.value = edit.value.copy(selection = TextRange(1))
        edit.goOn("7 mm", "7 mm")
        assertEquals(TextRange(1), edit.value.selection, "a caret stays where it was")
    }

    @Test
    fun enterKeepsWhatWasTypedAsAStep() {
        val edit = edit()
        edit.type("35")
        edit.commit(entered = true)
        assertEquals("35 mm", distance())
        assertTrue(session.undoSteps.isNotEmpty())
    }
}
