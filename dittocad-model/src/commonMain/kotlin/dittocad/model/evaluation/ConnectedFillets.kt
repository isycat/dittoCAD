package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.exchange.step.sha256
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * Whether [row] may be made together with fillets it meets: a fillet of one size throughout, applied, and no linked copy.
 * One an older file saved with the tangent switch runs on round the faces earlier rows made, so it is made after them.
 */
internal fun joinable(row: Feature): Boolean =
    (row.definition as? BlendFeature)?.let { it.shape == BlendShape.FILLET && it.forks.isEmpty() && !it.tangentFromOldFile } == true &&
        !row.suppressed && row.link == null

/**
 * For each fillet row of [part] that may be made with others ([joinable]), those it may meet: rows of its element whose
 * picks reach a face its own do, or through others that do, neither row built on the other. Fillets that meet at a
 * corner share a face there, so only these can meet. The groups are worked out once for the part, by the faces the
 * picks name, and the rows a row meets only when it is asked for: an edit asks for few of them.
 */
internal class MeetingRows(part: Part) {
    private val together: List<List<Feature>> = meetingGroups(part)
    private val groups: Map<FeatureId, List<Feature>> = together.flatMap { group -> group.map { it.id to group } }.toMap()
    private val rows: Map<FeatureId, Feature> = together.flatten().associateBy(Feature::id)
    private val built = LinkedHashMap<FeatureId, Set<FeatureId>>()

    /** The rows [row] may meet. */
    fun of(row: FeatureId): List<Feature> = groups[row].orEmpty().filter { meet(row, it) }

    /** Whether [row] may meet any. */
    operator fun contains(row: FeatureId): Boolean = groups[row].orEmpty().any { meet(row, it) }

    private fun meet(row: FeatureId, other: Feature): Boolean = other.id != row && other.id !in builtBy(row) && row !in builtBy(other.id)

    private fun builtBy(row: FeatureId): Set<FeatureId> = built.getOrPut(row) { rows.getValue(row).buildsOn() }
}

/**
 * The fillet rows of [part] that may be made with others ([joinable]) in the groups that may meet ([MeetingRows]): each
 * row's meeting rows are worked out of its group alone, so what its group holds decides them.
 */
internal fun meetingGroups(part: Part): List<List<Feature>> =
    part.features.filter(::joinable).takeIf { it.size >= 2 }?.let(::reachingGroups).orEmpty()

/**
 * For each fillet row of [part] that meets others, its group's rows written out, their edges, sizes and the values of
 * [parameters] they read ([reads]), as one digest: the rows it meets are worked out of its group alone, so the digest
 * decides them. Written out whole in each row's key, a part of a hundred meeting fillets kept every row's definition in
 * every other's key, 5 MB of keys for one part of the RC buggy's front suspension (2026-12-02).
 */
internal fun joinedOf(part: Part, parameters: Map<String, Quantity>, reads: (Feature) -> Set<String>): Map<FeatureId, String> =
    meetingGroups(part).flatMap { group ->
        val written = group.joinToString("\n") { row ->
            (listOf(row.id, row.definition) + reads(row).filter { it in parameters }.sorted().map { "$it=${parameters.getValue(it).key}" })
                .toString()
        }
        val digest = "rows met " + sha256(written.encodeToByteArray())
        group.map { it.id to digest }
    }.toMap()

/** [rows] in groups of one element whose picks reach a face in common, or through others that do; a whole volume's every face. */
private fun reachingGroups(rows: List<Feature>): List<List<Feature>> {
    val parent = IntArray(rows.size) { it }
    fun root(i: Int): Int = if (parent[i] == i) i else root(parent[i]).also { parent[i] = it }
    fun join(a: Int, b: Int) {
        parent[root(a)] = root(b)
    }
    val first = LinkedHashMap<Pair<ElementId?, String>, Int>()
    val whole = LinkedHashMap<ElementId?, Int>()
    rows.forEachIndexed { index, row ->
        val names = (row.definition as BlendFeature).facesNamed()
        if (names == null) whole.getOrPut(row.element) { index }.let { join(index, it) }
        names.orEmpty().forEach { name -> join(index, first.getOrPut(row.element to name) { index }) }
    }
    // A row blending whole volumes reaches every face of its element.
    rows.forEachIndexed { index, row -> whole[row.element]?.let { join(index, it) } }
    return rows.indices.groupBy(::root).values.filter { it.size > 1 }.map { group -> group.map(rows::get) }
}

/** The names of the faces this blend's picks lie on; null where it blends whole volumes, which reach every face. */
private fun BlendFeature.facesNamed(): Set<String>? = if (bodies.isNotEmpty()) {
    null
} else {
    (edges + chains.flatMap { it.edges }).flatMapTo(LinkedHashSet()) { listOf(it.first.value, it.second.value) } +
        faces.map { it.value } + chains.map { it.along.value }
}
