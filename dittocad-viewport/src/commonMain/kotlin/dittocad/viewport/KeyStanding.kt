package dittocad.viewport

import dittocad.kernel.math.Vec3

/*
 * A key's way back from where it is drawn to the frame its solid stands in ([FaceKey]): where what is drawn is worked
 * with the solid's own faces, edges and vertices. What is written into a part's features goes into its frame instead
 * (`inPart`).
 */

/** [point], where [this] key's face is drawn, in the frame its solid stands in: where its face is worked with. */
fun FaceKey.standingAt(point: Vec3): Vec3 = drawn?.back(point) ?: point

/** [direction], as [this] key's face is drawn, in the frame its solid stands in ([standingAt]). */
fun FaceKey.standingAlong(direction: Vec3): Vec3 = drawn?.backAlong(direction) ?: direction

/** [point], where [this] key's edge is drawn, in the frame its solid stands in: where its edge is worked with. */
fun EdgeKey.standingAt(point: Vec3): Vec3 = drawn?.back(point) ?: point

/** [direction], as [this] key's edge is drawn, in the frame its solid stands in ([standingAt]). */
fun EdgeKey.standingAlong(direction: Vec3): Vec3 = drawn?.backAlong(direction) ?: direction

/** [point], where [this] key's vertex is drawn, in the frame its solid stands in: where its vertex is worked with. */
fun VertexKey.standingAt(point: Vec3): Vec3 = drawn?.back(point) ?: point
