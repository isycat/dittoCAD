package dittocad.ui

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** What the user has picked: faces in the viewport, or a body, a feature or an element in the elements panel. */
sealed interface Selection {
    data object Empty : Selection

    data class Faces(val faces: List<FaceKey>) : Selection

    data class Body(val id: BodyId) : Selection

    data class Feature(val id: FeatureId) : Selection

    data class Element(val id: ElementId) : Selection
}

/**
 * The faces [selection] shows highlighted in what [session]'s view draws: those picked, a body's, those a feature made,
 * or those the features of an element and the elements in it made.
 */
fun highlightedFaces(session: Session, selection: Selection): List<FaceKey> {
    val faces = session.view.shown.faces
    return when (selection) {
        Selection.Empty -> emptyList()
        is Selection.Faces -> selection.faces
        is Selection.Body -> faces.filter { it.body == selection.id.value }
        is Selection.Feature -> faces.filter { makerOf(it.face.name) == selection.id }
        is Selection.Element -> session.document.within(selection.id).let { inside ->
            faces.filter { session.document.features.firstOrNull { feature -> feature.id == makerOf(it.face.name) }?.element in inside }
        }
    }
}

/** The feature the inspector shows for [selection]: the one picked, the one that made a picked face, or a body's maker. */
fun featureOf(selection: Selection): FeatureId? = when (selection) {
    Selection.Empty, is Selection.Element -> null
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
    is Selection.Body -> "Body ${bodyName(session, selection.id.value)}"
    is Selection.Feature -> session.document.features.firstOrNull { it.id == selection.id }?.let { "Feature ${it.name}" }
    is Selection.Element -> session.document.elements.firstOrNull { it.id == selection.id }?.let { "Element ${it.name}" }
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
}

/** A body's name as the user knows it: the name its program declared, or the name of the feature that made it. */
fun bodyName(session: Session, body: String): String {
    val id = BodyId(body)
    val declared = body.substringAfter('/', "")
    return declared.ifEmpty { session.document.features.firstOrNull { it.id == id.creator }?.name ?: body }
}
