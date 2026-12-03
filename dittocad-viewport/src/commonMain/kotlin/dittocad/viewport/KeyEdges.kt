package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Vec3

/* What a face key's boundary is, read where it is drawn ([FaceKey]). */

/** The centres of the circles its boundary runs along, where drawn, in the order its edges run. */
fun FaceKey.circleCentres(): List<Vec3> = face.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin?.let(::drawnAt) }

/** The edges [this] key's face shares with [other]'s, of the same solid, as keys drawn where it is; none where it shares none. */
fun FaceKey.edgesWith(other: FaceKey): List<EdgeKey> = if (other.body != body) {
    emptyList()
} else {
    face.edges.distinct().filter { it in other.face.edges }.map { EdgeKey(body, it, setOf(name, other.name), drawn, own) }
}
