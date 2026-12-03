package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh

/* What is read of a key where it is drawn, its solid never moved for it ([FaceKey]). */

/** [this] key's face, with its display [mesh] where there is one, reached where it is drawn ([Reach.Placed]). */
fun FaceKey.reach(mesh: FaceMesh?): Reach = Reach.placed(Reach.OfFace(face, mesh), drawn)

/** [this] key's edge reached where it is drawn ([Reach.Placed]). */
fun EdgeKey.reach(): Reach = Reach.placed(Reach.OfEdge(edge), drawn)

/** [this] key's vertex, where it is drawn. */
fun VertexKey.reach(): Reach = Reach.Point(position)

/** [box], about points of [this] key's solid where it stands, about the same points where they are drawn. */
fun FaceKey.drawnBox(box: Aabb): Aabb = drawn?.let(box::movedBy) ?: box

/**
 * The first moment of an area of [this] key's face, [area] whose own first moment where its solid stands is [moment],
 * where it is drawn: a rigid move carries its centroid, the same area.
 */
fun FaceKey.drawnMoment(area: Double, moment: Vec3): Vec3 = drawn?.let { it.direction(moment) + it.translation * area } ?: moment

/** This size, worked out where [key]'s solid stands, drawn where [key] is ([placedBy]). */
fun Annotation.drawnWith(key: FaceKey): Annotation = placedBy(key.drawn)

/** This size, worked out where [key]'s solid stands, drawn where [key] is ([placedBy]). */
fun Annotation.drawnWith(key: EdgeKey): Annotation = placedBy(key.drawn)

/** The [Nearest] points of the faces of [a] and [b], whose display meshes are [meshA] and [meshB], where their keys are drawn ([nearestOf]). */
fun nearestOf(a: FaceKey, meshA: FaceMesh, b: FaceKey, meshB: FaceMesh, meshTolerance: Double): Nearest =
    nearestOf(meshA, meshB, meshTolerance, placedA = a.drawn, placedB = b.drawn)

/** This size, drawn where [key] is, where [key]'s solid stands: where it is worked with the solid's own faces. */
fun Annotation.standingOf(key: FaceKey): Annotation = placedBy(key.drawn?.inverse())

/** [points], of [this] key's solid where it stands, where they are drawn: [points] themselves where it is drawn where it stands. */
fun EdgeKey.drawnPoints(points: List<Vec3>): List<Vec3> = drawn?.let { move -> points.map(move::point) } ?: points
