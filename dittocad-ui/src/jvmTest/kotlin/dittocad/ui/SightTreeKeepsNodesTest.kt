package dittocad.ui

import dittocad.kernel.math.Vec3
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A sight tree keeps its nodes and not the corners of the boxes it was made from: a search reads only the nodes, and a
 * body's trees of its edges' pieces and its corners held them besides, tens of megabytes of the RC buggy at rest
 * (2026-11-27).
 */
class SightTreeKeepsNodesTest {
    @Test
    fun theTreeKeepsLessThanTheBoxesItWasMadeFrom() {
        val lows = DoubleArray(ITEMS * AXES) { it.toDouble() }
        val highs = DoubleArray(ITEMS * AXES) { it + 1.0 }
        val tree = SightTree(lows, highs)
        val held = arraysHeld(tree)
        assertTrue(held.keys.none { it === lows || it === highs }, "the corners given are kept")
        val bytes = held.values.sum()
        assertTrue(bytes < (lows.size + highs.size) * Double.SIZE_BYTES, "$bytes bytes kept for $ITEMS boxes")
    }

    @Test
    fun theTreeKeepsItsNodesBoxesInFloatsHoldingWhatTheyHold() {
        // Corners no float writes exactly: each node's box rounded outward, so the root still holds every box.
        val lows = DoubleArray(ITEMS * AXES) { it * THIRD }
        val highs = DoubleArray(ITEMS * AXES) { it * THIRD + 1.0 }
        val held = arraysHeld(SightTree(lows, highs)).keys
        assertTrue(held.none { it is DoubleArray }, "numbers kept in double precision")
        val boxes = held.filterIsInstance<FloatArray>()
        assertTrue(boxes.size == 2, "a node's least and most corners, ${boxes.size} arrays of floats")
        val (least, most) = boxes.sortedBy { it[0] }
        for (axis in 0 until AXES) {
            assertTrue(
                (0 until ITEMS).all {
                    least[axis] <= lows[it * AXES + axis] && most[axis] >= highs[it * AXES + axis]
                },
                "the root holds every box",
            )
        }
    }

    /**
     * A sight tree keeps each item's index in two bytes and no node's size: under 11 bytes an item, where four-byte
     * indices and every node's size took 13.2 (2026-12-03).
     */
    @Test
    fun theTreeKeepsUnderElevenBytesAnItem() {
        val points = (0 until ITEMS).map { Vec3(it.toDouble(), 0.0, 0.0) }
        val tree = SightTree.ofPoints(points)
        val bytes = arraysHeld(tree).values.sum()
        assertTrue(bytes < ELEVEN * ITEMS, "$bytes bytes kept for $ITEMS items")
    }

    private companion object {
        const val ELEVEN = 11
        const val THIRD = 1.0 / 3
        const val ITEMS = 1000
        const val AXES = 3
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
            is CharArray -> arrays[at] = at.size.toLong() * Char.SIZE_BYTES
            is ByteArray -> arrays[at] = at.size.toLong()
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
