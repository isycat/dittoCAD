package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.evaluation.makerOf

/**
 * The inspector's title for one picked face, edge or vertex: what it is, then "of" what it belongs to, that name a link
 * that selects it: a face's feature, an edge's or a vertex's volume. It wraps rather than cut a name short. Null for any
 * other selection, whose title is plain.
 */
fun pickHeading(session: Session): (@Composable RowScope.() -> Unit)? {
    val (words, parent) = when (val selection = session.view.selection) {
        is Selection.Faces -> selection.faces.singleOrNull()?.let { face ->
            session.compositeOf(face)?.let { faceWords(face) to compositeParent(session, it) }
                ?: session.part.featureOrNull(makerOf(face))?.let { maker ->
                    faceWords(face) to Parent(maker.name, Selection.Feature(maker.id))
                }
        }
        is Selection.Edges -> selection.edges.singleOrNull()?.let { edgeWords(session, it) to parentOf(session, it.body) }
        is Selection.Vertices -> selection.vertices.singleOrNull()?.let { vertexWords(session, it) to parentOf(session, it.body) }
        else -> null
    } ?: return null
    return {
        val style = MaterialTheme.typography.titleSmall
        val colour = MaterialTheme.colorScheme.primary
        FlowRow(Modifier.weight(1f)) {
            Text("$words of ", style = style, color = colour)
            Text(
                parent.name,
                style = style.copy(textDecoration = TextDecoration.Underline),
                color = colour,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable {
                    session.view.select(parent.selection)
                }
                    .testTag(MADE_BY),
            )
        }
    }
}

/** What a pick belongs to, by its name, and what selecting it selects. */
private data class Parent(val name: String, val selection: Selection)

/** The volume [body] as a parent: the feature that made it, or whose tool it is, where there is one; else the volume. */
private fun parentOf(session: Session, body: String): Parent {
    val id = BodyId(body)
    session.compositeOf(id)?.let { return compositeParent(session, it) }
    val selection = session.part.featureOrNull(toolOf(body) ?: id.creator)?.let { Selection.Feature(it.id) } ?: Selection.Body(id)
    return Parent(bodyName(session, body), selection)
}

/** A composite seen as one solid as a parent: what its faces, edges and vertices belong to, by its name. */
private fun compositeParent(session: Session, composite: ElementId): Parent =
    Parent(session.part.element(composite).name, Selection.Element(composite))
