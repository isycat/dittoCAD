package dittocad.kernel.math

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A right-handed orthonormal coordinate system. */
data class Frame(val origin: Vec3, val x: Vec3, val y: Vec3) {
    /** Kept once made: every bend and distance of a surface round an axis reads it, and each read made it again. */
    val z: Vec3 = x cross y

    fun toWorld(local: Vec3): Vec3 = origin + x * local.x + y * local.y + z * local.z

    /**
     * How far [p] lies from the z axis: the length of its offset's share along x and y, worked a coordinate at a time
     * as the offset's dot products take it, with no vector made. Every bound of a cone's or torus's bend reads it.
     */
    fun offAxis(p: Vec3): Double {
        val ox = p.x - origin.x
        val oy = p.y - origin.y
        val oz = p.z - origin.z
        return hypot(ox * x.x + oy * x.y + oz * x.z, ox * y.x + oy * y.y + oz * y.z)
    }

    fun toLocal(world: Vec3): Vec3 {
        val offset = world - origin
        return Vec3(offset dot x, offset dot y, offset dot z)
    }

    /**
     * The frame moved by [transform]: its x and y moved, its z their cross product as ever, so under a reflection z is
     * turned round and the frame stays right-handed.
     */
    fun transformed(transform: Transform) = Frame(transform.point(origin), transform.direction(x), transform.direction(y))

    /** The frame moved by [transform] with its z moved too: under a reflection its y is turned round instead. */
    fun transformedKeepingZ(transform: Transform) = if (transform.reflects) {
        Frame(transform.point(origin), transform.direction(x), -transform.direction(y))
    } else {
        transformed(transform)
    }

    companion object {
        val WORLD = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

        /** A frame at [origin] with [z] as its third axis and [x] as near its first as squareness allows. */
        fun fromZ(origin: Vec3, z: Vec3, x: Vec3 = z.anyPerpendicular()): Frame {
            val unitZ = z.normalized()
            val unitX = (x - unitZ * (x dot unitZ)).normalized()
            return Frame(origin, unitX, unitZ cross unitX)
        }
    }
}

/** A rigid motion, or one in a mirror: an orthogonal matrix given by its rows, then a translation. */
data class Transform(val row0: Vec3, val row1: Vec3, val row2: Vec3, val translation: Vec3) {
    /** Whether the motion turns space inside out, as a reflection does: its matrix's determinant is negative. */
    val reflects: Boolean get() = ((row0 cross row1) dot row2) < 0.0

    fun direction(v: Vec3) = Vec3(row0 dot v, row1 dot v, row2 dot v)

    fun point(p: Vec3): Vec3 = direction(p) + translation

    /** The least box holding [box] carried by this motion: its middle carried, its half-sizes by the rows' sizes along each. */
    fun placed(box: Aabb): Aabb {
        val (middle, half) = (box.min + box.max) / 2.0 to (box.max - box.min) / 2.0
        val reach = Vec3(spread(row0, half), spread(row1, half), spread(row2, half))
        val at = point(middle)
        return Aabb(at - reach, at + reach)
    }

    private fun spread(row: Vec3, half: Vec3) = abs(row.x) * half.x + abs(row.y) * half.y + abs(row.z) * half.z

    /** The motion that applies [first], then this one. */
    infix fun after(first: Transform): Transform {
        val columns = listOf(first.columnX, first.columnY, first.columnZ).map(::direction)
        return Transform(
            Vec3(columns[0].x, columns[1].x, columns[2].x),
            Vec3(columns[0].y, columns[1].y, columns[2].y),
            Vec3(columns[0].z, columns[1].z, columns[2].z),
            point(first.translation),
        )
    }

    fun inverse(): Transform {
        val rotation = Transform(columnX, columnY, columnZ, Vec3.ZERO)
        // Added to nought, a nought move stays +0.0, so the inverse of the identity is the identity (a -0.0 is another number).
        return rotation.copy(translation = Vec3.ZERO - rotation.direction(translation))
    }

    private val columnX get() = Vec3(row0.x, row1.x, row2.x)
    private val columnY get() = Vec3(row0.y, row1.y, row2.y)
    private val columnZ get() = Vec3(row0.z, row1.z, row2.z)

    companion object {
        val IDENTITY = Transform(Vec3.X, Vec3.Y, Vec3.Z, Vec3.ZERO)

        fun translation(offset: Vec3) = IDENTITY.copy(translation = offset)

        /** Reflection in the plane through [point] square to [normal]. */
        fun reflection(point: Vec3, normal: Vec3): Transform {
            val unit = normal.normalized()
            // The matrix is symmetric, so its rows are the axes reflected.
            val (x, y, z) = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { it - unit * (2.0 * (it dot unit)) }
            val across = Transform(x, y, z, Vec3.ZERO)
            return across.copy(translation = point - across.direction(point))
        }

        /** Rotation by [angle] radians, right-handed about the line through [point] along [axis]. */
        fun rotation(axis: Vec3, angle: Double, point: Vec3 = Vec3.ZERO): Transform {
            val u = axis.normalized()
            val c = cos(angle)
            val s = sin(angle)
            val t = 1.0 - c
            val about = Transform(
                Vec3(t * u.x * u.x + c, t * u.x * u.y - s * u.z, t * u.x * u.z + s * u.y),
                Vec3(t * u.x * u.y + s * u.z, t * u.y * u.y + c, t * u.y * u.z - s * u.x),
                Vec3(t * u.x * u.z - s * u.y, t * u.y * u.z + s * u.x, t * u.z * u.z + c),
                Vec3.ZERO,
            )
            return about.copy(translation = point - about.direction(point))
        }
    }
}

