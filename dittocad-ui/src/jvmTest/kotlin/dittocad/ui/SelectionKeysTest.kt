package dittocad.ui

import dittocad.model.document.BodyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner report 649. Every single key bound to a command for the
 * selection, pressed with each kind of thing picked, either runs its command or says at the heads-up place why it
 * cannot and what to pick: never nothing. M moves whatever is picked through the one Move.
 */
class SelectionKeysTest {
    /** A bracket with a sketch drawn beside it, and [pick] picked in it. */
    private fun bracket(pick: (Session) -> Selection): Pair<Workspace, Session> {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        session.newSketch()
        session.view.sketch.open(null)
        session.view.select(pick(session))
        return Workspace(session) to session
    }

    private val picks: Map<String, (Session) -> Selection> = mapOf(
        "nothing" to { _ -> Selection.Empty },
        "a face" to { session -> Selection.Faces(listOf(session.view.shown.faces.first())) },
        "an edge" to { session -> Selection.Edges(listOf(Pickables(session.view.shown).edges.first().key)) },
        "a vertex" to { session -> Selection.Vertices(listOf(Pickables(session.view.shown).vertices.keys.first())) },
        "a volume" to { session -> Selection.Body(BodyId(session.view.shown.bodies.first().id)) },
        "the part" to { session -> Selection.Part(session.active) },
        "a sketch" to { session -> Selection.Feature(session.part.features.last().id) },
    )

    @Test
    fun everySingleKeyForTheSelectionRunsOrSaysWhyWhateverIsPicked() {
        val keys = Workspace().let { workspace ->
            workspace.keymap.bound.filter { (id, keys) ->
                keys.length == 1 && workspace.commands.firstOrNull { it.id == id }?.forSelection == true
            }.values.distinct()
        }
        assertTrue(keys.isNotEmpty(), "single keys bound to commands for the selection")
        val silent = picks.flatMap { (what, pick) ->
            keys.mapNotNull { key ->
                val (workspace, session) = bracket(pick)
                val ran = workspace.commandsRun.size
                val handled = workspace.runKeys(key)
                val spoke = workspace.commandsRun.size > ran || session.view.announced != null || session.view.waiting != null
                "$key with $what".takeUnless { handled && spoke }
            }
        }
        assertEquals(emptyList(), silent, "keys that did nothing and said nothing")
    }

    @Test
    fun mMovesAFacePickedAsMoveFaceAndWaitsForWhatToMoveOnAnEdge() {
        val (workspace, session) = bracket(picks.getValue("a face"))
        val before = session.part.features.size
        assertTrue(workspace.runKeys("M"), "M runs on a face")
        assertTrue(session.part.features.size > before || session.toolOpen, "and moves it as Move face")
        val (edges, onEdge) = bracket(picks.getValue("an edge"))
        assertTrue(edges.runKeys("M"), "M on an edge runs")
        assertTrue(onEdge.view.waiting != null || onEdge.view.announced != null, "and opens waiting for what to move, or says why")
    }

    @Test
    fun moveFaceIsMoveItself() {
        assertEquals(MoveCommands.MOVE, Commands.PRESS_PULL, "one command, one path")
        assertTrue(Workspace().commands.count { it.id == MoveCommands.MOVE } == 1)
    }
}
