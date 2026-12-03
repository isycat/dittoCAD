package dittocad.viewport

import dittocad.kernel.math.Vec3

/*
 * A key's ways between where it is drawn, the frame its solid stands in ([FaceKey]) and its part's own frame. What is
 * worked out with the solid's own faces, edges and vertices is worked out where the solid stands (`standingAt`); what is
 * written into a part's features is written in the part's own frame (`inPart`). A solid placed in its part by a motion
 * stands apart from the part's frame; one made in the part stands in it.
 */

/** [point], where [this] key's face is drawn, in its part's own frame: the one way a drawn value is written into a part. */
fun FaceKey.inPart(point: Vec3): Vec3 = standingAt(point).let { own?.point(it) ?: it }

/** [direction], as [this] key's face is drawn, in its part's own frame ([inPart]). */
fun FaceKey.inPartAlong(direction: Vec3): Vec3 = standingAlong(direction).let { own?.direction(it) ?: it }

/** [point], in the frame [this] key's solid stands in, where it is drawn. */
fun FaceKey.drawnAt(point: Vec3): Vec3 = drawn?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, as it is drawn. */
fun FaceKey.drawnAlong(direction: Vec3): Vec3 = drawn?.direction(direction) ?: direction

/** Whether [edge] bounds [this] key's face. */
operator fun FaceKey.contains(edge: EdgeKey): Boolean = edge.body == body && edge.edge in face.edges

/** [point], where [this] key's edge is drawn, in its part's own frame: the one way a drawn value is written into a part. */
fun EdgeKey.inPart(point: Vec3): Vec3 = standingAt(point).let { own?.point(it) ?: it }

/** [direction], as [this] key's edge is drawn, in its part's own frame ([inPart]). */
fun EdgeKey.inPartAlong(direction: Vec3): Vec3 = standingAlong(direction).let { own?.direction(it) ?: it }

/** [point], in the frame [this] key's solid stands in, where it is drawn. */
fun EdgeKey.drawnAt(point: Vec3): Vec3 = drawn?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, as it is drawn. */
fun EdgeKey.drawnAlong(direction: Vec3): Vec3 = drawn?.direction(direction) ?: direction

/** [point], where [this] key's vertex is drawn, in its part's own frame. */
fun VertexKey.inPart(point: Vec3): Vec3 = standingAt(point).let { own?.point(it) ?: it }
