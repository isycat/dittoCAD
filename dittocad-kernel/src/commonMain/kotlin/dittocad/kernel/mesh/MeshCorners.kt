package dittocad.kernel.mesh

/**
 * A face mesh's triangles' corners, three to a triangle, each the index of its point: kept in two bytes each where every
 * index fits in them, as a face's do but for one of more than 65536 points, and in four otherwise. Read as numbers,
 * never boxed. Kept in four, the RC buggy's display meshes' corners took 14 MB at rest (2026-12-03). Equal only to
 * itself, as the array it stands for was: readers key what they work out of a mesh by its corners.
 */
class MeshCorners private constructor(private val small: CharArray?, private val large: IntArray?) {
    /** How many corners: three a triangle. */
    val size: Int = small?.size ?: checkNotNull(large).size

    /** The index of the point at corner [at]. */
    operator fun get(at: Int): Int {
        val few = small
        return if (few != null) few[at].code else checkNotNull(large)[at]
    }

    val indices: IntRange get() = 0 until size

    fun isEmpty(): Boolean = size == 0

    fun isNotEmpty(): Boolean = size != 0

    operator fun iterator(): IntIterator = object : IntIterator() {
        private var at = 0

        override fun hasNext(): Boolean = at < size

        override fun nextInt(): Int = get(at++)
    }

    /** Each corner's index, in order. */
    inline fun forEach(each: (Int) -> Unit) {
        for (at in 0 until size) each(get(at))
    }

    /** The corners as an array of their own. */
    fun toIntArray(): IntArray = small?.let { IntArray(it.size) { at -> it[at].code } } ?: checkNotNull(large).copyOf()

    fun toList(): List<Int> = toIntArray().asList()

    fun asList(): List<Int> = toList()

    /** The corners as an array of their own, to change. */
    fun copyOf(): IntArray = toIntArray()

    /** Whether [other] has the same corners in the same order. */
    fun contentEquals(other: MeshCorners): Boolean = when {
        this === other -> true
        size != other.size -> false
        small != null && other.small != null -> small.contentEquals(other.small)
        large != null && other.large != null -> large.contentEquals(other.large)
        else -> indices.all { get(it) == other[it] }
    }

    override fun toString(): String = toList().toString()

    companion object {
        /** No corners. */
        val NONE = of(IntArray(0))

        /** [corners], indices of points from zero, kept as small as they fit. */
        fun of(corners: IntArray): MeshCorners = if (corners.all { it <= Char.MAX_VALUE.code }) {
            MeshCorners(CharArray(corners.size) { corners[it].toChar() }, null)
        } else {
            MeshCorners(null, corners)
        }
    }
}
