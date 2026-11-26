package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** This box with its eight corners moved by [move], bounded again: what its contents moved lie within. */
fun Aabb.movedBy(move: Transform): Aabb {
    // About the moved centre, each axis as far as the box's half-widths reach along the moved row: the box about the
    // moved corners, with no corner made (each face of each placed part bounded so, as a large file opens).
    val centre = move.point((min + max) * HALF)
    val half = (max - min) * HALF
    val reach = { row: Vec3 -> abs(row.x) * half.x + abs(row.y) * half.y + abs(row.z) * half.z }
    val out = Vec3(reach(move.row0), reach(move.row1), reach(move.row2))
    return Aabb(centre - out, centre + out)
}

// Half a box's width, from its middle.
private const val HALF = 0.5
