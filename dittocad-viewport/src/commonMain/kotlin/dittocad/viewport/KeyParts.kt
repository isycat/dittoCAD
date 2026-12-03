package dittocad.viewport

import dittocad.kernel.math.Vec3

/*
 * A key's ways from the frame its solid stands in to its part's own frame: what the solid's own faces and edges give,
 * written into the part's features (the drawn frame is in KeyFrames).
 */

/** [point], in the frame [this] key's solid stands in, in its part's own frame. */
fun FaceKey.partOf(point: Vec3): Vec3 = own?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, in its part's own frame. */
fun FaceKey.partAlong(direction: Vec3): Vec3 = own?.direction(direction) ?: direction

/** [point], in the frame [this] key's solid stands in, in its part's own frame. */
fun EdgeKey.partOf(point: Vec3): Vec3 = own?.point(point) ?: point

/** [direction], in the frame [this] key's solid stands in, in its part's own frame. */
fun EdgeKey.partAlong(direction: Vec3): Vec3 = own?.direction(direction) ?: direction
