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
            val readings = order.count { it == Kind.Reading }
            // Each panel ends with what it measures, whatever the next one starts with.
            val under = order.fold(false to emptyList<String>()) { (measured, found), next ->
                when (next) {
                    Kind.Panel -> false to found
                    Kind.Reading -> true to found
                    is Kind.Control -> measured to if (measured) found + next.label else found
                }
            }.second
            under.takeIf { it.isNotEmpty() }?.let { "$pick: $it under a reading" }.also {
                if (pick is Selection.Faces &&
                    pick.faces.size == 1
                ) {
                    assertTrue(readings > 0, "$pick shows what it measures")
                }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    private sealed interface Kind {
        data object Reading : Kind

        data object Panel : Kind

        data class Control(val label: String) : Kind
    }

    private fun walk(node: SemanticsNode, into: MutableList<Kind>) {
        val config = node.config
        val tag = config.getOrNull(SemanticsProperties.TestTag)
        // A panel, from its heading on, which stands beside the group's rows.
        if (node.children.any { it.holdsAGroup() }) into += Kind.Panel
        when {
            tag == READING -> into += Kind.Reading
            // A link that only picks something else is not a control.
            tag == FACE_LINK -> Unit
            SemanticsActions.SetText in config || SemanticsProperties.ToggleableState in config ||
                SemanticsActions.OnClick in config -> into += Kind.Control(labelOf(node))
            else -> node.children.forEach { walk(it, into) }
        }
    }

    private fun SemanticsNode.holdsAGroup(): Boolean =
        config.getOrNull(SemanticsProperties.TestTag)?.startsWith(INSPECTOR_SECTION) == true || children.any { it.holdsAGroup() }

    private fun labelOf(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.TestTag)
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
        ?: node.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
        ?: "a control"
}
