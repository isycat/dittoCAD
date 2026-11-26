package dittocad.model.evaluation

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
 * corner share a face there, so only these can meet; worked out once for the part, by the faces the picks name.
 */
internal fun meetingRows(part: Part): Map<FeatureId, List<Feature>> {
    val rows = part.features.filter(::joinable)
    if (rows.size < 2) return emptyMap()
    val built = rows.associate { it.id to it.buildsOn() }
    return reachingGroups(rows).flatMap { group ->
        group.map { row ->
            row.id to group.filter { other -> other !== row && other.id !in built.getValue(row.id) && row.id !in built.getValue(other.id) }
        }
    }.toMap().filterValues { it.isNotEmpty() }
}

/** [rows] in groups of one element whose picks reach a face in common, or through others that do; a whole volume's every face. */
private fun reachingGroups(rows: List<Feature>): List<List<Feature>> {
    val parent = IntArray(rows.size) { it }
    fun root(i: Int): Int = if (parent[i] == i) i else root(parent[i]).also { parent[i] = it }
    fun join(a: Int, b: Int) {
        parent[root(a)] = root(b)
    }
    val first = HashMap<Pair<ElementId?, String>, Int>()
    val whole = HashMap<ElementId?, Int>()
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
    (edges + chains.flatMap { it.edges }).flatMapTo(HashSet()) { listOf(it.first.value, it.second.value) } +
        faces.map { it.value } + chains.map { it.along.value }
}
