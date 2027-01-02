package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2

/**
 * A drawing [cut] where its curves cross, and the [regions] it then bounds, as [Regions.cut] and [Regions.of] give them;
 * with [problems], each place where a part of it bounds nothing one could name, whose faces alone the regions lack.
 */
class Found(val cut: Cut, val regions: Outcome<List<Region>>, val problems: List<Failure> = emptyList())

/**
 * [Regions.cut] and then [Regions.of] at once, part by part: a drawing's curves fall into parts whose boxes come nowhere
 * near another part's, which cannot cross another, so each is cut and its loops found alone; which loop lies inside
 * which is then found for the whole drawing.
 * With [memory], a part found the last time, every corner and curve of it where it was, is kept and not found again: a
 * drag step that moves one shape of a large sketch finds that shape's part alone (performance). The corners where
 * curves cross are added after [corners], part by part; the regions come part by part. Where two curves still meet
 * after the cut, or a loop goes round no area, only the faces there are left out; the drawing fails only where that
 * leaves no region at all.
 */
fun Regions.found(corners: List<Vec2>, curves: List<Drawn>, frame: Frame, memory: RegionMemory? = null): Found {
    val whole = Cut(corners, curves, curves.indices.toList(), emptyList())
    outcomeOf { requireFinite(corners, curves, frame) }.let { if (it is Outcome.Failed) return Found(whole, it) }
    val pieces = curves.map { pieceOfDrawn(it, corners) }
    val margin = (pieces.maxOfOrNull(::extent) ?: return Found(whole, of(corners, curves, frame, memory))) * SIZE_MARGIN
    val drawing = DrawingParts(corners, curves, pieces.map(::boxOf), margin)
    val last = memory?.seen.orEmpty()
    val seen = drawing.parts().map { part -> drawing.cutOf(part, memory, last[part.first()]) }
    memory?.seen = seen.associateByTo(LinkedHashMap()) { it.cut.curves.first() }
    val cuts = seen.map { it.cut }
    val cut = joined(corners, cuts)
    // Whether two pieces still meet is asked within the size of all the pieces cut, as for the drawing whole.
    val size = cuts.maxOf { it.found.size }
    val found = cuts.map { part ->
        memory?.loops?.of(GroupLoopsKey(part.found, size)) { loopsOf(part.found.cut, frame, memory, size) }
            ?: loopsOf(part.found.cut, frame, null, size)
    }
    val problems = found.flatMap { it.problems }
    // A part may lie inside another's loop without coming near its curves: which lies inside which is found whole.
    val regions = nested(found.flatMap { it.drawings.orNull().orEmpty() } + found.flatMap { it.circles })
    return Found(
        cut,
        when {
            // With no closed loop and no circle anywhere, the drawing is open: found whole, it fails at a free end.
            problems.isEmpty() && found.all { it.open } -> of(cut.corners, cut.curves, frame, memory)
            regions.isEmpty() && problems.isNotEmpty() -> Outcome.Failed(problems.first())
            else -> Outcome.Done(regions)
        },
        problems,
    )
}

/** A drawing of [curves] between [corners], each curve's box in [boxes], cut within [margin]: to be found part by part. */
private class DrawingParts(val corners: List<Vec2>, val curves: List<Drawn>, val boxes: List<PieceBox>, val margin: Double) {
    private val ends = curves.map(::endsOfDrawn)

    // The corners no curve ends at, a point of the drawing held nowhere, by where they lie along x: a crossing within a
    // hair of one is made that corner, as cutting the drawing whole does.
    private val loose = BooleanArray(corners.size).let { used ->
        ends.forEach { corner -> corner.forEach { used[it] = true } }
        corners.indices.filterNot { used[it] }.sortedBy { corners[it].x }
    }
    private val looseX = loose.map { corners[it].x }

    /** Its parts, by the places of their curves in order: those whose boxes meet within the margin, however linked. */
    fun parts(): List<List<Int>> {
        val up = IntArray(boxes.size) { it }
        fun root(at: Int): Int {
            var node = at
            while (up[node] != node) node = up[node].also { up[node] = up[up[node]] }
            return node
        }
        meetingPairs(boxes, margin, ordered = false).forEach { (i, j) ->
            val (a, b) = root(i) to root(j)
            if (a != b) up[maxOf(a, b)] = minOf(a, b)
        }
        return boxes.indices.groupBy(::root).values.toList()
    }

    /** The loose corners within the box from [low] to [high]. */
    private fun looseWithin(low: Vec2, high: Vec2): List<Int> {
        val first = looseX.binarySearch(low.x).let { if (it < 0) -it - 1 else it }
        val start = generateSequence(first) { (it - 1).takeIf { at -> at >= 0 && looseX[at] >= low.x } }.last()
        return (start until loose.size).asSequence().takeWhile { looseX[it] <= high.x }.map { loose[it] }
            .filter { corners[it].y in low.y..high.y }.toList()
    }

