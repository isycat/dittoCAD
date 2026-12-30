package dittocad.kernel.mesh

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

// x, y and z.
private const val AXES = 3

/**
 * Points kept as their numbers, x, y and z of each in turn, each read a vector made anew: a mesh's points and normals
 * kept as vectors took 44 bytes a point for its 24 of numbers, 1.6 million points and as many normals of the RC buggy's
 * meshes at rest (2026-12-01).
 */
internal class PackedPoints private constructor(internal val numbers: DoubleArray) :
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
        /** Points read from [numbers], x, y and z of each in turn, kept as they are. */
        fun read(numbers: DoubleArray): List<Vec3> = PackedPoints(numbers)

        /**
         * [points] kept as numbers; those kept so already, or moved as their reader reads them ([MovedPoints]), as they are;
         * and the same point throughout, as a plane face's normals are, kept once ([SamePoints]).
         */
        fun of(points: List<Vec3>): List<Vec3> = if (points is PackedPoints || points is MovedPoints || points is SamePoints) {
            points
        } else if (points.size > 1 && allSame(points)) {
            SamePoints(points[0], points.size)
        } else {
            PackedPoints(
                DoubleArray(points.size * AXES).also { numbers ->
                    for (index in points.indices) {
                        val at = index * AXES
                        numbers[at] = points.xAt(index)
                        numbers[at + 1] = points.yAt(index)
                        numbers[at + 2] = points.zAt(index)
                    }
                },
            )
        }
    }
}

/**
 * Directions, a mesh's normals, kept as single-precision numbers, x, y and z of each in turn, each read a vector made
 * anew: a unit direction needs no more than single precision's seven digits to light and to pick by, and kept in double
 * the RC buggy's curved faces' normals took 21 MB at rest (2026-12-02).
 */
internal class PackedDirections private constructor(private val numbers: FloatArray) :
    AbstractList<Vec3>(),
    RandomAccess {
    override val size: Int get() = numbers.size / AXES

    override fun get(index: Int): Vec3 = Vec3(x(index), y(index), z(index))

    fun x(index: Int): Double = numbers[index * AXES].toDouble()

    fun y(index: Int): Double = numbers[index * AXES + 1].toDouble()

    fun z(index: Int): Double = numbers[index * AXES + 2].toDouble()

    companion object {
        /** [directions] kept as single-precision numbers, or once where they are all the same ([SamePoints]). */
        fun of(directions: List<Vec3>): List<Vec3> = if (directions is PackedDirections || directions is MovedPoints ||
            directions is SamePoints
        ) {
            directions
        } else if (directions.size > 1 && allSame(directions)) {
            SamePoints(directions[0], directions.size)
        } else {
            PackedDirections(
                FloatArray(directions.size * AXES).also { numbers ->
                    for (index in directions.indices) {
                        val at = index * AXES
                        numbers[at] = directions.xAt(index).toFloat()
                        numbers[at + 1] = directions.yAt(index).toFloat()
                        numbers[at + 2] = directions.zAt(index).toFloat()
                    }
                },
            )
        }
    }
}

/**
 * These points kept as their numbers, 24 bytes a point rather than a vector's 32 and its reference's 4; kept so already,
 * these themselves. A volume's mesh for printing, kept for the next print, held 1.1 million points of the RC buggy's as
 * vectors at rest (2026-12-02).
 */
fun List<Vec3>.packed(): List<Vec3> = PackedPoints.of(this)

/**
 * These points' numbers, x, y and z of each in turn: those it keeps where they are kept as numbers ([packed]), to be
 * read and never changed, or made.
 */
fun List<Vec3>.numbers(): DoubleArray = ((this as? PackedPoints) ?: PackedPoints.of(this) as? PackedPoints)?.numbers
    ?: DoubleArray(size * AXES).also { numbers ->
        for (index in indices) {
            val at = index * AXES
            numbers[at] = xAt(index)
            numbers[at + 1] = yAt(index)
            numbers[at + 2] = zAt(index)
        }
    }

/** Points read from [numbers], x, y and z of each in turn, kept as they are, never copied. */
fun pointsOf(numbers: DoubleArray): List<Vec3> = PackedPoints.read(numbers)

/** The x of the point at [index] of these, read with no vector made for it where they are kept as numbers. */
fun List<Vec3>.xAt(index: Int): Double = when (this) {
    is PackedPoints -> x(index)
    is PackedDirections -> x(index)
    is MovedPoints -> x(index)
    is SamePoints -> point.x
    else -> this[index].x
}

/** The y of the point at [index] of these, as [xAt] reads the x. */
fun List<Vec3>.yAt(index: Int): Double = when (this) {
    is PackedPoints -> y(index)
    is PackedDirections -> y(index)
    is MovedPoints -> y(index)
    is SamePoints -> point.y
    else -> this[index].y
}

/** The z of the point at [index] of these, as [xAt] reads the x. */
fun List<Vec3>.zAt(index: Int): Double = when (this) {
    is PackedPoints -> z(index)
    is PackedDirections -> z(index)
    is MovedPoints -> z(index)
    is SamePoints -> point.z
    else -> this[index].z
}

/**
 * [size] points all at [point], kept once: a plane face's normals, the same at every corner of its mesh, took 24 bytes
 * a corner.
 */
internal class SamePoints(val point: Vec3, override val size: Int) :
    AbstractList<Vec3>(),
    RandomAccess {
    override fun get(index: Int): Vec3 {
        if (index !in 0 until size) throw IndexOutOfBoundsException("point $index of $size")
        return point
    }
}

/** Places in a plane kept as their numbers, x and y of each in turn: kept as vectors a place took 36 bytes for its 16. */
internal class PackedPlaces private constructor(private val numbers: DoubleArray) :
    AbstractList<Vec2>(),
    RandomAccess {
    override val size: Int get() = numbers.size / 2

    override fun get(index: Int): Vec2 = Vec2(numbers[2 * index], numbers[2 * index + 1])

    fun u(index: Int): Double = numbers[2 * index]

    fun v(index: Int): Double = numbers[2 * index + 1]

    companion object {
        /** [places] kept as numbers; those kept so already as they are. */
        fun of(places: List<Vec2>): List<Vec2> = places as? PackedPlaces ?: PackedPlaces(
            DoubleArray(places.size * 2).also { numbers ->
                for (index in places.indices) {
                    val place = places[index]
                    numbers[2 * index] = place.x
                    numbers[2 * index + 1] = place.y
                }
            },
        )
    }
}

/** The x of the place at [index] of these, read with no vector made for it where they are kept as numbers. */
internal fun List<Vec2>.uAt(index: Int): Double = if (this is PackedPlaces) u(index) else this[index].x

/** The y of the place at [index] of these, as [uAt] reads the x. */
internal fun List<Vec2>.vAt(index: Int): Double = if (this is PackedPlaces) v(index) else this[index].y

private fun allSame(points: List<Vec3>): Boolean {
    val x0 = points.xAt(0)
    val y0 = points.yAt(0)
    val z0 = points.zAt(0)
    for (index in 1 until points.size) {
        if (points.xAt(index) != x0 || points.yAt(index) != y0 || points.zAt(index) != z0) return false
    }
    return true
}
