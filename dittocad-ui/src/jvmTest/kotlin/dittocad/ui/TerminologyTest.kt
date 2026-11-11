package dittocad.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.BodyId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Nothing a user reads uses a word docs/terminology.md says is never used: every command's title and menu, and every
 * text and icon name the window shows for each kind of thing selected.
 */
@OptIn(ExperimentalTestApi::class)
class TerminologyTest {
    private fun misworded(text: String) = NEVER.filter { Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }

    /** Every text and content description the window shows now, in every popup too. */
    private fun ComposeUiTest.shown(): List<String> = onAllNodes(isRoot()).fetchSemanticsNodes().flatMap { root ->
        fun walk(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            node.children.flatMap(::walk)
        walk(root)
    }

    @Test
    fun noCommandIsNamedWithANeverWord() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val bad = workspace.commands.flatMap { command -> misworded("${command.title} ${command.category}").map { "${command.id}: $it" } }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun nothingTheWindowShowsForAnySelectionUsesANeverWord() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        val face = session.scene.faces.first()
        val selections = listOf(Selection.Empty, Selection.Faces(listOf(face)), Selection.Body(BodyId(face.body))) +
            session.part.features.map { Selection.Feature(it.id) } + session.part.elements.map { Selection.Element(it.id) } +
            listOf(Selection.Part(session.active))
        val bad = selections.flatMap { selection ->
            session.view.select(selection)
            waitForIdle()
            shown().flatMap { text -> misworded(text).map { "$selection: \"$text\" says $it" } }
        }.distinct()
        assertEquals(emptyList(), bad)
    }

    private companion object {
        // The never-used words of docs/terminology.md that are never right in any sense a user reads.
        val NEVER = listOf(
            "body", "bodies", "solid body", "feature", "features", "datum", "datums", "subtract", "subtraction", "union",
            "join", "merge", "toolbar", "ribbon", "timeline", "history", "workspace", "press-pull", "transform",
            "translate", "reference geometry", "blend", "error",
        )
    }
}
