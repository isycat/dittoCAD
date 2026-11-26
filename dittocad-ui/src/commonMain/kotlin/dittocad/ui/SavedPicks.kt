package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.SavedPick
import dittocad.viewport.Scene

/** This selection's picks as a selection group keeps them in the document, by name. */
fun Selection.savedPicks(): List<SavedPick> = when (this) {
    Selection.Empty -> emptyList()
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> picks.let { picks ->
        picks.faces.map { SavedPick.Face(it.body, it.face.name.value) } +
            picks.edges.map { SavedPick.Edge(it.body, it.faces.map { face -> face.value }.sorted()) } +
            picks.vertices.map { SavedPick.Vertex(it.body, it.faces.map { face -> face.value }.sorted()) } +
            picks.datums.map(SavedPick::Feature)
    }
    is Selection.Body -> listOf(SavedPick.Volume(id))
    is Selection.Bodies -> ids.map(SavedPick::Volume)
    is Selection.Feature -> listOf(SavedPick.Feature(id))
    is Selection.Regions -> listOf(SavedPick.Feature(sketch))
    is Selection.SketchedPoints -> listOf(SavedPick.Feature(sketch))
    is Selection.Element -> listOf(SavedPick.Element(id))
    is Selection.Part -> listOf(SavedPick.Whole(id))
    is Selection.Assembly -> listOf(SavedPick.WholeAssembly(id))
    is Selection.Rows -> rows.flatMap { it.savedPicks() }
}

/**
 * The selection [picks] make in [scene] now: faces, edges and vertices found by the faces they lie on, with the
 * construction geometry picked with them; volumes, elements and features as rows; what is not there left out.
 */
fun selectionOf(picks: List<SavedPick>, scene: Scene, pickables: () -> Pickables): Selection {
    val faces = picks.filterIsInstance<SavedPick.Face>().mapNotNull { pick ->
        scene.keyNamed(pick.body, FaceName(pick.face))
    }
    val edges = picks.filterIsInstance<SavedPick.Edge>().mapNotNull { pick ->
        pickables().edges.map { it.key }.firstOrNull { it.body == pick.body && it.faces.map { face -> face.value }.sorted() == pick.faces }
    }
    val vertices = picks.filterIsInstance<SavedPick.Vertex>().mapNotNull { pick ->
        pickables().vertices.keys.firstOrNull { it.body == pick.body && it.faces.map { face -> face.value }.sorted() == pick.faces }
    }
    val features = picks.filterIsInstance<SavedPick.Feature>().map { it.id }
    val rows = picks.mapNotNull { pick ->
        when (pick) {
            is SavedPick.Volume -> Selection.Body(pick.id)
            is SavedPick.Element -> Selection.Element(pick.id)
            is SavedPick.Whole -> Selection.Part(pick.id)
            is SavedPick.WholeAssembly -> Selection.Assembly(pick.id)
            else -> null
        }
    }
    return when {
        rows.isEmpty() -> picked(faces, edges, vertices, features)
        rows.all { it is Selection.Body } && rows.size > 1 && features.isEmpty() -> Selection.Bodies(rows.map { (it as Selection.Body).id })
        else -> (rows + features.map(Selection::Feature)).let { if (it.size == 1) it.single() else Selection.Rows(it) }
    }
}
