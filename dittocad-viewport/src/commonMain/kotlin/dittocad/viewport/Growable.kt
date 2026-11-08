package dittocad.viewport

/** Doubles added one at a time, kept unboxed, in an array that grows as they come. */
internal class Doubles(capacity: Int = INITIAL) {
    private var values = DoubleArray(capacity.coerceAtLeast(1))

    var size = 0
        private set

    fun add(value: Double) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    operator fun get(index: Int): Double = values[index]
}

/** Ints added one at a time, kept unboxed, in an array that grows as they come. */
internal class Ints(capacity: Int = INITIAL) {
    private var values = IntArray(capacity.coerceAtLeast(1))

    var size = 0
        private set

    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    operator fun get(index: Int): Int = values[index]

    operator fun set(index: Int, value: Int) {
        values[index] = value
    }

    fun removeLast(): Int = values[--size]

    fun clear() {
        size = 0
    }

    fun toArray(): IntArray = values.copyOf(size)
}

/** Floats added one at a time, kept unboxed, in an array that grows as they come. */
internal class Floats(capacity: Int = INITIAL) {
    private var values = FloatArray(capacity.coerceAtLeast(1))

    var size = 0
        private set

    fun add(value: Float) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    fun clear() {
        size = 0
    }

    fun toArray(): FloatArray = values.copyOf(size)
}

private const val INITIAL = 64
