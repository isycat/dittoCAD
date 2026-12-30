package dittocad.viewport

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A circle on the world's ground round ([x], [y]) that holds a part seen from above. */
data class GroundCircle(val x: Double, val y: Double, val radius: Double)

/**
 * Where on the world's ground the grid shows, and how strongly: a square [side] wide from ([x], [y]), as [strengths], one
 * byte for each of [SIZE] by [SIZE] even squares of it, row after row along y; nothing beyond it. It hangs on the parts
 * alone, never on the view.
 */
class GroundField private constructor(val strengths: ByteArray, val x: Double, val y: Double, val side: Double) {
    /** How much of the grid shows at ([atX], [atY]) of the ground, as the GPU reads it: between the squares' middles. */
    fun at(atX: Double, atY: Double): Float {
        val (u, v) = (atX - x) / side * SIZE - HALF to (atY - y) / side * SIZE - HALF
        val (i, j) = floor(u).toInt() to floor(v).toInt()
        val (s, t) = (u - i).toFloat() to (v - j).toFloat()
        val low = held(i, j) * (1 - s) + held(i + 1, j) * s
        return low * (1 - t) + (held(i, j + 1) * (1 - s) + held(i + 1, j + 1) * s) * t
    }

    private fun held(i: Int, j: Int): Float =
        if (i !in 0 until SIZE || j !in 0 until SIZE) 0f else (strengths[j * SIZE + i].toInt() and FULL) / FULL.toFloat()

    /** Whether it shows the grid as [other] does. */
    fun sameAs(other: GroundField?): Boolean =
        other != null && other.strengths === strengths && other.x == x && other.y == y && other.side == side

    companion object {
        /** How many squares a field has along each side. */
        const val SIZE = 256

        /** How many times a part's own circle its field reaches. */
        const val REACH = 4.0

        // The field of one circle, of whatever size it is: the same strengths, laid over more or less ground.
        private val lone: ByteArray by lazy {
            strengthsOf(listOf(GroundCircle(HALF, HALF, HALF - 1.0 / SIZE)), 0.0, 0.0, 1.0)
        }

        /**
         * The field round [circle] alone: full over its inner half, falling smoothly to nothing over the outer, [REACH]
         * times as far as the circle. Its strengths are made once, for every circle.
         */
        fun of(circle: GroundCircle): GroundField {
            val half = circle.radius * REACH / (1 - 2.0 / SIZE)
            return GroundField(lone, circle.x - half, circle.y - half, 2 * half)
        }

        /**
         * The field round all of [circles]: each one's own, never brighter where two lie over each other, and those that
         * meet or come near melted into one shape, the gap between them filled and the fade following what they are
         * together. It is the same in whatever order they come.
         */
        fun of(circles: Collection<GroundCircle>): GroundField {
            val fields = apart(circles)
            if (fields.size == 1) return of(circles.maxBy { it.radius })
            val fill = fields.maxOf { it.radius } * FILLED
            // Room for the shape grown by what is filled, and for the ground round that.
            val (left, low) = fields.minOf { it.x - it.radius } to fields.minOf { it.y - it.radius }
            val (right, high) = fields.maxOf { it.x + it.radius } to fields.maxOf { it.y + it.radius }
            val across = maxOf(right - left, high - low) + 2 * fill
            val side = across / (1 - 2 * EDGE / SIZE)
            val (x, y) = (left + right - side) / 2 to (low + high - side) / 2
            return GroundField(strengthsOf(fields, x, y, side, fill), x, y, side)
        }

        /** The fields of [circles], but those that lie wholly where another is full. */
        private fun apart(circles: Collection<GroundCircle>): List<GroundCircle> {
            val order = compareByDescending<GroundCircle> { it.radius }.thenBy { it.x }.thenBy { it.y }
            return circles.sortedWith(order).fold(emptyList()) { kept, circle ->
                val field = circle.copy(radius = circle.radius * REACH)
                val lost = kept.any { hypot(it.x - field.x, it.y - field.y) + field.radius <= it.radius * FULL_SHARE }
                if (lost) kept else kept + field
            }
        }
    }
}

