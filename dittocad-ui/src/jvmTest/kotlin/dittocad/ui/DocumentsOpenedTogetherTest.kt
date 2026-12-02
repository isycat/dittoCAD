package dittocad.ui

import java.util.concurrent.Executor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Documents opened together, as several files named at launch are, each come: a run supersedes only its own
 * document's earlier runs, never another document's, which then never came and stayed loading.
 */
class DocumentsOpenedTogetherTest {
    private val handed = ArrayDeque<() -> Unit>()
    private val waiting = ArrayDeque<Runnable>()
    private val engine = EngineThread(deliver = handed::addLast, engine = Executor(waiting::addLast))

    @AfterTest
    fun closeEngine() = engine.close()

    private fun settle() {
        while (waiting.isNotEmpty() || handed.isNotEmpty()) {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
            while (handed.isNotEmpty()) handed.removeFirst()()
        }
    }

    @Test
    fun eachOfSeveralDocumentsOpenedTogetherComes() {
        val first = Session(SampleModel.document(), "first", evaluations = engine)
        val second = Session(BracketModel.document(), "second", evaluations = engine)
        settle()
        assertFalse(first.evaluating, "the first document opened stays loading: the second's run superseded it")
        assertFalse(second.evaluating)
        assertEquals(listOf(true, true), listOf(first, second).map { it.scene.faces.isNotEmpty() })
    }

    @Test
    fun anEditSupersedesOnlyItsOwnDocumentsEarlierRuns() {
        val first = Session(SampleModel.document(), "first", evaluations = engine)
        settle()
        val second = Session(BracketModel.document(), "second", evaluations = engine)
        assertTrue(second.evaluating)
        // An edit of the first, asked for before the second's opening has run.
        first.changeDocument(first.document.withParameter("extra", "1 mm"))
        settle()
        assertFalse(second.evaluating, "an edit elsewhere left the second document loading")
    }

    /**
     * A document edited before its opening's evaluation came, as a new document is given its first box at once, takes
     * the edit's evaluation in its place: the opening's card goes with it, never left over the model saying it meshes.
     */
    @Test
    fun aDocumentEditedAsItOpensStopsSayingItOpens() {
        val opened = Session(SampleModel.document(), "opened", evaluations = engine)
        opened.changeDocument(opened.document.withParameter("extra", "1 mm"))
        settle()
        assertFalse(opened.evaluating)
        assertNull(opened.loading, "the opening's card left over the model")
    }
}
