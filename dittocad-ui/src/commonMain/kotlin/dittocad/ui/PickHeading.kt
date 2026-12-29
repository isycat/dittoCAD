package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.isycat.compose.ditto.PropertyRow
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * What the things picked belong to, under what they are: the feature that made a face, the volume of edges and vertices,
 * a link that selects it. Nothing where they belong to more than one.
 */
@Composable
internal fun PickedOn(session: Session, selection: Selection) {
    // Found by value: an edit of the document that leaves their owner as it was composes nothing here.
    val parent = watched(session, selection) { picksOf(session, selection)?.second } ?: return
    PropertyRow(if (selection is Selection.Faces) Language.spoken.madeBy() else Language.spoken.volume()) {
        PickLink(session, parent.selection, parent.name, MADE_BY)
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
