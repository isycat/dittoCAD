package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import kotlin.concurrent.Volatile

/**
 * The blend [rows] of a part, in its order, found by the two faces an edge of them names: one read once for an evaluation
 * tells each row those it shares a blend with, and none goes through the edges of every other.
 */
internal class SizedRows(private val rows: List<SizedRow>) : AbstractList<SizedRow>() {
    override val size: Int get() = rows.size

    override fun get(index: Int): SizedRow = rows[index]

    private val places: Map<Pair<String, String>, Set<Int>> by lazy {
        val found = LinkedHashMap<Pair<String, String>, MutableSet<Int>>()
        rows.forEachIndexed { at, row ->
            row.definition.edgesNamed.forEach { found.getOrPut(between(it.first.value, it.second.value)) { LinkedHashSet() } += at }
        }
        found
    }

    private val shapes: Map<BlendShape, SizedRows> by lazy {
        rows.groupBy { it.definition.shape }.mapValues { (_, alike) -> SizedRows(alike) }
    }

    private val scopes: Map<String, SizedRows> by lazy {
        val named = rows.flatMapTo(LinkedHashSet()) { row -> row.definition.edgesNamed.mapNotNull { scopeOf(it.first.value) } }
        named.associateWith(::scoped)
    }

    /** Those of [shape]. */
    fun of(shape: BlendShape): SizedRows = shapes[shape] ?: NONE

    /** All of them, each with only its edges on the solid under [scope], named as the solid names its faces. */
    fun under(scope: String): SizedRows = scopes[scope] ?: scoped(scope)

    /** Those with an edge between the faces of any of [pairs]. */
    fun naming(pairs: List<Pair<FaceName, FaceName>>): List<SizedRow> =
        pairs.flatMapTo(LinkedHashSet()) { (a, b) -> places[between(a.value, b.value)].orEmpty() }.sorted().map(rows::get)
            .also { SizedRowsWork.found += it.size }

    private fun scoped(scope: String) = SizedRows(rows.map { it.copy(definition = it.definition.unscoped(scope)) })

    private fun between(a: String, b: String) = if (a <= b) a to b else b to a

    companion object {
        val NONE = SizedRows(emptyList())
    }
}

/** The rows [SizedRows.naming] found for others, for tests that count what an edit goes through and never time it. */
internal object SizedRowsWork {
    @Volatile
    var found = 0L
}

/** This row with only its edges on the solid under [scope], named as the solid names its faces. */
internal fun BlendFeature.unscoped(scope: String): BlendFeature {
    val own = edgesNamed.filter { it.first.value.startsWith(scope) && it.second.value.startsWith(scope) }
    return copy(edges = own.map { it.unscopedBy(scope) }, chains = emptyList())
}
