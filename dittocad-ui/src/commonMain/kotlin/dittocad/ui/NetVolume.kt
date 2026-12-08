package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Operation
import dittocad.numbers.Notation
import kotlin.concurrent.Volatile

/**
 * How much space the volumes selected take up together: [cubicMillimetres], what they occupy, each place counted once
 * where they overlap; negative where all of them are cuts, what the cuts take away. [atMost] where volumes overlap and
 * their overlap could not be found: then it is the sum of their volumes, which their space is no more than.
 */
data class NetVolume(val cubicMillimetres: Double, val atMost: Boolean, val around: Aabb, val cuts: Boolean = false) {
    /** In words: "Volume 1 200 mm³", "Volume ≤ 1 200 mm³", "Cuts −300 mm³", "Cuts nothing". */
    fun text(): String = reading(Units.onModel).let { (label, value) -> "$label $value" }

    /** What it is called and its value, in [notation], as the inspector reads it: "Volume" "1 200 mm³", "Cuts" "nothing". */
    fun reading(notation: Notation): Pair<String, String> {
        val size = notation.volume(kotlin.math.abs(cubicMillimetres))
        return when {
            cuts && kotlin.math.abs(cubicMillimetres) <= NOTHING -> CUTS to "nothing"
            cuts -> CUTS to "−$size"
            atMost -> VOLUME to "≤ $size"
            else -> VOLUME to size
        }
    }
}

/**
 * The net volume of what is selected, where it is volumes: those it stands for that are there, else, where it is only
 * cuts, what the cuts take away from the volumes they cut where those stand, negative; null for a selection of anything
 * else, and while it is first measured.
 */
