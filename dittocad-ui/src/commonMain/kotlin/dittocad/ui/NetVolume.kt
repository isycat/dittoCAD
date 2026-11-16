package dittocad.ui

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.Operation
import dittocad.viewport.Annotation

/**
 * How much space the volumes selected take up together: [cubicMillimetres], what they occupy, each place counted once
 * where they overlap; negative where all of them are cuts, what the cuts take away. [atMost] where volumes overlap and
 * their overlap could not be found: then it is the sum of their volumes, which their space is no more than.
 */
data class NetVolume(val cubicMillimetres: Double, val atMost: Boolean, val around: Aabb) {
    /** In words, as the model shows it: "Volume 1 200 mm³", "Volume ≤ 1 200 mm³", "Cuts −300 mm³". */
    fun text(): String {
        val size = Units.onModel.volume(kotlin.math.abs(cubicMillimetres))
        return when {
            cubicMillimetres < 0 -> "$CUTS −$size"
            atMost -> "$VOLUME ≤ $size"
            else -> "$VOLUME $size"
        }
    }
}

/**
 * The net volume of what is selected, where it is volumes: those it stands for that are there, else, where it is only
 * cuts, what the cuts' volumes take away, negative; null for a selection of anything else.
 */
internal fun Session.netVolume(selection: Selection = view.selection): NetVolume? {
    val rows = selection.rows.filter(::standsForVolumes)
    if (rows.isEmpty()) return null
    val (cuts, rest) = rows.partition { row -> row is Selection.Feature && cutVolume(row) != null }
    val solids = rest.flatMap { view.bodiesOf(it) }.distinct().mapNotNull { evaluation.bodies[it] }
    val cutting = cuts.mapNotNull { cutVolume(it as Selection.Feature) }
    return when {
        solids.isNotEmpty() -> volumes.of(solids)
        cutting.isNotEmpty() -> volumes.of(cutting).let { it.copy(cubicMillimetres = -it.cubicMillimetres) }
        else -> null
    }
}

/** Whether [row] stands for volumes: a volume, several, a feature or an element. */
private fun standsForVolumes(row: Selection) =
    row is Selection.Body || row is Selection.Bodies || row is Selection.Feature || row is Selection.Element

/** The volume a cut [feature] takes away with, where it is a cut that has one. */
private fun Session.cutVolume(feature: Selection.Feature): Body? =
    evaluation.tools[feature.id]?.takeIf { part.featureOrNull(feature.id)?.definition?.operation is Operation.Cut }

/** The net volume of what is selected, written over the middle of what it is, as other sizes on the model are. */
internal fun Session.netVolumeShown(): List<Annotation> =
    netVolume()?.let { listOf(Annotation.Note(it.around.center, it.text())) }.orEmpty()

/**
 * Volumes measured, kept for the bodies they were measured on: a body an evaluation gives back unchanged is the same
 * object, so selecting it again, or another selection with it, measures nothing anew; a changed body is a new object,
 * measured once. [measured] counts each body measured and each overlap found, the work a test can count.
 */
class VolumeMeasures {
    private val single = HashMap<Body, Double>()
    private val joined = HashMap<List<Body>, Double?>()

    /** How many volumes were measured and overlaps found: work, never time. */
    var measured = 0
        private set

    /** The space [bodies] take up together, each place once where they overlap. */
    fun of(bodies: List<Body>): NetVolume {
        prune(bodies.size)
        val groups = overlapping(bodies)
        var atMost = false
        val total = groups.sumOf { group ->
            if (group.size == 1) {
                volumeOf(group.single())
            } else {
                joinedOf(group) ?: group.sumOf(::volumeOf).also { atMost = true }
            }
        }
        return NetVolume(total, atMost, bodies.map { it.bounds }.reduce(Aabb::union))
    }

    private fun volumeOf(body: Body): Double = single.getOrPut(body) {
        measured++
        MassProperties.of(body).volume
    }

    // Overlapping volumes added together, their overlap counted once; null where they could not be.
    private fun joinedOf(group: List<Body>): Double? = joined.getOrPut(group) {
        measured++
        group.drop(1).fold<Body, Body?>(group.first()) { all, next ->
            all?.let { (Booleans.union(it, next) as? Outcome.Done)?.value }
        }?.let { MassProperties.of(it).volume }
    }

    // Kept to a few times the bodies asked about at once: older measures go with the evaluations that made them.
    private fun prune(asked: Int) {
        val most = KEPT * maxOf(asked, 1) + KEPT_LEAST
        if (single.size > most) single.clear()
        if (joined.size > most) joined.clear()
    }

    private companion object {
        const val KEPT = 4
        const val KEPT_LEAST = 64
    }
}

/**
 * [bodies] in groups whose boxes overlap with some room inside, one group for each set that reaches one another: a
 * volume alone, or pieces that only touch, as a cutting plane's, need no adding together.
 */
private fun overlapping(bodies: List<Body>): List<List<Body>> {
    val group = IntArray(bodies.size) { it }
    fun root(i: Int): Int = if (group[i] == i) i else root(group[i]).also { group[i] = it }
    val boxes = bodies.map { it.bounds }
    for (i in bodies.indices) {
        for (j in i + 1 until bodies.size) {
            if (inside(boxes[i], boxes[j])) group[root(j)] = root(i)
        }
    }
    return bodies.indices.groupBy(::root).values.map { members -> members.map(bodies::get) }
}

/** Whether boxes [a] and [b] share some room, more than a face where they touch. */
private fun inside(a: Aabb, b: Aabb): Boolean {
    if (!a.overlaps(b)) return false
    val shared = a.intersection(b)
    val least = Tolerance.DEFAULT.linear
    return shared.max.x - shared.min.x > least && shared.max.y - shared.min.y > least && shared.max.z - shared.min.z > least
}

private const val VOLUME = "Volume"
private const val CUTS = "Cuts"
