package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A box tree keeps its nodes and not the corners of the boxes it was made from: a search reads only the nodes, and a
 * body's triangle trees held each triangle's corners besides, tens of megabytes of the RC buggy at rest (2026-11-27).
 */
class BoxTreeKeepsNodesTest {
    @Test
    fun theTreeKeepsLessThanTheBoxesItWasMadeFrom() {
        val lows = DoubleArray(ITEMS * BoxTree.AXES) { it.toDouble() }
        val highs = DoubleArray(ITEMS * BoxTree.AXES) { it + 1.0 }
        val tree = BoxTree(lows, highs)
        val held = arraysHeld(tree)
        assertTrue(held.keys.none { it === lows || it === highs }, "the corners given are kept")
        val bytes = held.values.sum()
        assertTrue(bytes < (lows.size + highs.size) * Double.SIZE_BYTES, "$bytes bytes kept for $ITEMS boxes")
    }

    /**
     * A tree of a face's triangles holds more of them to a leaf: it keeps under half the bytes a triangle that a tree of
     * four to a leaf keeps, and a ray still finds every triangle it enters.
     */
    @Test
    fun aTriangleTreeKeepsFewerNodes() {
        val lows = DoubleArray(ITEMS * BoxTree.AXES) { it.toDouble() }
        val highs = DoubleArray(ITEMS * BoxTree.AXES) { it + 1.0 }
        val (fine, wide) = BoxTree(lows, highs) to BoxTree(lows, highs, BoxTree.TRIANGLE_LEAF)
        val (fineBytes, wideBytes) = arraysHeld(fine).values.sum() to arraysHeld(wide).values.sum()
        assertTrue(2 * wideBytes < fineBytes, "$wideBytes bytes kept, $fineBytes four to a leaf")
        fun found(tree: BoxTree): Set<Int> = HashSet<Int>().also { hits ->
            tree.entered(Ray(Vec3(0.5, 0.5, -5.0), Vec3(1.0, 1.0, 1.0).normalized()), { Double.POSITIVE_INFINITY }, { hits += it })
        }
        assertTrue(found(fine).isNotEmpty(), "the ray enters some")
        assertTrue(found(wide).containsAll(found(fine)), "a ray finds what it found")
    }

    /**
     * Its nodes' boxes take half what boxes in double precision take, rounded outward: a box whose sides lie between two
     * single-precision numbers is still entered by a ray that grazes it, and missed by one that passes just outside.
     */
    @Test
    fun nodesTakeHalfAndStillHoldWhatTheyHeld() {
        val lows = DoubleArray(ITEMS * BoxTree.AXES) { it.toDouble() }
        val highs = DoubleArray(ITEMS * BoxTree.AXES) { it + 1.0 }
        val held = arraysHeld(BoxTree(lows, highs)).keys
        assertTrue(held.none { it is DoubleArray } && held.any { it is FloatArray }, "its nodes' boxes kept in single precision")
        // A side at 0.1 lies between two floats; a ray along it, at exactly 0.1, enters the box.
        val box = Aabb(Vec3(0.1, 0.1, 0.1), Vec3(1.1, 1.1, 1.1))
        val tree = BoxTree(listOf(box))
        fun found(origin: Vec3): Boolean {
            var hit = false
            tree.entered(Ray(origin, Vec3.Z), { Double.POSITIVE_INFINITY }, { hit = true })
            return hit
        }
        assertTrue(found(Vec3(0.1, 0.1, -5.0)), "a ray along its low corner enters it")
        assertTrue(found(Vec3(1.1, 1.1, -5.0)), "a ray along its high corner enters it")
        assertTrue(!found(Vec3(1.2, 1.2, -5.0)), "a ray beside it misses")
    }

    private companion object {
        const val ITEMS = 1000
    }
}

/** The arrays of numbers [root] holds, through its fields and those of what it holds, with the bytes of each. */
internal fun arraysHeld(root: Any): Map<Any, Long> {
    val seen = IdentityHashMap<Any, Boolean>()
    val arrays = IdentityHashMap<Any, Long>()
    val pending = ArrayDeque(listOf(root))
    while (pending.isNotEmpty()) {
        val at = pending.removeFirst()
        if (seen.put(at, true) != null) continue
        when (at) {
            is DoubleArray -> arrays[at] = at.size.toLong() * Double.SIZE_BYTES
            is IntArray -> arrays[at] = at.size.toLong() * Int.SIZE_BYTES
            is FloatArray -> arrays[at] = at.size.toLong() * Float.SIZE_BYTES
            else -> if (at.javaClass.name.startsWith("dittocad.")) held(at).forEach(pending::addLast)
        }
    }
    return arrays
}

/** What [at] holds in its fields, its own and those it inherits. */
private fun held(at: Any): List<Any> = generateSequence<Class<*>>(at.javaClass) { it.superclass }
    .flatMap { it.declaredFields.asSequence() }
    .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
    .mapNotNull { field ->
        field.isAccessible = true
        field.get(at)
    }
    .toList()