    /** [part], its curves by their places, cut where they cross, kept in [memory] while all it is cut from is as it was. */
    fun cutOf(part: List<Int>, memory: RegionMemory?, last: SeenPart?): SeenPart {
        val low = Vec2(part.minOf { boxes[it].low.x } - margin, part.minOf { boxes[it].low.y } - margin)
        val high = Vec2(part.maxOf { boxes[it].high.x } + margin, part.maxOf { boxes[it].high.y } + margin)
        val loose = looseWithin(low, high)
        if (memory != null && last != null && unchanged(part, loose, last)) return last.also { memory.cuts.keep(it.key, it.cut.found) }
        memory?.let { it.groupsKeyed++ }
        val own = (part.flatMapTo(LinkedHashSet()) { ends[it] } + loose).sorted()
        val local = own.withIndex().associate { (index, corner) -> corner to index }
        val key = GroupKey(own.map(corners::get), part.map { renumbered(curves[it], local::getValue) }, margin)
        return SeenPart(
            key,
            GroupCut(
                memory?.cuts?.of(key) {
                    cutOf(key, memory)
                } ?: cutOf(key, null),
                own,
                part,
            ),
            part.map(curves::get),
            loose,
        )
    }

    // Whether [part] holds the very curves [last] did, between corners where they were, with the same loose corners near.
    private fun unchanged(part: List<Int>, loose: List<Int>, last: SeenPart): Boolean =
        last.key.margin == margin && last.cut.curves == part && last.loose == loose &&
            part.indices.all { curves[part[it]] == last.drawn[it] } &&
            last.cut.corners.indices.all { corners[last.cut.corners[it]] == last.key.corners[it] }

    private fun cutOf(key: GroupKey, memory: RegionMemory?): GroupCutFound {
        val cut = cutWithin(key.corners, key.curves, memory, key.margin)
        return GroupCutFound(cut, cut.curves.maxOf { extent(pieceOfDrawn(it, cut.corners)) })
    }
}

/**
 * What a part of a drawing is cut from: its corners where they lie, its curves between them, and the margin it is cut
 * within. Its hash is taken once: a drag step looks up every part of a large drawing by it.
 */
internal class GroupKey(val corners: List<Vec2>, val curves: List<Drawn>, val margin: Double) {
    private val hash = (corners.hashCode() * HASH_STEP + curves.hashCode()) * HASH_STEP + margin.hashCode()

    override fun hashCode() = hash

    override fun equals(other: Any?) =
        other is GroupKey && hash == other.hash && margin == other.margin && corners == other.corners && curves == other.curves
}

/** A part of a drawing cut where its curves cross, in its own corners and curves, and how far its cut pieces reach. */
internal class GroupCutFound(val cut: Cut, val size: Double)

/** A part's loops, looked for within [size], the size of all the drawing's pieces cut: by its cut, the very one kept. */
internal data class GroupLoopsKey(val cut: GroupCutFound, val size: Double)

/** A part as last cut: what it was cut from, its [cut], the drawing's curves it held as they were drawn, and its loose corners near. */
internal class SeenPart(val key: GroupKey, val cut: GroupCut, val drawn: List<Drawn>, val loose: List<Int>)

/** A part cut, [found], with the drawing's corner each of its own first corners is, and the drawing's curve each of its curves is. */
internal class GroupCut(val found: GroupCutFound, val corners: List<Int>, val curves: List<Int>)

/** [curve] with each corner it runs between renumbered by [to]. */
private fun renumbered(curve: Drawn, to: (Int) -> Int): Drawn = when (curve) {
    is Drawn.Line -> Drawn.Line(to(curve.from), to(curve.to))
    is Drawn.Arc -> curve.copy(from = to(curve.from), to = to(curve.to))
    is Drawn.Curve -> curve.copy(from = to(curve.from), to = to(curve.to))
    is Drawn.Circle -> curve
}

/**
 * The cut of the whole drawing, of [corners], from its [parts]' cuts: each part's new corners after
 * the drawing's own, part by part, and its curves and crossings named by the drawing's corners and curves.
 */
private fun joined(corners: List<Vec2>, parts: List<GroupCut>): Cut {
    val all = corners.toMutableList()
    val pieces = ArrayList<Drawn>()
    val from = ArrayList<Int>()
    val crossings = ArrayList<Pair<Int, Int>>()
    parts.forEach { part ->
        val cut = part.found.cut
        val own = part.corners.size
        val base = all.size
        all += cut.corners.drop(own)
        val global = { local: Int -> if (local < own) part.corners[local] else base + local - own }
        cut.curves.forEachIndexed { k, curve ->
            pieces += renumbered(curve, global)
            from += part.curves[cut.from[k]]
        }
        cut.crossings.forEach { (i, j) -> crossings += part.curves[i] to part.curves[j] }
    }
    return Cut(all, pieces, from, crossings)
}

// What each part of a key's hash is multiplied by before the next is added, as a data class's hash does.
private const val HASH_STEP = 31
