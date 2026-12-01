package dittocad.render

import de.fabmax.kool.modules.ksl.lang.KslExprFloat1
import de.fabmax.kool.modules.ksl.lang.KslExprFloat3
import de.fabmax.kool.modules.ksl.lang.KslScopeBuilder
import de.fabmax.kool.modules.ksl.lang.abs
import de.fabmax.kool.modules.ksl.lang.clamp
import de.fabmax.kool.modules.ksl.lang.const
import de.fabmax.kool.modules.ksl.lang.div
import de.fabmax.kool.modules.ksl.lang.float1Var
import de.fabmax.kool.modules.ksl.lang.float3Value
import de.fabmax.kool.modules.ksl.lang.float3Var
import de.fabmax.kool.modules.ksl.lang.int1Var
import de.fabmax.kool.modules.ksl.lang.minus
import de.fabmax.kool.modules.ksl.lang.normalize
import de.fabmax.kool.modules.ksl.lang.plus
import de.fabmax.kool.modules.ksl.lang.rem
import de.fabmax.kool.modules.ksl.lang.step
import de.fabmax.kool.modules.ksl.lang.times
import de.fabmax.kool.modules.ksl.lang.toFloat1
import de.fabmax.kool.modules.ksl.lang.toInt1
import de.fabmax.kool.modules.ksl.lang.x
import de.fabmax.kool.modules.ksl.lang.y
import de.fabmax.kool.modules.ksl.lang.z
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val AXES = 3

// The whole numbers a float holds exactly; two of them a line's kind, the rest a normal's two octahedral axes.
private const val EXACT_BITS = 24
private const val KIND_BITS = 2
private const val AXIS_BITS = (EXACT_BITS - KIND_BITS) / 2
private const val AXIS_SPAN = 1 shl AXIS_BITS
private const val KIND_SPAN = 1 shl (2 * AXIS_BITS)

// An axis is written as one of AXIS_SPAN - 1 steps; the last number left over says the line has no such normal.
private const val AXIS_LAST = AXIS_SPAN - 2
private const val NONE = AXIS_SPAN - 1

/**
 * A line's normals, each one float, as [LineCorner] holds them: the normal folded onto an octahedron and its two axes
 * written as whole numbers ([AXIS_BITS] each), or none (a zero normal: a line along the rim of one face has no second).
 * The first carries the line's kind too ([TANGENT_EDGE], outline or edge). A line takes 11 floats, not 16.
 */
internal object TurnCode {
    /** [x], [y], [z] as one float, with [kind] (0, 1 or 2) where it is the line's first normal; nothing allocated. */
    fun of(x: Float, y: Float, z: Float, kind: Int = 0): Float {
        val length = abs(x) + abs(y) + abs(z)
        if (length == 0f) return (kind * KIND_SPAN + NONE * AXIS_SPAN + NONE).toFloat()
        val nx = x / length
        val ny = y / length
        // The octahedron's lower half folded over onto its upper.
        val lower = z < 0f
        val a = if (lower) (1f - abs(ny)) * signOf(nx) else nx
        val b = if (lower) (1f - abs(nx)) * signOf(ny) else ny
        return (kind * KIND_SPAN + step(a) * AXIS_SPAN + step(b)).toFloat()
    }

    /** The line's kind [code] carries. */
    fun kindOf(code: Float): Int = code.toInt() / KIND_SPAN

    /** The unit normal [code] says, or zeros where it says none. */
    fun normalOf(code: Float): FloatArray {
        val rest = code.toInt() % KIND_SPAN
        val (u, v) = rest / AXIS_SPAN to rest % AXIS_SPAN
        if (u == NONE) return FloatArray(AXES)
        val (a, b) = u.toFloat() / AXIS_LAST * 2f - 1f to v.toFloat() / AXIS_LAST * 2f - 1f
        val z = 1f - abs(a) - abs(b)
        val t = (-z).coerceIn(0f, 1f)
        val x = a - (if (a >= 0f) t else -t)
        val y = b - (if (b >= 0f) t else -t)
        val norm = sqrt(x * x + y * y + z * z)
        return floatArrayOf(x / norm, y / norm, z / norm)
    }

    private fun signOf(value: Float) = if (value >= 0f) 1f else -1f

    private fun step(axis: Float) = ((axis + 1f) / 2f * AXIS_LAST).roundToInt().coerceIn(0, AXIS_LAST)
}

/** The line's kind [code] carries, as [TurnCode.kindOf] reads it. */
internal fun KslScopeBuilder.kindOf(code: KslExprFloat1): KslExprFloat1 = float1Var((code.toInt1() / KIND_SPAN.const).toFloat1())

/** The normal [code] says, as [TurnCode.normalOf] reads it: unit, or zero where it says none. */
internal fun KslScopeBuilder.normalOf(code: KslExprFloat1): KslExprFloat3 {
    val rest = int1Var(code.toInt1() % KIND_SPAN.const)
    val u = float1Var((rest / AXIS_SPAN.const).toFloat1())
    val v = float1Var((rest % AXIS_SPAN.const).toFloat1())
    val known = float1Var(1f.const - step((NONE - 1).toFloat().const + 0.5f.const, u))
    val a = float1Var(u / AXIS_LAST.toFloat().const * 2f.const - 1f.const)
    val b = float1Var(v / AXIS_LAST.toFloat().const * 2f.const - 1f.const)
    val z = float1Var(1f.const - abs(a) - abs(b))
    val t = float1Var(clamp(0f.const - z, 0f.const, 1f.const))
    val x = float1Var(a - (step(0f.const, a) * 2f.const - 1f.const) * t)
    val y = float1Var(b - (step(0f.const, b) * 2f.const - 1f.const) * t)
    val unit = float3Var(normalize(float3Value(x, y, z)))
    return float3Var(float3Value(unit.x * known, unit.y * known, unit.z * known))
}
