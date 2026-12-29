package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Delete on what other features build on never leaves them broken unsaid (regression case 652): the heads-up place names
 * them and asks whether they go too (Enter), stay (K) or nothing is done (Escape). One undo step either way.
 */
class DeleteDependentsTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)
    private val block = FeatureId("F1")

    private fun filleted(): FeatureId {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val edge = Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, setOf(FaceName("F1.top"), FaceName("F1.side0"))))))
        assertTrue(workspace.runCommand(Commands.FILLET))
        workspace.answerQuestion("Enter")
        session.view.select(Selection.Empty)
        return session.part.features.last().id
    }

    private fun deleteBlock(): Question {
        session.view.select(Selection.Feature(block))
        assertTrue(workspace.runCommand(Commands.DELETE))
        return assertNotNull(session.question(), "a question, not a delete")
    }

    @Test
    fun deleteAsksAboutWhatBuildsOnItAndChangesNothingUntilAnswered() {
        val fillet = filleted()
        val before = session.part
        val question = deleteBlock()
        assertEquals(DELETE_QUESTION, question.tag)
        assertEquals("1 element builds on block", question.text)
        assertEquals(listOf("Cancel", "Keep them", "Delete all 2"), question.answers.map { it.label })
        assertTrue(before === session.part, "nothing deleted yet")
        assertTrue(workspace.answerQuestion("Escape"))
        assertTrue(before === session.part, "Escape does nothing")
        assertNull(session.question())
        assertTrue(session.part.features.any { it.id == fillet })
    }

    @Test
    fun enterDeletesWhatBuildsOnItTooAsOneStep() {
        filleted()
        deleteBlock()
        assertTrue(workspace.answerQuestion("Enter"))
        assertEquals(emptyList(), session.part.features.map { it.name })
        assertEquals(emptyList(), session.evaluation.problems)
        session.undo()
        assertEquals(2, session.part.features.size, "one undo brings both back")
    }

    @Test
    fun keepThemDeletesItAloneAndWhatBuildsOnItSaysWhatItLacks() {
        val fillet = filleted()
        deleteBlock()
        checkNotNull(session.question()).answers.single { it.label == "Keep them" }.give()
        assertEquals(listOf(fillet), session.part.features.map { it.id })
        assertNull(session.question())
    }

    @Test
    fun deleteOnWhatNothingBuildsOnDeletesAtOnce() {
        val fillet = filleted()
        session.view.select(Selection.Feature(fillet))
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertNull(session.question())
        assertEquals(listOf(block), session.part.features.map { it.id })
    }

    @Test
    fun anEditMadeWhileItAsksMakesTheQuestionMoot() {
        filleted()
        deleteBlock()
        session.update(block) { it.copy(name = "brick") }
        assertNull(session.question(), "the part changed: the question is moot")
    }
}
