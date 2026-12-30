package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.exchange.step.sha256
import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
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
internal fun meetingGroups(part: Part): List<List<Feature>> = part.blendPlaces.mapNotNull { part.features[it].takeIf(::joinable) }
    .takeIf { it.size >= 2 }?.let(::reachingGroups).orEmpty()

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

/** [rows] in groups of one element whose picks reach a face in common, or through others that do; a whole volume's or face's any. */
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
    // A row blending whole volumes or faces may reach every face of its element.
    rows.forEachIndexed { index, row -> whole[row.element]?.let { join(index, it) } }
    return rows.indices.groupBy(::root).values.filter { it.size > 1 }.map { group -> group.map(rows::get) }
}

/**
 * The names of the faces this blend's picks lie on; null where it blends whole volumes, which reach every face, or whole
 * faces, whose edges lie on faces it does not name.
 */
private fun BlendFeature.facesNamed(): Set<String>? = if (bodies.isNotEmpty() || faces.isNotEmpty()) {
    null
} else {
    (edges + chains.flatMap { it.edges }).flatMapTo(LinkedHashSet()) { listOf(it.first.value, it.second.value) } +
        chains.map { it.along.value }
}

/**
 * Those of [rows], each with its edges, that meet a row of another radius in a corner of three fillets. No ball fits all
 * three there, so they are made in the order they stand in, each on what those before it left.
 */
internal fun madeInTurn(rows: List<Pair<Feature, List<Edge>>>, radiusOf: (Feature) -> Double): Set<Feature> =
    rows.filter { (row, _) -> radiusOf(row) != 0.0 }
        .flatMap { (row, edges) -> edges.flatMap { edge -> listOf(edge.startVertex, edge.endVertex).map { it to (edge to row) } } }
        .groupBy({ it.first }, { it.second }).values
        .filter { met -> met.distinctBy { it.first }.size > 2 && met.distinctBy { radiusOf(it.second) }.size > 1 }
        .flatMapTo(LinkedHashSet()) { met -> met.map { it.second } }

/**
 * [edges] of [body], which blend row [row] names, with those that run between two of them on a face they share where a
 * fillet rounded the corner they met at: the blend runs on round it, as one of that whole face does. A corner a chamfer
 * cut leaves an edge of its own there, no run of theirs. A row that names a face the fillet made was picked round it,
 * and is left as picked.
 */
internal fun Part.withRoundsBetween(body: Body, row: Feature, edges: List<Edge>, tolerance: Tolerance): List<Edge> {
    if (edges.size < 2 || (row.definition as BlendFeature).tangentFromOldFile) return edges
    val named = edges.toSet()
    val between = named.flatMap(body::facesOn).distinct().flatMap { face ->
        val (own, others) = face.edges.partition { it in named }
        val reached = own.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        others.filter { it.startVertex in reached && it.endVertex in reached }
            .filter { edge -> body.facesOn(edge).any { it !== face && isOfAFilletBefore(it, row) } }
    }
    return if (between.isEmpty()) edges else edges + Blends.sharp(body, between.distinct(), tolerance)
}

private fun Part.isOfAFilletBefore(face: Face, row: Feature): Boolean {
    val maker = FeatureId(face.name.value.substringBefore('['))
    val shape = (featureOrNull(maker)?.definition as? BlendFeature)?.shape
    return maker != row.id && shape == BlendShape.FILLET && maker !in row.buildsOn()
}
