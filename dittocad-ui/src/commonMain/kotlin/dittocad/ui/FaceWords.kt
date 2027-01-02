// It says which side of its own volume a face is, where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceLink
import dittocad.model.evaluation.baseOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.VertexKey

/**
 * Which side of its volume [face] is, as a person says it: top, bottom, front, back, left or right, where it is flat and
 * looks straight along an axis of the model; null otherwise.
 */
fun sideOf(face: FaceKey): String? {
    val plane = face.plane ?: return null
    val out = face.normalAt(plane.frame.origin)
    return SIDES.firstOrNull { (x, y, z, _) -> out.x == x && out.y == y && out.z == z }?.word
}

/** The sides of the faces named [names] of [body] in [session]'s scene, as [sideOf] says them, each once, in [SIDES]'s order. */
internal fun sidesOf(session: Session, body: String, names: Set<FaceName>): List<String> {
    val sides = session.scene.facesOf(body).filter { it.name in names }.mapNotNull(::sideOf).toSet()
    return SIDES.map { it.word }.filter { it in sides }
}

/** The side of its volume the face [link] finds is on, as [sideOf] says it, where it is drawn now; null otherwise. */
internal fun Session.PartResult.sideOf(link: FaceLink): String? =
    scene.facesOf(link.body.value).firstOrNull { baseOf(it.name).value == link.made }?.let(::sideOf)

/** The sides of the faces [links] find, each once, in [SIDES]'s order. */
internal fun Session.PartResult.sidesOf(links: List<FaceLink>): List<String> {
    val sides = links.mapNotNull { sideOf(it) }.toSet()
    return SIDES.map { it.word }.filter { it in sides }
}

/** "a", "a and b", "a, b and c". */
internal fun spoken(words: List<String>): String = if (words.size <
    2
) {
    words.joinToString()
} else {
    words.dropLast(1).joinToString() + " and " + words.last()
}

private data class FaceSide(val x: Double, val y: Double, val z: Double, val word: String)

// The model's front looks along -Y, as the front view does.
private val SIDES = listOf(
    FaceSide(0.0, 0.0, 1.0, "top"),
    FaceSide(0.0, 0.0, -1.0, "bottom"),
    FaceSide(0.0, -1.0, 0.0, "front"),
    FaceSide(0.0, 1.0, 0.0, "back"),
    FaceSide(-1.0, 0.0, 0.0, "left"),
    FaceSide(1.0, 0.0, 0.0, "right"),
)

/** What [face] is, before the volume it is of: "Top face", "Cylindrical face", "Face". */
internal fun faceWords(face: FaceKey): String {
    val kind = sideOf(face) ?: surfaceKind(face).takeIf { !face.isOn(Plane::class) }
    return kind?.let { "${it.replaceFirstChar(Char::uppercase)} face" } ?: Language.spoken.face()
}

/** What [edge] is, before the volume it is of: "Edge between top and front faces", "Circle". */
internal fun edgeWords(session: Session, edge: EdgeKey): String {
    val sides = sidesOf(session, edge.body, edge.faces).takeIf { it.size == 2 }
    return edgeKind(edge).replaceFirstChar(Char::uppercase) + sides?.let { " between ${spoken(it)} faces" }.orEmpty()
}

/** What [vertex] is, before the volume it is of: "Vertex at top, front and left". */
internal fun vertexWords(session: Session, vertex: VertexKey): String {
    val sides = sidesOf(session, vertex.body, vertex.faces).takeIf { it.size > 1 }
    return "Vertex" + sides?.let { " at ${spoken(it)}" }.orEmpty()
}