/**
 * The strengths of [fields] over the square [side] wide from ([x], [y]): the strongest any has of its own and, with [fill]
 * more than nothing, that of the shape they are once grown by [fill] and shrunk by it again, which fills what is narrower.
 */
private fun strengthsOf(fields: List<GroundCircle>, x: Double, y: Double, side: Double, fill: Double = 0.0): ByteArray {
    val size = GroundField.SIZE
    val step = side / size
    val own = FloatArray(size * size)
    // How far from each square's middle the nearest field is: nothing or less inside one.
    val outside = FloatArray(size * size)
    for (j in 0 until size) {
        for (i in 0 until size) {
            val (px, py) = x + (i + HALF) * step to y + (j + HALF) * step
            var strongest = 0f
            var nearest = Float.MAX_VALUE
            for (field in fields) {
                val away = hypot(px - field.x, py - field.y)
                strongest = maxOf(strongest, faded(field.radius - away, field.radius))
                nearest = minOf(nearest, (away - field.radius).toFloat())
            }
            own[j * size + i] = strongest
            outside[j * size + i] = nearest
        }
    }
    val widest = fields.maxOf { it.radius }
    val together = if (fill > 0.0) depths(BooleanArray(size * size) { outside[it] > fill }, size) else null
    return ByteArray(size * size) { at ->
        // The edge runs half a square nearer than the middle of the nearest square past it, which the depth is taken to.
        val joined = together?.let { faded((it[at] - HALF) * step - fill, widest) } ?: 0f
        (maxOf(own[at], joined) * FULL).roundToInt().toByte()
    }
}

/** How strong a field [radius] wide is [inside] its edge: smoothly from nothing at the edge to all of it halfway in. */
private fun faded(inside: Double, radius: Double): Float {
    val share = (inside / (radius * (1 - FULL_SHARE))).coerceIn(0.0, 1.0).toFloat()
    // The smooth step between 0 and 1: level at both ends.
    return share * share * (1 + 2 * (1 - share))
}

/** How far each square of a [size] by [size] field is, in squares, from the nearest that is [out]. */
private fun depths(out: BooleanArray, size: Int): FloatArray {
    val far = (2.0 * size * size).toFloat()
    val squared = FloatArray(size * size) { if (out[it]) 0f else far }
    val line = FloatArray(size)
    val hull = Hull(size)
    for (i in 0 until size) {
        for (j in 0 until size) line[j] = squared[j * size + i]
        hull.over(line)
        for (j in 0 until size) squared[j * size + i] = line[j]
    }
    for (j in 0 until size) {
        squared.copyInto(line, 0, j * size, (j + 1) * size)
        hull.over(line)
        line.copyInto(squared, j * size)
    }
    for (at in squared.indices) squared[at] = sqrt(squared[at])
    return squared
}

/** The lowest of the parabolas standing on a line's values, found in one pass along it and read back in another. */
private class Hull(size: Int) {
    private val feet = IntArray(size)
    private val from = FloatArray(size + 1)
    private val heights = FloatArray(size)

    /** Turns [line]'s squared distances into those to the nearest along it as well. */
    fun over(line: FloatArray) {
        line.copyInto(heights)
        var last = 0
        feet[0] = 0
        from[0] = Float.NEGATIVE_INFINITY
        for (q in 1 until line.size) {
            var meets = meeting(q, feet[last])
            while (meets <= from[last]) meets = meeting(q, feet[--last])
            feet[++last] = q
            from[last] = meets
        }
        val count = last
        var at = 0
        for (q in line.indices) {
            while (at < count && from[at + 1] < q) at++
            val away = q - feet[at]
            line[q] = away * away + heights[feet[at]]
        }
    }

    private fun meeting(q: Int, p: Int): Float = (heights[q] - heights[p] + (q * q - p * p)) / (2 * (q - p))
}

private const val HALF = 0.5
private const val FULL = 255

// The inner share of a field that is full.
private const val FULL_SHARE = 0.5

// How far a gap between fields is filled from either side, as a share of the widest one's reach.
private const val FILLED = 0.25

// How many squares at least lie round what the fields, grown, cover.
private const val EDGE = 3.0
