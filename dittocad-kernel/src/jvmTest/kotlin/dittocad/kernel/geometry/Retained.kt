package dittocad.kernel.geometry

import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * About how many bytes [from] holds, by everything it reaches but [apart]: each object's header and fields, eight bytes
 * apart, as a JVM with compressed references lays them; a list, map or boxed number of the JDK's, whose fields are
 * closed to reflection, by what it lays out for what it holds. Counted, the same every run, and never measured off a heap.
 */
internal fun retainedBytes(from: Any, apart: Collection<Any> = emptyList()): Long {
    val seen = IdentityHashMap<Any, Unit>()
    apart.forEach { seen[it] = Unit }
    val waiting = ArrayDeque<Any>().apply { add(from) }
    var bytes = 0L
    while (waiting.isNotEmpty()) {
        val next = waiting.removeLast()
        if (seen.put(next, Unit) != null) continue
        bytes += shallow(next) { waiting.add(it) }
    }
    return bytes
}

/** How many objects of the class named [named] [from] reaches, as [retainedBytes] reaches them. */
internal fun retainedOf(from: Any, named: String): Int = retainedAll(from, named).size

/** The objects of the class named [named] [from] reaches, as [retainedBytes] reaches them. */
internal fun retainedAll(from: Any, named: String): List<Any> {
    val seen = IdentityHashMap<Any, Unit>()
    val waiting = ArrayDeque<Any>().apply { add(from) }
    val found = mutableListOf<Any>()
    while (waiting.isNotEmpty()) {
        val next = waiting.removeLast()
        if (seen.put(next, Unit) != null) continue
        if (next.javaClass.simpleName == named) found.add(next)
        shallow(next) { waiting.add(it) }
    }
    return found
}

private fun aligned(bytes: Long): Long = (bytes + ALIGN - 1) / ALIGN * ALIGN

private fun shallow(of: Any, reach: (Any) -> Unit): Long {
    val type = of.javaClass
    return when {
        type.isArray -> arrayBytes(of, reach)
        of is Number || of is Boolean || of is Char -> BOXED
        of is Map<*, *> -> {
            of.forEach { (key, value) ->
                key?.let(reach)
                value?.let(reach)
            }
            aligned(HEADER + 5L * REFERENCE) + of.size * ENTRY + aligned(ARRAY_HEADER + REFERENCE * tableOf(of.size))
        }
        of is Collection<*> && type.name.startsWith("java.") -> {
            of.forEach { it?.let(reach) }
            aligned(HEADER + 2L * REFERENCE) + aligned(ARRAY_HEADER + REFERENCE.toLong() * of.size)
        }
        of is AtomicReference<*> -> {
            of.get()?.let(reach)
            aligned(HEADER + REFERENCE.toLong())
        }
        type.name.startsWith("java.") -> aligned(HEADER.toLong())
        else -> fieldsBytes(of, type, reach)
    }
}

private fun arrayBytes(of: Any, reach: (Any) -> Unit): Long = when (of) {
    is DoubleArray -> aligned(ARRAY_HEADER + 8L * of.size)
    is LongArray -> aligned(ARRAY_HEADER + 8L * of.size)
    is IntArray -> aligned(ARRAY_HEADER + 4L * of.size)
    is FloatArray -> aligned(ARRAY_HEADER + 4L * of.size)
    is ShortArray -> aligned(ARRAY_HEADER + 2L * of.size)
    is CharArray -> aligned(ARRAY_HEADER + 2L * of.size)
    is ByteArray -> aligned(ARRAY_HEADER + of.size.toLong())
    is BooleanArray -> aligned(ARRAY_HEADER + of.size.toLong())
    else -> (of as Array<*>).let { all ->
        all.forEach { it?.let(reach) }
        aligned(ARRAY_HEADER + REFERENCE.toLong() * all.size)
    }
}

private fun fieldsBytes(of: Any, type: Class<*>, reach: (Any) -> Unit): Long {
    var size = HEADER.toLong()
    var at: Class<*>? = type
    while (at != null && !at.name.startsWith("java.")) {
        at.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.forEach { field ->
            size += when (field.type) {
                Double::class.javaPrimitiveType, Long::class.javaPrimitiveType -> 8
                Int::class.javaPrimitiveType, Float::class.javaPrimitiveType -> 4
                Short::class.javaPrimitiveType, Char::class.javaPrimitiveType -> 2
                Byte::class.javaPrimitiveType, Boolean::class.javaPrimitiveType -> 1
                else -> {
                    field.isAccessible = true
                    field.get(of)?.let(reach)
                    REFERENCE
                }
            }
        }
        at = at.superclass
    }
    return aligned(size)
}

private fun tableOf(entries: Int): Int = Integer.highestOneBit(maxOf(1, entries * 4 / 3)) * 2

private const val ALIGN = 8L
private const val HEADER = 12
private const val ARRAY_HEADER = 16L
private const val REFERENCE = 4
private const val BOXED = 16L
private const val ENTRY = 40L