internal fun Session.netVolume(selection: Selection = view.selection): NetVolume? {
    NetVolumeWork.times++
    val rows = selection.rows.filter(::standsForVolumes)
    if (rows.isEmpty()) return null
    val (cuts, rest) = rows.partition { row -> row is Selection.Feature && cutOf(row) != null }
    // A volume measures the same where its solid stands as where it is placed.
    val solids = rest.flatMap { view.bodiesOf(it) }.distinct().mapNotNull { evaluation.bodies[it]?.solid }
    val cutting = cuts.mapNotNull { cutOf(it as Selection.Feature) }
    // While a drag goes on, what was measured last is shown, and what it comes to is measured once it ends: each step
    // measured the volume edited anew, a step's worth of work aside, however long the drag.
    val now = !gesturing
    return when {
        solids.isNotEmpty() -> volumes.of(rows, solids, now)
        cutting.isNotEmpty() -> volumes.taken(rows, cutting.flatMap { it.first }, cutting.flatMap { it.second }, now)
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

/**
 * What a cut [feature] cuts: the volumes it changed as they stood before it, and as it left them; null where it is not
 * a cut, or made nothing.
 */
private fun Session.cutOf(feature: Selection.Feature): Pair<List<Body>, List<Body>>? {
    if (part.featureOrNull(feature.id)?.definition?.operation !is Operation.Cut) return null
    val after = evaluation.featureBodies[feature.id] ?: return null
    val earlier = evaluation.order.takeWhile { it != feature.id }.asReversed()
    val before = after.keys.mapNotNull { body -> earlier.firstNotNullOfOrNull { evaluation.featureBodies[it]?.get(body)?.solid } }
    return before to after.values.map { it.solid }
}

/**
 * Volumes measured [aside], off the window's thread (docs/threads.md: measuring grows with the part), and kept for the
 * bodies they were measured on: a body an evaluation gives back unchanged is the same object, so selecting it again,
 * or another selection with it, measures nothing anew; a changed body is a new object, measured once. While what is
 * selected is measured again, as on each step of a drag, it shows what it measured last; only the latest bodies asked
 * about are measured, those a drag went past are not. [measured] counts each body measured and each overlap found,
 * the work a test can count.
 */
class VolumeMeasures(private val aside: (() -> Measured, (Measured) -> Unit) -> Unit = { work, done -> done(work()) }) {
    // Read and replaced on the window's thread alone, never changed: the work aside is handed them as they stand, so a
    // step of a drag copies nothing (the RC buggy's, a megabyte a step on the window's thread, 2026-11-19).
    private var single: Map<Body, Double> = emptyMap()
    private var joined: Map<List<Body>, Double?> = emptyMap()
    private val totals = mutableStateMapOf<Asked, NetVolume>()

    /** The bodies asked about last, and the rows they stand for with what was shown of them last. */
    private var asked: Asked? = null
    private var shown: Pair<List<Selection>, NetVolume>? = null

    // The latest bodies asked about: work for earlier ones still waiting aside is skipped.
    @Volatile
    private var latest = 0

    /** How many volumes were measured and overlaps found: work, never time. */
    var measured = 0
        private set

    /**
     * The space [bodies] take up together, each place once where they overlap, as [rows] select them: what was shown of
     * the same rows last while the bodies are being measured, or, unless [now], until they are asked about again; null
     * where the rows had none yet.
     */
    fun of(rows: List<Selection>, bodies: List<Body>, now: Boolean = true): NetVolume? = shownOf(rows, Asked(bodies, null), now)

    /**
     * What cuts take away, negative, as [rows] select them: the space the volumes they cut took up [before] them less
     * what they take up [after]; what was shown of the same rows last while it is measured, or, unless [now], until it is
     * asked about again.
     */
    fun taken(rows: List<Selection>, before: List<Body>, after: List<Body>, now: Boolean = true): NetVolume? =
        shownOf(rows, Asked(before + after, before.size), now)

    private fun shownOf(rows: List<Selection>, question: Asked, now: Boolean): NetVolume? {
        if (now && question !in totals && question != asked) measure(question)
        val total = totals[question] ?: return shown?.takeIf { it.first == rows }?.second
        shown = rows to total
        return total
    }

    private fun measure(question: Asked) {
        asked = question
        val ticket = ++latest
        val singles = single
        val joins = joined
        aside({ if (latest == ticket) measuring(question, singles, joins) else Measured.Skipped }) { done ->
            if (done !is Measured.Done) return@aside
            measured += done.count
            single = kept(single, done.singles, question.bodies.size)
            joined = kept(joined, done.joined, question.bodies.size)
            if (totals.size > KEPT_LEAST) totals.clear()
            totals[question] = done.total
        }
    }

    /** Bodies asked about: the space they take up, or, where the first [before] of them are what cuts cut, what they took away. */
    data class Asked(val bodies: List<Body>, val before: Int?)

    // [was] with [new], kept to a few times the [asked] bodies asked about at once: older measures go with the
    // evaluations that made them.
    private fun <K, V> kept(was: Map<K, V>, new: Map<K, V>, asked: Int): Map<K, V> = when {
        new.isEmpty() -> was
        was.size + new.size > KEPT * maxOf(asked, 1) + KEPT_LEAST -> new
        else -> was + new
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

/** What [question] asks of its bodies, measuring only what [singles] and [joins] do not hold yet. */
private fun measuring(
    question: VolumeMeasures.Asked,
    singles: Map<Body, Double>,
    joins: Map<List<Body>, Double?>,
): VolumeMeasures.Measured.Done {
    val bodies = question.bodies
    val newSingles = HashMap<Body, Double>()
    val newJoined = HashMap<List<Body>, Double?>()
    fun volumeOf(body: Body): Double = singles[body] ?: newSingles.getOrPut(body) { MassProperties.of(body).volume }
    question.before?.let { before ->
        // A volume a cut changes is one body before it and one after: what it took is the difference.
        val taken = bodies.take(before).sumOf(::volumeOf) - bodies.drop(before).sumOf(::volumeOf)
        val around = bodies.map { it.bounds }.reduceOrNull(Aabb::union) ?: Aabb(Vec3.ZERO, Vec3.ZERO)
        return VolumeMeasures.Measured.Done(NetVolume(-taken, false, around, cuts = true), newSingles, newJoined, newSingles.size)
    }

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
    return shared.maxX - shared.minX > least && shared.maxY - shared.minY > least && shared.maxZ - shared.minZ > least
}

private val VOLUME: String get() = Language.spoken.volume()
private val CUTS: String get() = Language.spoken.cuts()

// Less than this taken is nothing taken: a cutter that meets nothing.
private const val NOTHING = 1e-6
