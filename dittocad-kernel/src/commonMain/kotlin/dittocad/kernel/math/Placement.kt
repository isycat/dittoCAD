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

    fun toWorld(local: Vec3): Vec3 = Vec3(
        origin.x + x.x * local.x + y.x * local.y + z.x * local.z,
        origin.y + x.y * local.x + y.y * local.y + z.y * local.z,
        origin.z + x.z * local.x + y.z * local.y + z.z * local.z,
    )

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
        val ox = world.x - origin.x
        val oy = world.y - origin.y
        val oz = world.z - origin.z
        return Vec3(ox * x.x + oy * x.y + oz * x.z, ox * y.x + oy * y.y + oz * y.z, ox * z.x + oy * z.y + oz * z.z)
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

    fun point(p: Vec3): Vec3 = Vec3((row0 dot p) + translation.x, (row1 dot p) + translation.y, (row2 dot p) + translation.z)

    /** The least box holding [box] carried by this motion: its middle carried, its half-sizes by the rows' sizes along each. */
    fun placed(box: Aabb): Aabb {
        val mx = (box.minX + box.maxX) * 0.5
        val my = (box.minY + box.maxY) * 0.5
        val mz = (box.minZ + box.maxZ) * 0.5
        val hx = (box.maxX - box.minX) / 2.0
        val hy = (box.maxY - box.minY) / 2.0
        val hz = (box.maxZ - box.minZ) / 2.0
        val rx = spread(row0, hx, hy, hz)
        val ry = spread(row1, hx, hy, hz)
        val rz = spread(row2, hx, hy, hz)
        val ax = row0.x * mx + row0.y * my + row0.z * mz + translation.x
        val ay = row1.x * mx + row1.y * my + row1.z * mz + translation.y
        val az = row2.x * mx + row2.y * my + row2.z * mz + translation.z
        return Aabb(ax - rx, ay - ry, az - rz, ax + rx, ay + ry, az + rz)
    }

    private fun spread(row: Vec3, hx: Double, hy: Double, hz: Double) = abs(row.x) * hx + abs(row.y) * hy + abs(row.z) * hz

    /** The motion that applies [first], then this one. */
    infix fun after(first: Transform): Transform = Transform(
        composedRow(row0, first),
        composedRow(row1, first),
        composedRow(row2, first),
        point(first.translation),
    )

    private fun composedRow(row: Vec3, first: Transform) = Vec3(
        row.x * first.row0.x + row.y * first.row1.x + row.z * first.row2.x,
        row.x * first.row0.y + row.y * first.row1.y + row.z * first.row2.y,
        row.x * first.row0.z + row.y * first.row1.z + row.z * first.row2.z,
    )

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

/**
 * An axis-aligned box, its corners kept as six numbers in the box itself: hundreds of thousands are kept at once (an
 * edge's, a face's, a tree node's), and two corner points besides took half as much again as the box.
 */
class Aabb(val minX: Double, val minY: Double, val minZ: Double, val maxX: Double, val maxY: Double, val maxZ: Double) {
    constructor(min: Vec3, max: Vec3) : this(min.x, min.y, min.z, max.x, max.y, max.z)

    /** The least corner, made when asked. */
    val min: Vec3 get() = Vec3(minX, minY, minZ)

    /** The most corner, made when asked. */
    val max: Vec3 get() = Vec3(maxX, maxY, maxZ)

    operator fun component1(): Vec3 = min

    operator fun component2(): Vec3 = max

    override fun equals(other: Any?): Boolean = this === other ||
        (
            other is Aabb && minX == other.minX && minY == other.minY && minZ == other.minZ && maxX == other.maxX &&
                maxY == other.maxY && maxZ == other.maxZ
            )

    // Stepped as a data class steps its fields' hashes.
    override fun hashCode(): Int = hashVec3(minX, minY, minZ) * (Int.SIZE_BITS - 1) + hashVec3(maxX, maxY, maxZ)

