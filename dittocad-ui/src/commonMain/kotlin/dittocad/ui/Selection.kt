package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey

/**
 * What the user has picked: faces, edges or vertices in the viewport, a part as a whole, or a body, a feature or an
 * element in the elements panel.
 */
sealed interface Selection {
    data object Empty : Selection

    data class Faces(val faces: List<FaceKey>) : Selection

    data class Edges(val edges: List<EdgeKey>) : Selection

    data class Vertices(val vertices: List<VertexKey>) : Selection

    /** Faces, edges and vertices picked together, as a selection of more than one of those kinds holds them. */
    data class Mixed(val faces: List<FaceKey>, val edges: List<EdgeKey>, val vertices: List<VertexKey>) : Selection

    data class Body(val id: BodyId) : Selection

    data class Feature(val id: FeatureId) : Selection

    data class Element(val id: ElementId) : Selection

    /** A part as a whole: on the model while the document is looked at whole, or in the elements panel. */
    data class Part(val id: PartId) : Selection
}

/**
 * The faces [selection] shows highlighted in what [session]'s view draws: those picked, a body's, those a feature made,
 * those the features of an element and the elements in it made, or a part's.
 */
fun highlightedFaces(session: Session, selection: Selection): List<FaceKey> {
    val faces = session.view.shown.faces
    return when (selection) {
        Selection.Empty, is Selection.Edges, is Selection.Vertices -> emptyList()
        is Selection.Faces -> selection.faces
        is Selection.Mixed -> selection.faces
        is Selection.Body -> faces.filter { it.body == selection.id.value }
        is Selection.Feature -> faces.filter { makerOf(it.face.name) == selection.id }
        is Selection.Element -> session.part.within(selection.id).let { inside ->
            faces.filter { session.part.features.firstOrNull { feature -> feature.id == makerOf(it.face.name) }?.element in inside }
        }
        is Selection.Part -> faces.filter { session.view.drawing.partOf(it.body) == selection.id }
    }
}

/** Points that span what [selection] picks as [session]'s view shows it: its faces' meshes, its edges' bounds, its vertices. */
fun pickedPoints(session: Session, selection: Selection): List<Vec3> {
    val picks = selection.picks
    return picks.edges.flatMap { listOf(it.edge.bounds.min, it.edge.bounds.max) } + picks.vertices.map { it.vertex.position } +
        highlightedFaces(session, selection).flatMap { key ->
            session.view.shown.bodies.firstOrNull {
                it.id == key.body
            }?.mesh?.faces?.firstOrNull { it.face == key.face }?.positions.orEmpty()
        }
}

/** The feature the inspector shows for [selection]: the one picked, the one that made a picked face, or a body's maker. */
fun featureOf(selection: Selection): FeatureId? = when (selection) {
    Selection.Empty, is Selection.Element, is Selection.Edges, is Selection.Vertices, is Selection.Mixed, is Selection.Part -> null
    is Selection.Faces -> selection.faces.map { makerOf(it.face.name) }.distinct().singleOrNull()
    is Selection.Body -> selection.id.creator
    is Selection.Feature -> selection.id
}

/** [selection] in words, for the status line: "Planar face of plate", "3 faces", "Body block", "Feature through hole". */
fun describe(session: Session, selection: Selection): String? = when (selection) {
    Selection.Empty -> null
    is Selection.Faces -> selection.faces.singleOrNull()?.let {
        (if (it.face.surface is Plane) "Face" else "${surfaceKind(it).replaceFirstChar(Char::uppercase)} face") +
            " of ${bodyName(session, it.body)}"
    }
        ?: "${selection.faces.size} faces"
    is Selection.Edges -> selection.edges.singleOrNull()?.let {
        "${edgeKind(it).replaceFirstChar(Char::uppercase)} of ${bodyName(session, it.body)}"
    }
        ?: "${selection.edges.size} edges"
    is Selection.Vertices -> selection.vertices.singleOrNull()?.let { "Vertex of ${bodyName(session, it.body)}" }
        ?: "${selection.vertices.size} vertices"
    is Selection.Mixed -> listOf(
        selection.faces.size to ("face" to "faces"),
        selection.edges.size to ("edge" to "edges"),
        selection.vertices.size to ("vertex" to "vertices"),
    ).filter { it.first > 0 }.joinToString(", ") { (count, words) -> "$count ${if (count == 1) words.first else words.second}" }
    is Selection.Body -> "Body ${bodyName(session, selection.id.value)}"
    is Selection.Feature -> session.part.features.firstOrNull { it.id == selection.id }?.let { "Feature ${it.name}" }
    is Selection.Element -> session.part.elements.firstOrNull { it.id == selection.id }?.let { "Element ${it.name}" }
    is Selection.Part -> session.document.parts.firstOrNull { it.id == selection.id }?.name
}

/** What an edge is, in words: a straight edge, a circle, an arc, or an edge along some other curve. */
fun edgeKind(edge: EdgeKey): String = when (edge.edge.curve) {
    is Line -> "edge"
    is Circle -> if (edge.edge.isClosed) "circle" else "arc"
    else -> "curved edge"
}

/** The kind of surface a face lies on, as a word. */
fun surfaceKind(face: FaceKey): String = when (face.face.surface) {
    is Plane -> "planar"
    is Cylinder -> "cylindrical"
    is Cone -> "conical"
    is Sphere -> "spherical"
    is Torus -> "toroidal"
    is Pipe -> "tubular"
    is Ruled -> "ruled"
    is SetbackPatch -> "corner"
}

/** A body's name as the user knows it: the name its program declared, or the name of the feature that made it, or whose tool volume it is. */
fun bodyName(session: Session, body: String): String {
    val id = BodyId(body)
    val declared = body.substringAfter('/', "")
    val maker = toolOf(body) ?: id.creator
    return declared.ifEmpty { session.part.features.firstOrNull { it.id == maker }?.name ?: body }
}
