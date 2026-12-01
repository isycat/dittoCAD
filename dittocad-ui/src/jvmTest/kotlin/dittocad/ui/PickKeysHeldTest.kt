package dittocad.ui

import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The edges and vertices a view can pick are named by the few faces each lies on, kept in one small array each, and
 * every edge bounding a face shares that face's one key: a hash set of names and two keys of their own for each of the
 * RC buggy's edges and vertices held tens of megabytes at rest (2026-11-30).
 */
class PickKeysHeldTest {
    private val pickables = Pickables(Session(SampleModel.document(), SampleModel.TITLE).view.shown)

    @Test
    fun anEdgeOrVertexHoldsItsFacesNamesInLessThanAHashSetDoes() {
        val keys = pickables.edges.map { it.key.faces } + pickables.vertices.keys.map { it.faces }
        assertTrue(keys.isNotEmpty(), "no edges")
        val held = bytesOf(keys)
        val asHashSets = bytesOf(keys.map { HashSet(it) })
        assertTrue(held * 2 < asHashSets, "${keys.size} edges and vertices name their faces in $held bytes, as hash sets $asHashSets")
    }

    @Test
    fun theEdgesOfAFaceShareItsKey() {
        val faces = pickables.edges.flatMap { it.faces } + pickables.vertices.values.flatten()
        val keys = IdentityHashMap<FaceKey, Unit>().apply { faces.forEach { put(it, Unit) } }.size
        assertEquals(faces.toSet().size, keys, "keys made for ${faces.toSet().size} faces")
    }

    @Test
    fun keysWithTheirFacesNamedAsArraysEqualThoseNamedAsSets() {
        pickables.edges.forEach { drawn ->
            val key = drawn.key
            assertEquals(EdgeKey(key.body, key.edge, HashSet(key.faces)), key)
            assertEquals(EdgeKey(key.body, key.edge, HashSet(key.faces)).hashCode(), key.hashCode())
        }
        pickables.vertices.keys.forEach { key ->
            assertEquals(VertexKey(key.body, key.vertex, HashSet(key.faces)), key)
            assertEquals(VertexKey(key.body, key.vertex, HashSet(key.faces)).hashCode(), key.hashCode())
        }
    }
}

/**
 * The bytes [root] holds through the sets, lists and arrays it reaches, as a JVM with compressed references lays them
 * out, the names they hold not counted: those the model holds whatever holds them.
 */
private fun bytesOf(root: Any): Long {
    val seen = IdentityHashMap<Any, Unit>()
    val waiting = ArrayDeque<Any>().apply { add(root) }
    var bytes = 0L
    while (waiting.isNotEmpty()) {
        val at = waiting.removeLast()
        if (seen.put(at, Unit) != null) continue
        bytes += when {
            at is dittocad.kernel.topology.FaceName -> 0
            at is HashSet<*> -> {
                at.forEach { it?.let(waiting::add) }
                // The set, its map, the map's table and an entry for each name.
                aligned(HEADER + REFERENCE) + aligned(HEADER + MAP_FIELDS * REFERENCE) +
                    aligned(ARRAY_HEADER + REFERENCE * tableOf(at.size)) + at.size * ENTRY
            }
            at is Collection<*> && at.javaClass.name.startsWith("java.") -> {
                at.forEach { it?.let(waiting::add) }
                aligned(HEADER + 2L * REFERENCE) + aligned(ARRAY_HEADER + REFERENCE.toLong() * at.size)
            }
            at is Array<*> -> {
                at.forEach { it?.let(waiting::add) }
                aligned(ARRAY_HEADER + REFERENCE.toLong() * at.size)
            }
            else -> fieldsOf(at, waiting::add)
        }
    }
    return bytes
}

private fun fieldsOf(at: Any, reach: (Any) -> Unit): Long {
    val fields = generateSequence<Class<*>>(at.javaClass) { it.superclass }.flatMap { it.declaredFields.asSequence() }
        .filter { !Modifier.isStatic(it.modifiers) }.toList()
    fields.filter { !it.type.isPrimitive }.forEach { field ->
        field.isAccessible = true
        field.get(at)?.let(reach)
    }
    return aligned(HEADER + fields.size.toLong() * REFERENCE)
}

private fun tableOf(size: Int): Int = generateSequence(TABLE) { it * 2 }.first { it * LOAD_NUMERATOR >= size * LOAD_DENOMINATOR }

private fun aligned(bytes: Long): Long = (bytes + ALIGN - 1) / ALIGN * ALIGN

private const val HEADER = 12L
private const val ARRAY_HEADER = 16L
private const val REFERENCE = 4
private const val ALIGN = 8L
private const val MAP_FIELDS = 6
private const val ENTRY = 32L
private const val TABLE = 16
private const val LOAD_NUMERATOR = 3
private const val LOAD_DENOMINATOR = 4
