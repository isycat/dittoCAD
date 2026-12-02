package dittocad.viewport

import dittocad.kernel.math.Vec3

/* A key's way between where it is drawn and the frame its solid stands in ([FaceKey]). */

/** [point], where [this] key's face is drawn, in the frame its solid stands in: the one way a drawn value is written into a part. */
fun FaceKey.inPart(point: Vec3): Vec3 = drawn?.back(point) ?: point

/** [direction], as [this] key's face is drawn, in the frame its solid stands in ([inPart]). */
fun FaceKey.inPartAlong(direction: Vec3): Vec3 = drawn?.backAlong(direction) ?: direction

/** [point], in the frame [this] key's solid stands in, where it is drawn. */
fun FaceKey.drawnAt(point: Vec3): Vec3 = drawn?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, as it is drawn. */
fun FaceKey.drawnAlong(direction: Vec3): Vec3 = drawn?.direction(direction) ?: direction

/** Whether [edge] bounds [this] key's face. */
operator fun FaceKey.contains(edge: EdgeKey): Boolean = edge.body == body && edge.edge in face.edges

/** [point], where [this] key's edge is drawn, in the frame its solid stands in: the one way a drawn value is written into a part. */
fun EdgeKey.inPart(point: Vec3): Vec3 = drawn?.back(point) ?: point

/** [direction], as [this] key's edge is drawn, in the frame its solid stands in ([inPart]). */
fun EdgeKey.inPartAlong(direction: Vec3): Vec3 = drawn?.backAlong(direction) ?: direction

/** [point], in the frame [this] key's solid stands in, where it is drawn. */
fun EdgeKey.drawnAt(point: Vec3): Vec3 = drawn?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, as it is drawn. */
fun EdgeKey.drawnAlong(direction: Vec3): Vec3 = drawn?.direction(direction) ?: direction

/** [point], where [this] key's vertex is drawn, in the frame its solid stands in. */
fun VertexKey.inPart(point: Vec3): Vec3 = drawn?.back(point) ?: point
