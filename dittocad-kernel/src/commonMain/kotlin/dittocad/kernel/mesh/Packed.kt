package dittocad.kernel.mesh

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * Points kept as their numbers, x, y and z of each in turn, each read a vector made anew: a mesh's points and normals
 * kept as vectors took 44 bytes a point for its 24 of numbers, 1.6 million points and as many normals of the RC buggy's
 * meshes at rest (2026-12-01).
 */
internal class PackedPoints private constructor(private val numbers: DoubleArray) :
    AbstractList<Vec3>(),
    RandomAccess {
    override val size: Int get() = numbers.size / AXES

    override fun get(index: Int): Vec3 {
        val at = index * AXES
        return Vec3(numbers[at], numbers[at + 1], numbers[at + 2])
    }

    fun x(index: Int): Double = numbers[index * AXES]

    fun y(index: Int): Double = numbers[index * AXES + 1]

    fun z(index: Int): Double = numbers[index * AXES + 2]

    companion object {
        /** [points] kept as numbers; those kept so already, or moved as their reader reads them ([MovedPoints]), as they are. */
        fun of(points: List<Vec3>): List<Vec3> = if (points is PackedPoints || points is MovedPoints) {
            points
        } else {
            PackedPoints(
                DoubleArray(points.size * AXES).also { numbers ->
                    points.forEachIndexed { index, point ->
                        numbers[index * AXES] = point.x
                        numbers[index * AXES + 1] = point.y
                        numbers[index * AXES + 2] = point.z
                    }
                },
            )
        }

        private const val AXES = 3
    }
}

/** The x of the point at [index] of these, read with no vector made for it where they are kept as numbers. */
fun List<Vec3>.xAt(index: Int): Double = when (this) {
    is PackedPoints -> x(index)
    is MovedPoints -> x(index)
    else -> this[index].x
}

/** The y of the point at [index] of these, as [xAt] reads the x. */
fun List<Vec3>.yAt(index: Int): Double = when (this) {
    is PackedPoints -> y(index)
    is MovedPoints -> y(index)
    else -> this[index].y
}

/** The z of the point at [index] of these, as [xAt] reads the x. */
fun List<Vec3>.zAt(index: Int): Double = when (this) {
    is PackedPoints -> z(index)
    is MovedPoints -> z(index)
    else -> this[index].z
}

/** Places in a plane kept as their numbers, x and y of each in turn: kept as vectors a place took 36 bytes for its 16. */
internal class PackedPlaces private constructor(private val numbers: DoubleArray) :
    AbstractList<Vec2>(),
    RandomAccess {
    override val size: Int get() = numbers.size / 2

    override fun get(index: Int): Vec2 = Vec2(numbers[2 * index], numbers[2 * index + 1])

    companion object {
        /** [places] kept as numbers; those kept so already as they are. */
        fun of(places: List<Vec2>): List<Vec2> = places as? PackedPlaces ?: PackedPlaces(
            DoubleArray(places.size * 2).also { numbers ->
                places.forEachIndexed { index, place ->
                    numbers[2 * index] = place.x
                    numbers[2 * index + 1] = place.y
                }
            },
        )
    }
}
