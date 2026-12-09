package dittocad.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import dittocad.model.document.BodyId
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Nothing a user reads uses a word docs/terminology.md says is never used: every command's title and menu, and every
 * text and icon name the window shows for each kind of thing selected.
 */
@OptIn(ExperimentalTestApi::class)
class TerminologyTest {
    private fun misworded(text: String) = NEVER_WORDS.filter { Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }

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
    fun nothingTheWindowShowsForAnySelectionUsesANeverWord() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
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

    /**
     * No text written in the interface's code uses a never word, tooltips and questions included, which a window shows
     * only on pointing or asking. Left out: the other words a command
     * is searched by, which are other programs' on purpose; what the MCP server tells an AI client; and log lines.
     */
    @Test
    fun noTextWrittenForTheInterfaceUsesANeverWord() {
        val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        val bad = File("src/commonMain/kotlin/dittocad/ui").listFiles().orEmpty()
            .filter { it.extension == "kt" && it.name !in NOT_READ_BY_PEOPLE && !it.name.startsWith("Mcp") }
            .flatMap { file ->
                file.readLines().withIndex().filterNot { (_, line) ->
                    line.trim().let {
                        it.startsWith("//") || it.startsWith("*") ||
                            "println" in it
                    }
                }
                    .flatMap { (index, line) ->
                        literal.findAll(withoutTemplates(line)).map { it.groupValues[1] }
                            .filter {
                                " " in it
                            }.flatMap { text -> misworded(text).map { "${file.name}:${index + 1}: \"$text\" says $it" } }.toList()
                    }
            }
        assertEquals(emptyList(), bad)
    }
}

/** [line] with each `${...}` and `$name` in it taken out, braces within counted, so the strings inside them go too. */
private fun withoutTemplates(line: String): String = buildString {
    var depth = 0
    var at = 0
    while (at < line.length) {
        val char = line[at]
        when {
            line.startsWith("\${", at) -> {
                depth++
                at++
            }
            depth > 0 && char == '{' -> depth++
            depth > 0 && char == '}' -> depth--
            depth == 0 && char == '$' && at + 1 < line.length && line[at + 1].isLetter() -> {
                while (at + 1 < line.length && line[at + 1].isLetterOrDigit()) at++
            }
            depth == 0 -> append(char)
        }
        at++
    }
}

/**
 * Sources whose text no person reads in the window: the MCP tools' schemas, and the English sentences the kernel says
 * (the catalogue's keys, which find a sentence again to say it in the language spoken, and are never shown themselves).
 */
private val NOT_READ_BY_PEOPLE = setOf("ToolSchemas.kt", "ProblemCatalogue.kt")

/** The never-used words of docs/terminology.md that are never right in any sense a user reads. */
internal val NEVER_WORDS = listOf(
    "body", "bodies", "solid body", "feature", "features", "datum", "datums", "subtract", "subtraction", "union",
    "join", "merge", "toolbar", "ribbon", "timeline", "history", "workspace", "press-pull", "transform",
    "translate", "reference geometry", "blend", "error",
)
