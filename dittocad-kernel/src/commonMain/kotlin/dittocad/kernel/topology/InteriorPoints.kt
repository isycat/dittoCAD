package dittocad.kernel.topology

import dittocad.kernel.math.Vec3

/**
 * Points of the face's interior, the best separated from its boundary first: the middle of each chord a scan cuts
 * across the face, then its thirds, so a face whose middles all lie on one line still has points off it. Found once
 * for the face and each face made again on its surface with its loops ([interiorOf]).
 */
fun Face.interiorPoints(): List<Vec3> = interior
