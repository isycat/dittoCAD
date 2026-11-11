package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceLink
import dittocad.model.evaluation.baseOf
import dittocad.viewport.FaceKey

/**
 * Which side of its volume [face] is, as a person says it: top, bottom, front, back, left or right, where it is flat and
 * looks straight along an axis of the model; null otherwise.
 */
fun sideOf(face: FaceKey): String? {
    val plane = face.face.surface as? Plane ?: return null
    val out = face.face.normalAt(plane.frame.origin)
    return SIDES.firstOrNull { (x, y, z, _) -> out.x == x && out.y == y && out.z == z }?.word
}

/** The sides of the faces named [names] of [body] in [session]'s scene, as [sideOf] says them, each once, in [SIDES]'s order. */
internal fun sidesOf(session: Session, body: String, names: Set<FaceName>): List<String> {
    val sides = session.scene.faces.filter { it.body == body && it.face.name in names }.mapNotNull(::sideOf).toSet()
    return SIDES.map { it.word }.filter { it in sides }
}

/** The side of its volume the face [link] finds is on, as [sideOf] says it, where it is drawn now; null otherwise. */
internal fun Session.sideOf(link: FaceLink): String? =
    scene.faces.firstOrNull { it.body == link.body.value && baseOf(it.face.name).value == link.made }?.let(::sideOf)

/** The sides of the faces [links] find, each once, in [SIDES]'s order. */
internal fun Session.sidesOf(links: List<FaceLink>): List<String> {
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
