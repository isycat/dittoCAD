package dittocad.kernel.math

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** A point or direction on a surface's parameter plane, or on a sketch plane in millimetres. */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)

    operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)

    operator fun times(scale: Double) = Vec2(x * scale, y * scale)

    infix fun dot(other: Vec2): Double = x * other.x + y * other.y

    /** The z component of the three-dimensional cross product. */
    infix fun cross(other: Vec2): Double = x * other.y - y * other.x

    val length: Double get() = sqrt(this dot this)

    /** How far [other] is: the length of this less it, worked out with no vector made. */
    fun distanceTo(other: Vec2): Double {
        val dx = x - other.x
        val dy = y - other.y
        return sqrt(dx * dx + dy * dy)
    }

    val isFinite: Boolean get() = x.isFinite() && y.isFinite()
}

/** A point or direction in model space, in millimetres. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Double) = Vec3(x * scale, y * scale, z * scale)

    operator fun div(scale: Double) = Vec3(x / scale, y / scale, z / scale)

    operator fun unaryMinus() = Vec3(-x, -y, -z)

    infix fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z

    infix fun cross(other: Vec3) = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    val length: Double get() = sqrt(this dot this)

    /** How far [other] is: the length of this less it, worked out with no vector made (most searches ask it most). */
    fun distanceTo(other: Vec3): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    val isFinite: Boolean get() = x.isFinite() && y.isFinite() && z.isFinite()

    fun normalized(): Vec3 {
        val length = length
        require(length > 0.0) { "a zero vector has no direction" }
        return this / length
    }

    /** A unit vector square to this one, chosen from the axis this one leans on least. */
    fun anyPerpendicular(): Vec3 {
        val ax = abs(x)
        val ay = abs(y)
        val az = abs(z)
        val rx: Double
        val ry: Double
        val rz: Double
        when {
            ax <= ay && ax <= az -> {
                rx = 0.0
                ry = z
                rz = -y
            }
            ay <= az -> {
                rx = -z
                ry = 0.0
                rz = x
            }
            else -> {
                rx = y
                ry = -x
                rz = 0.0
            }
        }
        val length = sqrt(rx * rx + ry * ry + rz * rz)
        require(length > 0.0) { "a zero vector has no direction" }
        return Vec3(rx / length, ry / length, rz / length)
    }

    val largestComponent: Double get() = max(abs(x), max(abs(y), abs(z)))

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        val X = Vec3(1.0, 0.0, 0.0)
        val Y = Vec3(0.0, 1.0, 0.0)
        val Z = Vec3(0.0, 0.0, 1.0)
    }
}