    override fun toString(): String = "Aabb(min=$min, max=$max)"

    fun overlaps(other: Aabb, margin: Double = 0.0): Boolean = minX <= other.maxX + margin &&
        other.minX <= maxX + margin &&
        minY <= other.maxY + margin &&
        other.minY <= maxY + margin &&
        minZ <= other.maxZ + margin &&
        other.minZ <= maxZ + margin

    fun contains(p: Vec3, margin: Double = 0.0): Boolean = p.x >= minX - margin &&
        p.x <= maxX + margin &&
        p.y >= minY - margin &&
        p.y <= maxY + margin &&
        p.z >= minZ - margin &&
        p.z <= maxZ + margin

    fun including(p: Vec3) = Aabb(min(minX, p.x), min(minY, p.y), min(minZ, p.z), max(maxX, p.x), max(maxY, p.y), max(maxZ, p.z))

    /** This box grown to hold [other]'s corners, as including each would, with no box made between. */
    fun union(other: Aabb): Aabb = Aabb(
        min(min(minX, other.minX), other.maxX),
        min(min(minY, other.minY), other.maxY),
        min(min(minZ, other.minZ), other.maxZ),
        max(max(maxX, other.minX), other.maxX),
        max(max(maxY, other.minY), other.maxY),
        max(max(maxZ, other.minZ), other.maxZ),
    )

    /** The box grown by [margin] on every side. */
    fun grown(margin: Double): Aabb = Aabb(minX - margin, minY - margin, minZ - margin, maxX + margin, maxY + margin, maxZ + margin)

    /** Whether the segment from [origin] along the unit [direction] for [length] passes within [margin] of the box. */
    fun meetsSegment(origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean {
        // Slab by slab, number by number: asked of every box a search's segments pass, the pairs and triples each made
        // were the most a solid's check made of any one thing.
        val lx = minX - margin
        val ly = minY - margin
        val lz = minZ - margin
        val hx = maxX + margin
        val hy = maxY + margin
        val hz = maxZ + margin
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
        get() = listOf(minX, maxX).flatMap { x -> listOf(minY, maxY).flatMap { y -> listOf(minZ, maxZ).map { z -> Vec3(x, y, z) } } }

    /** How far the box reaches along the unit [direction] from [origin]: the most any point of it lies ahead. */
    fun reachAlong(origin: Vec3, direction: Vec3): Double = max((minX - origin.x) * direction.x, (maxX - origin.x) * direction.x) +
        max((minY - origin.y) * direction.y, (maxY - origin.y) * direction.y) +
        max((minZ - origin.z) * direction.z, (maxZ - origin.z) * direction.z)

    /** The box both boxes cover; inverted along an axis where they do not overlap. */
    fun intersection(other: Aabb): Aabb = Aabb(
        max(minX, other.minX),
        max(minY, other.minY),
        max(minZ, other.minZ),
        min(maxX, other.maxX),
        min(maxY, other.maxY),
        min(maxZ, other.maxZ),
    )

    val size: Vec3 get() = Vec3(maxX - minX, maxY - minY, maxZ - minZ)

    val center: Vec3 get() = Vec3((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5)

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
            return Aabb(lowX, lowY, lowZ, highX, highY, highZ)
        }
    }
}

/** The least corner's number along [axis], 0 for x, 1 for y, 2 for z: read with no corner made. */
fun Aabb.least(axis: Int): Double = when (axis) {
    0 -> minX
    1 -> minY
    else -> minZ
}

/** The most corner's number along [axis], as [least]. */
fun Aabb.most(axis: Int): Double = when (axis) {
    0 -> maxX
    1 -> maxY
    else -> maxZ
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

/** [Vec3.hashCode] worked out from its three coordinates with no vector made. */
private fun hashVec3(x: Double, y: Double, z: Double): Int {
    val step = Int.SIZE_BITS - 1
    return (x.hashCode() * step + y.hashCode()) * step + z.hashCode()
}
