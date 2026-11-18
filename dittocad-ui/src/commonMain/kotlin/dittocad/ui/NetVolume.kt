package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.model.document.Operation
import dittocad.viewport.Annotation
import kotlin.concurrent.Volatile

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
 * cuts, what the cuts' volumes take away, negative; null for a selection of anything else, and while it is first measured.
 */
internal fun Session.netVolume(selection: Selection = view.selection): NetVolume? {
    NetVolumeWork.times++
    val rows = selection.rows.filter(::standsForVolumes)
    if (rows.isEmpty()) return null
    val (cuts, rest) = rows.partition { row -> row is Selection.Feature && cutVolume(row) != null }
    val solids = rest.flatMap { view.bodiesOf(it) }.distinct().mapNotNull { evaluation.bodies[it] }
    val cutting = cuts.mapNotNull { cutVolume(it as Selection.Feature) }
    return when {
        solids.isNotEmpty() -> volumes.of(rows, solids)
        cutting.isNotEmpty() -> volumes.of(rows, cutting)?.let { it.copy(cubicMillimetres = -it.cubicMillimetres) }
        else -> null
    }
}

/** How many times a net volume was worked out, over the run: what a turning frame adds none to. */
internal object NetVolumeWork {
    var times = 0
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
 * Volumes measured [aside], off the window's thread (docs/threads.md: measuring grows with the part), and kept for the
 * bodies they were measured on: a body an evaluation gives back unchanged is the same object, so selecting it again,
 * or another selection with it, measures nothing anew; a changed body is a new object, measured once. While what is
 * selected is measured again, as on each step of a drag, it shows what it measured last; only the latest bodies asked
 * about are measured, those a drag went past are not. [measured] counts each body measured and each overlap found,
 * the work a test can count.
 */
class VolumeMeasures(private val aside: (() -> Measured, (Measured) -> Unit) -> Unit = { work, done -> done(work()) }) {
    // Read and written on the window's thread alone; the work aside is handed copies.
    private val single = HashMap<Body, Double>()
    private val joined = HashMap<List<Body>, Double?>()
    private val totals = mutableStateMapOf<List<Body>, NetVolume>()

    /** The bodies asked about last, and the rows they stand for with what was shown of them last. */
    private var asked: List<Body>? = null
    private var shown: Pair<List<Selection>, NetVolume>? = null

    // The latest bodies asked about: work for earlier ones still waiting aside is skipped.
    @Volatile
    private var latest = 0

    /** How many volumes were measured and overlaps found: work, never time. */
    var measured = 0
        private set

    /**
     * The space [bodies] take up together, each place once where they overlap, as [rows] select them: what was shown of
     * the same rows last while the bodies are being measured, and null where the rows had none yet.
     */
    fun of(rows: List<Selection>, bodies: List<Body>): NetVolume? {
        if (bodies !in totals && bodies != asked) measure(bodies)
        val total = totals[bodies] ?: return shown?.takeIf { it.first == rows }?.second
        shown = rows to total
        return total
    }

    private fun measure(bodies: List<Body>) {
        asked = bodies
        val ticket = ++latest
        val singles = HashMap(single)
        val joins = HashMap(joined)
        aside({ if (latest == ticket) measuring(bodies, singles, joins) else Measured.Skipped }) { done ->
            if (done !is Measured.Done) return@aside
            measured += done.count
            single.putAll(done.singles)
            joined.putAll(done.joined)
            prune(bodies.size)
            totals[bodies] = done.total
        }
    }

    // Kept to a few times the bodies asked about at once: older measures go with the evaluations that made them.
    private fun prune(asked: Int) {
        val most = KEPT * maxOf(asked, 1) + KEPT_LEAST
        if (single.size > most) single.clear()
        if (joined.size > most) joined.clear()
        if (totals.size > KEPT_LEAST) totals.clear()
    }

    /** What measuring aside came to: the total, what it measured anew and how many, or skipped for later bodies. */
    sealed interface Measured {
        class Done(val total: NetVolume, val singles: Map<Body, Double>, val joined: Map<List<Body>, Double?>, val count: Int) : Measured

        data object Skipped : Measured
    }

    private companion object {
        const val KEPT = 4
        const val KEPT_LEAST = 64
    }
}

/** The space [bodies] take up together, measuring only what [singles] and [joins] do not hold yet. */
private fun measuring(bodies: List<Body>, singles: Map<Body, Double>, joins: Map<List<Body>, Double?>): VolumeMeasures.Measured.Done {
    val newSingles = HashMap<Body, Double>()
    val newJoined = HashMap<List<Body>, Double?>()
    fun volumeOf(body: Body): Double = singles[body] ?: newSingles.getOrPut(body) { MassProperties.of(body).volume }

    // Overlapping volumes added together, their overlap counted once; null where they could not be.
    fun joinedOf(group: List<Body>): Double? = if (group in joins) {
        joins[group]
    } else {
        newJoined.getOrPut(group) {
            group.drop(1).fold<Body, Body?>(group.first()) { all, next ->
                all?.let { (Booleans.union(it, next) as? Outcome.Done)?.value }
            }?.let { MassProperties.of(it).volume }
        }
    }
    var atMost = false
    val total = overlapping(bodies).sumOf { group ->
        if (group.size == 1) {
            volumeOf(group.single())
        } else {
            joinedOf(group) ?: group.sumOf(::volumeOf).also { atMost = true }
        }
    }
    val net = NetVolume(total, atMost, bodies.map { it.bounds }.reduce(Aabb::union))
    return VolumeMeasures.Measured.Done(net, newSingles, newJoined, newSingles.size + newJoined.size)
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