/** An axis-aligned box. */
data class Aabb(val min: Vec3, val max: Vec3) {
    fun overlaps(other: Aabb, margin: Double = 0.0): Boolean = min.x <= other.max.x + margin &&
        other.min.x <= max.x + margin &&
        min.y <= other.max.y + margin &&
        other.min.y <= max.y + margin &&
        min.z <= other.max.z + margin &&
        other.min.z <= max.z + margin

    fun contains(p: Vec3, margin: Double = 0.0): Boolean = p.x >= min.x - margin &&
        p.x <= max.x + margin &&
        p.y >= min.y - margin &&
        p.y <= max.y + margin &&
        p.z >= min.z - margin &&
        p.z <= max.z + margin

    fun including(p: Vec3) = Aabb(
        Vec3(min(min.x, p.x), min(min.y, p.y), min(min.z, p.z)),
        Vec3(max(max.x, p.x), max(max.y, p.y), max(max.z, p.z)),
    )

    /** This box grown to hold [other]'s corners, as including each would, with no box made between. */
    fun union(other: Aabb): Aabb = Aabb(
        Vec3(
            min(min(min.x, other.min.x), other.max.x),
            min(min(min.y, other.min.y), other.max.y),
            min(min(min.z, other.min.z), other.max.z),
        ),
        Vec3(
            max(max(max.x, other.min.x), other.max.x),
            max(max(max.y, other.min.y), other.max.y),
            max(max(max.z, other.min.z), other.max.z),
        ),
    )

    /** The box grown by [margin] on every side. */
    fun grown(margin: Double): Aabb = Vec3(margin, margin, margin).let { Aabb(min - it, max + it) }

    /** Whether the segment from [origin] along the unit [direction] for [length] passes within [margin] of the box. */
    fun meetsSegment(origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean {
        // Slab by slab, number by number: asked of every box a search's segments pass, the pairs and triples each made
        // were the most a solid's check made of any one thing.
        val lx = min.x - margin
        val ly = min.y - margin
        val lz = min.z - margin
        val hx = max.x + margin
        val hy = max.y + margin
        val hz = max.z + margin
        val outside = (direction.x == 0.0 && origin.x !in lx..hx) || (direction.y == 0.0 && origin.y !in ly..hy) ||
            (direction.z == 0.0 && origin.z !in lz..hz)
        if (outside) return false
        val near =
            max(
                max(max(0.0, slab(origin.x, direction.x, lx, hx, true)), slab(origin.y, direction.y, ly, hy, true)),
                slab(origin.z, direction.z, lz, hz, true),
            )
        val far =
            min(
                min(min(length, slab(origin.x, direction.x, lx, hx, false)), slab(origin.y, direction.y, ly, hy, false)),
                slab(origin.z, direction.z, lz, hz, false),
            )
        return near <= far
    }

    /** The box's eight corners. */
    val corners: List<Vec3>
        get() = listOf(min.x, max.x).flatMap { x -> listOf(min.y, max.y).flatMap { y -> listOf(min.z, max.z).map { z -> Vec3(x, y, z) } } }

    /** How far the box reaches along the unit [direction] from [origin]: the most any point of it lies ahead. */
    fun reachAlong(origin: Vec3, direction: Vec3): Double = corners.maxOf { (it - origin) dot direction }

    /** The box both boxes cover; inverted along an axis where they do not overlap. */
    fun intersection(other: Aabb): Aabb = Aabb(
        Vec3(max(min.x, other.min.x), max(min.y, other.min.y), max(min.z, other.min.z)),
        Vec3(min(max.x, other.max.x), min(max.y, other.max.y), min(max.z, other.max.z)),
    )

    val size: Vec3 get() = max - min

    val center: Vec3 get() = (min + max) * 0.5

    companion object {
        /** The box round [points], found in one pass with no box made for each point (a face's rim has thousands). */
        fun of(points: Iterable<Vec3>): Aabb {
            val first = points.first()
            var (lowX, lowY, lowZ) = first
            var (highX, highY, highZ) = first
            for (p in points) {
                lowX = min(lowX, p.x)
                lowY = min(lowY, p.y)
                lowZ = min(lowZ, p.z)
                highX = max(highX, p.x)
                highY = max(highY, p.y)
                highZ = max(highZ, p.z)
            }
            return Aabb(Vec3(lowX, lowY, lowZ), Vec3(highX, highY, highZ))
        }
    }
}

/**
 * Where a segment from [from] running at [along] enters the slab from [low] to [high], if [entering], else where it
 * leaves it: without bound either way where it runs along the slab.
 */
internal fun slab(from: Double, along: Double, low: Double, high: Double, entering: Boolean): Double = when {
    along == 0.0 -> if (entering) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
    entering -> minOf((low - from) / along, (high - from) / along)
    else -> maxOf((low - from) / along, (high - from) / along)
}
