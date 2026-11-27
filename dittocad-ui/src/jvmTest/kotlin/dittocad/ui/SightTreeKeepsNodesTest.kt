package dittocad.ui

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

    private companion object {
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
