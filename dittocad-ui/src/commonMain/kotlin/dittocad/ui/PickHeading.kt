package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * The inspector's title for picked faces, edges or vertices: what they are, one by what it is, several by how many,
 * then "of" what they belong to, that name a link that selects it: a face's feature, an edge's or a vertex's volume,
 * several picks' one feature or volume. It wraps rather than cut a name short. Null for any other selection, and for
 * picks on more than one volume, whose title is plain.
 */
@Composable
fun pickHeading(session: Session): (@Composable RowScope.() -> Unit)? {
    // Found by value: an edit of the document that leaves the words and their owner as they were composes nothing here.
    val picks by remember(session) { derivedStateOf { picksOf(session, session.view.selection) } }
    return remember(picks) { picks?.let { (words, parent) -> headingOf(session, words, parent) } }
}

private fun headingOf(session: Session, words: String, parent: Parent): @Composable RowScope.() -> Unit = {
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

/** What [selection]'s picks are in words and what they all belong to; null for any other selection, or picks of several. */
private fun picksOf(session: Session, selection: Selection): Pair<String, Parent>? = when (selection) {
    is Selection.Faces -> selection.faces.singleOrNull()?.let { face -> facesParent(session, listOf(face))?.let { faceWords(face) to it } }
        ?: facesParent(session, selection.faces)?.let { "${selection.faces.size} faces" to it }
    is Selection.Edges -> selection.edges.singleOrNull()?.let { edgeWords(session, it) to parentOf(session, it.body) }
        ?: sharedParent(session, selection.edges.map { it.body })?.let { "${selection.edges.size} edges" to it }
    is Selection.Vertices -> selection.vertices.singleOrNull()?.let { vertexWords(session, it) to parentOf(session, it.body) }
        ?: sharedParent(session, selection.vertices.map { it.body })?.let { "${selection.vertices.size} vertices" to it }
    is Selection.Mixed -> mixedPicks(session, selection)
    else -> null
}

/** Picks of several kinds, where no construction is among them, in words and what they all belong to. */
private fun mixedPicks(session: Session, mixed: Selection.Mixed): Pair<String, Parent>? {
    if (mixed.datums.isNotEmpty()) return null
    val words = describe(session, mixed) ?: return null
    val bodies = mixed.faces.map { it.body } + mixed.edges.map { it.body } + mixed.vertices.map { it.body }
    return sharedParent(session, bodies)?.let { words to it }
}

/**
 * What [faces] belong to, where it is one thing: a composite they are of, the feature that made them all, else the one
 * volume they are on; null where they are of more than one.
 */
private fun facesParent(session: Session, faces: List<FaceKey>): Parent? {
    session.compositeOf(faces.first())?.takeIf { composite -> faces.all { session.compositeOf(it) == composite } }
        ?.let { return compositeParent(session, it) }
    val makers = faces.map { makerOf(it) }.distinct()
    return makers.singleOrNull()?.let(session.part::featureOrNull)?.let { Parent(it.name, Selection.Feature(it.id)) }
        ?: sharedParent(session, faces.map { it.body })
}

/** What picks on [bodies] belong to, where they are all on one volume; null where they are on more than one. */
private fun sharedParent(session: Session, bodies: List<String>): Parent? = bodies.distinct().singleOrNull()?.let { parentOf(session, it) }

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
