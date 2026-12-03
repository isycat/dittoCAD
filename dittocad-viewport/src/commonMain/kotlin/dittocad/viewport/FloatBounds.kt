package dittocad.viewport

/** [value] in single precision, rounded down where it is not exact: a box's least corner kept in floats still holds it. */
fun floatBelow(value: Double): Float = value.toFloat().let { if (it.toDouble() > value) -upFrom(-it) else it }

/** [value] in single precision, rounded up where it is not exact: a box's most corner kept in floats still holds it. */
fun floatAbove(value: Double): Float = value.toFloat().let { if (it.toDouble() < value) upFrom(it) else it }

/** The float just above [value], a finite one: kotlin.math has none for floats on every platform. */
private fun upFrom(value: Float): Float = when {
    value == 0f -> Float.MIN_VALUE
    value > 0f -> Float.fromBits(value.toRawBits() + 1)
    else -> Float.fromBits(value.toRawBits() - 1)
}
