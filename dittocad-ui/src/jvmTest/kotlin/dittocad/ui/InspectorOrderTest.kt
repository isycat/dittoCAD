package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §13, controls before calculations: in every inspector, whatever edits the selection stands above
 * whatever is only read. Every kind of thing in the sample model is picked in turn, and no control may stand under a
 * reading.
 */
@OptIn(ExperimentalTestApi::class)
class InspectorOrderTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val view = session.view

    private fun everyKindOfPick(): List<Selection> {
        val pickables = Pickables(view.shown)
        val edges = pickables.edges.map { it.key }
        return buildList {
            add(Selection.Empty)
            session.part.features.forEach { add(Selection.Feature(it.id)) }
            session.part.elements.forEach { add(Selection.Element(it.id)) }
            session.evaluation.bodies.keys.forEach { add(Selection.Body(it)) }
            // A face of each volume, the first of each kind of surface on it.
            view.shown.faces.groupBy { it.body to it.face.surface::class }.values.forEach { add(Selection.Faces(listOf(it.first()))) }
            add(Selection.Faces(view.shown.faces.take(2)))
            edges.firstOrNull { it.edge.curve is Line }?.let { add(Selection.Edges(listOf(it))) }
            edges.firstOrNull { it.edge.curve is Circle }?.let { add(Selection.Edges(listOf(it))) }
            add(Selection.Vertices(pickables.vertices.keys.take(1)))
            add(Selection.Vertices(pickables.vertices.keys.take(3)))
        }
    }

    @Test
    fun noControlStandsUnderAReadingInAnyInspector() = uiTest {
        val picks = everyKindOfPick()
        setContent { DittoTheme { InspectorContent(session) } }
        val wrong = picks.mapNotNull { pick ->
            view.select(pick)
            waitForIdle()
            val order = buildList { walk(onRoot(useUnmergedTree = true).fetchSemanticsNode(), this) }
            val firstReading = order.indexOfFirst { it == Kind.Reading }
            val readings = order.count { it == Kind.Reading }
            if (firstReading >= 0 && order.drop(firstReading).any { it is Kind.Control }) {
                "$pick: ${order.drop(firstReading).filterIsInstance<Kind.Control>().map { it.label }} under a reading"
            } else {
                null
            }.also { if (pick is Selection.Faces && pick.faces.size == 1) assertTrue(readings > 0, "$pick shows what it measures") }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    private sealed interface Kind {
        data object Reading : Kind

        data class Control(val label: String) : Kind
    }

    private fun walk(node: SemanticsNode, into: MutableList<Kind>) {
        val config = node.config
        val tag = config.getOrNull(SemanticsProperties.TestTag)
        when {
            tag == READING -> into += Kind.Reading
            // A link that only picks something else is not a control.
            tag == FACE_LINK -> Unit
            SemanticsActions.SetText in config || SemanticsProperties.ToggleableState in config ||
                SemanticsActions.OnClick in config -> into += Kind.Control(labelOf(node))
            else -> node.children.forEach { walk(it, into) }
        }
    }

    private fun labelOf(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.TestTag)
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
        ?: node.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
        ?: "a control"
}
