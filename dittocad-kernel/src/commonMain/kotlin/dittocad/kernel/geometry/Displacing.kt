package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/** How firmly each control point is held to the move [displaced]'s guess gives it, beside the pull of the points asked for. */
private const val HELD = 1e-6

/**
 * This surface with each control point moved so that each of [targets], a point's parameters with how far that point
 * is to go, goes as near that as the net allows, the net otherwise moving as [guess] says of each control point. A
 * patch where rounds meet, its rims moved with the rounds, so follows its rims, and inside them goes as the moves
 * of the rounds round it say. The move of a point is linear in the moves of the control points, rational or not, so
 * one least-squares solve gives them all: a move that [guess] gives exactly is followed exactly.
 */
internal fun BSplineSurface.displaced(targets: List<Pair<Vec2, Vec3>>, guess: (Vec3) -> Vec3): BSplineSurface {
    val system = NetDisplacements(this, targets.map { it.first })
    return system.moved(this, targets.map { it.second }, guess)
}

// With knots, weights and target parameters fixed, each new correction changes only the right hand side.
internal class NetDisplacements(private val source: BSplineSurface, at: List<Vec2>) {
    private val columns = source.basisV.count
    private val count = source.basisU.count * columns
    private val system = fitted(count, at.map { source.shares(it) })

    fun moved(surface: BSplineSurface, by: List<Vec3>, guess: (Vec3) -> Vec3): BSplineSurface {
        require(surface.degreeU == source.degreeU && surface.degreeV == source.degreeV)
        require(surface.knotsU == source.knotsU && surface.knotsV == source.knotsV && surface.weights == source.weights)
        val net = surface.net
        val moves = system.moves(Array(count) { guess(net[it / columns][it % columns]) }, by)
        val moved = net.indices.map { i -> net[i].indices.map { j -> net[i][j] + moves[i * columns + j] } }
        return BSplineSurface(source.degreeU, source.degreeV, source.knotsU, source.knotsV, moved, source.weights)
    }
}

/**
 * This curve with each control point moved so that each of [targets], a parameter with how far the point there is to
 * go, goes as near that as the control points allow, which otherwise move as [guess] says of each ([displaced]): a
 * patch's rim moved with it, its ends where its corners went.
 */
internal fun BSplineCurve.displaced(targets: List<Pair<Double, Vec3>>, guess: (Vec3) -> Vec3): BSplineCurve =
    displaced(targets, false, guess = guess)

/**
 * As [displaced], each point at a join of pieces moved between its neighbours where [keepJoins] ([joinsOf]), but at
 * [kinks], where the move itself turns.
 */
internal fun BSplineCurve.displaced(
    targets: List<Pair<Double, Vec3>>,
    keepJoins: Boolean,
    kinks: List<Double> = emptyList(),
    guess: (Vec3) -> Vec3,
): BSplineCurve {
    val basis = Basis(degree, knots)
    // A point at a join of pieces moves between its neighbours, as far along as it lies: so no crease is made there.
    val near = (knots.last() - knots.first()) * KNOT_ROUNDING
    val joins = if (keepJoins) {
        joinsOf(degree, knots, points).filterKeys { j -> kinks.none { abs(it - knots[j + 1]) <= near } }
    } else {
        emptyMap()
    }
    val tied = { k: Int, share: Double ->
        joins[k]?.let { along -> listOf(k - 1 to share * (1 - along), k + 1 to share * along) } ?: listOf(k to share)
    }
    val shares = { t: Double ->
        val f = basis.at(t, 0)
        val terms = (0..degree).map { a -> (f.span - degree + a).let { k -> k to f[0, a] * (weights?.get(k) ?: 1.0) } }
        terms.sumOf { it.second }.let { total -> terms.flatMap { (k, share) -> tied(k, share / total) } }
    }
    val rows = targets.map { shares(it.first) }
    val initial = Array(points.size) { guess(points[it]) }
    val moves = fitted(points.size, rows).moves(initial, targets.map { it.second })
    joins.forEach { (k, along) -> moves[k] = moves[k - 1] * (1 - along) + moves[k + 1] * along }
    return BSplineCurve(degree, knots, points.indices.map { points[it] + moves[it] }, weights)
}

/**
 * The control points of a row [points] of [degree] over [knots] that stand at a knot of the full degree inside it,
 * where its two pieces meet only at that point and turn there as its neighbours lie about it, in line with them as
 * near as [IN_LINE] of their distance, each with how far along from the one before it to the one after it lies. A
 * point out of line is a crease, and a row of the first degree is pieces of lines, none of which are joins.
 */
internal fun joinsOf(degree: Int, knots: List<Double>, points: List<Vec3>): Map<Int, Double> = knots.indices.filter { a ->
    degree > 1 && a > 0 && knots[a] != knots[a - 1] && knots[a] > knots.first() && knots[a] < knots.last() &&
        (0 until degree).all { knots.getOrNull(a + it) == knots[a] }
}.map { it - 1 }.filter { it >= 1 && it + 1 < points.size }.mapNotNull { j ->
    val chord = points[j + 1] - points[j - 1]
    val along = ((points[j] - points[j - 1]) dot chord) / (chord dot chord)
    along.takeIf { it.isFinite() && (points[j - 1] + chord * it).distanceTo(points[j]) <= chord.length * IN_LINE }?.let { j to it }
}.toMap()

/** How near, against the distance between its neighbours, a point at a join stands in line with them. */
private const val IN_LINE = 1e-3

private typealias Shares = List<Pair<Int, Double>>

private fun fitted(total: Int, targets: List<Shares>): ControlFit {
    val (orig, reduced, band) = reducedSystem(total, targets)
    val normal = Banded(orig.size, band)
    reduced.forEach(normal::addTarget)
    val scale = orig.indices.maxOf { normal[it, it] }.takeIf { it > 0.0 }
        ?: fail(FailureKind.INVALID_INPUT, "a B-spline is displaced by no point of it")
    val held = HELD * scale
    for (k in orig.indices) normal.add(k, k, held)
    return ControlFit(orig, reduced, held, cholesky(normal))
}

private class ControlFit(
    private val orig: IntArray,
    private val targets: List<Shares>,
    private val held: Double,
    private val lower: Banded,
) {
    fun moves(result: Array<Vec3>, by: List<Vec3>): Array<Vec3> {
        require(by.size == targets.size)
        val right = Array(orig.size) { Vec3.ZERO }
        targets.forEachIndexed { i, shares ->
            for ((k, a) in shares) right[k] = right[k] + by[i] * a
        }
        val at = settled(Array(orig.size) { result[orig[it]] }, right)
        for (i in orig.indices) result[orig[i]] = at[i]
        return result
    }

    // Each pass holds the controls to the last solution until the points are as close as the net allows.
    private fun settled(initial: Array<Vec3>, right: Array<Vec3>): Array<Vec3> {
        var at = initial
        repeat(PASSES) {
            stillWanted()
            val next = solved(lower, Array(orig.size) { k -> right[k] + at[k] * held })
            if (orig.indices.maxOf { next[it].distanceTo(at[it]) } <= SETTLED) return next
            at = next
        }
        return at
    }
}

private data class ReducedSystem(val orig: IntArray, val targets: List<Shares>, val band: Int)

/**
 * Restricts the normal equations to controls actually touched by [targets] (untouched controls keep their guess
 * unchanged) and applies Reverse Cuthill-McKee ordering whenever it strictly narrows the matrix band.
 */
private fun reducedSystem(total: Int, targets: List<Shares>): ReducedSystem {
    val toActive = IntArray(total) { -1 }
    var activeCount = 0
    for (shares in targets) {
        for ((k, a) in shares) if (a != 0.0 && toActive[k] < 0) toActive[k] = 0
    }
    val orig = IntArray(toActive.count { it == 0 })
    for (k in 0 until total) {
        if (toActive[k] == 0) {
            toActive[k] = activeCount
            orig[activeCount++] = k
        }
    }
    if (activeCount == 0) fail(FailureKind.INVALID_INPUT, "a B-spline is displaced by no point of it")
    val mapped = targets.map { shares ->
        shares.mapNotNull { (k, a) -> if (a != 0.0) toActive[k] to a else null }
    }
    val rawBand = mapped.maxOfOrNull(::reach) ?: 0
    if (rawBand <= 1) return ReducedSystem(orig, mapped, rawBand)
    val order = rcmOrder(activeCount, mapped)
    val inv = IntArray(activeCount)
    for (pos in 0 until activeCount) inv[order[pos]] = pos
    val rcmBand = mapped.maxOfOrNull { reachMapped(it, inv) } ?: 0
    if (rcmBand >= rawBand) return ReducedSystem(orig, mapped, rawBand)
    val reorderedOrig = IntArray(activeCount) { pos -> orig[order[pos]] }
    val reorderedTargets = mapped.map { shares -> shares.map { (k, a) -> inv[k] to a } }
    return ReducedSystem(reorderedOrig, reorderedTargets, rcmBand)
}

private fun reachMapped(shares: Shares, inv: IntArray): Int {
    if (shares.isEmpty()) return 0
    var low = Int.MAX_VALUE
    var high = Int.MIN_VALUE
    for ((k, _) in shares) {
        val m = inv[k]
        low = minOf(low, m)
        high = maxOf(high, m)
    }
    return high - low
}

private fun rcmOrder(n: Int, targets: List<Shares>): IntArray {
    val adj = buildAdjacency(n, targets)
    val deg = IntArray(n) { adj[it].size }
    for (u in 0 until n) adj[u].sortWith(compareBy<Int> { deg[it] }.thenBy { it })
    val visited = BooleanArray(n)
    val queue = IntArray(n)
    val order = IntArray(n)
    var outPos = 0
    for (seed in 0 until n) {
        if (visited[seed]) continue
        val start = peripheralSeed(seed, adj, deg, queue, n)
        val count = bfsComponent(start, adj, visited, queue)
        for (k in count - 1 downTo 0) order[outPos++] = queue[k]
    }
    return order
}

private fun buildAdjacency(n: Int, targets: List<Shares>): Array<ArrayList<Int>> {
    val adj = Array(n) { ArrayList<Int>() }
    for (shares in targets) addCliqueEdges(shares, adj)
    dedupAdjacency(adj, n)
    return adj
}

private fun addCliqueEdges(shares: Shares, adj: Array<ArrayList<Int>>) {
    for (i in shares.indices) {
        val u = shares[i].first
        for (j in i + 1 until shares.size) {
            val v = shares[j].first
            if (u != v) {
                adj[u].add(v)
                adj[v].add(u)
            }
        }
    }
}

private fun dedupAdjacency(adj: Array<ArrayList<Int>>, n: Int) {
    val stamp = IntArray(n)
    var mark = 0
    for (u in 0 until n) {
        val raw = adj[u]
        if (raw.size <= 1) continue
        mark++
        var write = 0
        for (v in raw) {
            if (stamp[v] != mark) {
                stamp[v] = mark
                raw[write++] = v
            }
        }
        while (raw.size > write) raw.removeAt(raw.lastIndex)
    }
}

private fun bfsComponent(start: Int, adj: Array<ArrayList<Int>>, visited: BooleanArray, queue: IntArray): Int {
    var head = 0
    var tail = 0
    visited[start] = true
    queue[tail++] = start
    while (head < tail) {
        val u = queue[head++]
        for (v in adj[u]) {
            if (!visited[v]) {
                visited[v] = true
                queue[tail++] = v
            }
        }
    }
    return tail
}

private fun peripheralSeed(seed: Int, adj: Array<ArrayList<Int>>, deg: IntArray, queue: IntArray, n: Int): Int {
    val seen = BooleanArray(n)
    var head = 0
    var tail = 0
    seen[seed] = true
    queue[tail++] = seed
    var layerStart = 0
    while (head < tail) {
        layerStart = head
        val layerEnd = tail
        tail = expandLayer(head, layerEnd, adj, seen, queue)
        head = layerEnd
    }
    var best = queue[layerStart]
    for (i in layerStart + 1 until tail) {
        val v = queue[i]
        if (deg[v] < deg[best] || (deg[v] == deg[best] && v < best)) best = v
    }
    return best
}

private fun expandLayer(from: Int, to: Int, adj: Array<ArrayList<Int>>, seen: BooleanArray, queue: IntArray): Int {
    var tail = to
    for (i in from until to) {
        for (v in adj[queue[i]]) {
            if (!seen[v]) {
                seen[v] = true
                queue[tail++] = v
            }
        }
    }
    return tail
}

/** How far apart the first and the last of the controls [shares] names lie in the net. */
private fun reach(shares: Shares): Int {
    if (shares.isEmpty()) return 0
    var low = Int.MAX_VALUE
    var high = Int.MIN_VALUE
    for ((k, _) in shares) {
        low = minOf(low, k)
        high = maxOf(high, k)
    }
    return high - low
}

/** How many passes [ControlFit.moves] makes at most, each holding the controls to where the last put them. */
private const val PASSES = 40

/** How little the controls move from one pass to the next, in millimetres, once they have settled. */
private const val SETTLED = 1e-12

/** Each control point not zero at [uv], by its index in the net read row by row, with its share of the point there. */
private fun BSplineSurface.shares(uv: Vec2): Shares {
    val columns = net.first().size
    val (fu, fv) = basisU.at(uv.x, 0) to basisV.at(uv.y, 0)
    val terms = (0..degreeU).flatMap { a ->
        (0..degreeV).map { b ->
            val (i, j) = fu.span - degreeU + a to fv.span - degreeV + b
            i * columns + j to fu[0, a] * fv[0, b] * (weights?.get(i)?.get(j) ?: 1.0)
        }
    }
    val total = terms.sumOf { it.second }
    return terms.map { (k, share) -> k to share / total }
}

/** The steps taken factoring the systems that displace B-splines ([moves]): work, counted and never timed. */
internal object DisplacingWork {
    @Volatile
    var steps = 0L

    /** How many knots have been put into nets, one row or column of control points remade for each. */
    @Volatile
    var knots = 0L

    /** How many control points of curves have been remade by knots put into them. */
    @Volatile
    var curvePoints = 0L

    /** How many knots and control points of curves without weights have been written, or moved along, for knots put into them. */
    @Volatile
    var curveMoved = 0L

    /** How many control points of surfaces have been remade by knots put into them. */
    @Volatile
    var surfacePoints = 0L
}

/**
 * The lower half of a symmetric [size] square matrix nothing of which lies further than [band] off its diagonal, held
 * row by row, each row the [band] places before the diagonal and the diagonal.
 */
private class Banded(val size: Int, val band: Int) {
    private val values = DoubleArray(size * (band + 1))

    /** The entry at row [i], column [j], with [j] no further than [band] before [i]. */
    operator fun get(i: Int, j: Int): Double = values[i * (band + 1) + j - i + band]

    operator fun set(i: Int, j: Int, value: Double) {
        values[i * (band + 1) + j - i + band] = value
    }

    fun add(i: Int, j: Int, value: Double) {
        values[i * (band + 1) + j - i + band] += value
    }

    fun addTarget(shares: Shares) {
        for ((k, a) in shares) {
            for ((l, b) in shares) if (l <= k) add(k, l, a * b)
        }
    }

    /** The first column of row [i] within the band. */
    fun from(i: Int): Int = maxOf(0, i - band)
}

/** The lower factor L of [a], positive definite: `A = L Lᵀ`, within [a]'s band as nothing of L lies outside it. */
private fun cholesky(a: Banded): Banded {
    val lower = Banded(a.size, a.band)
    for (i in 0 until a.size) {
        stillWanted()
        val from = a.from(i)
        for (j in from..i) {
            var sum = a[i, j]
            DisplacingWork.steps += j - from + 1
            for (k in from until j) sum -= lower[i, k] * lower[j, k]
            lower[i, j] = if (i == j) {
                sqrt(sum.takeIf { it > 0.0 } ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a patch's net cannot be moved to fit its rims"))
            } else {
                sum / lower[j, j]
            }
        }
    }
    return lower
}

/**
 * The solution of `L Lᵀ x = b`, [lower] the factor [cholesky] gives. Worked out number by number, each of x, y and z in
 * an array of its own: a side carried along a file's face solves it tens of times a move, and each sum made a vector
 * for every term.
 */
private fun solved(lower: Banded, b: Array<Vec3>): Array<Vec3> {
    val size = lower.size
    val (fx, fy, fz) = Triple(DoubleArray(size), DoubleArray(size), DoubleArray(size))
    for (i in 0 until size) {
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        for (k in lower.from(i) until i) {
            val l = lower[i, k]
            sx += fx[k] * l
            sy += fy[k] * l
            sz += fz[k] * l
        }
        val d = lower[i, i]
        fx[i] = (b[i].x - sx) / d
        fy[i] = (b[i].y - sy) / d
        fz[i] = (b[i].z - sz) / d
    }
    val (xs, ys, zs) = Triple(DoubleArray(size), DoubleArray(size), DoubleArray(size))
    for (i in size - 1 downTo 0) {
        val to = minOf(size, i + lower.band + 1)
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        for (k in i + 1 until to) {
            val l = lower[k, i]
            sx += xs[k] * l
            sy += ys[k] * l
            sz += zs[k] * l
        }
        val d = lower[i, i]
        xs[i] = (fx[i] - sx) / d
        ys[i] = (fy[i] - sy) / d
        zs[i] = (fz[i] - sz) / d
    }
    return Array(size) { Vec3(xs[it], ys[it], zs[it]) }
}

/**
 * This surface with a knot more at each of [alongU] and at each of [alongV]: the same points over the same
 * parameters, of a finer net, which can be moved to fit more closely ([displaced]). The knots go in one after another
 * and the surface is made once at the end: a side carried along a file's face put in tens of knots a move, and making
 * a surface for each was most of the move.
 */
internal fun BSplineSurface.refined(alongU: List<Double>, alongV: List<Double>): BSplineSurface {
    val rows = Rows(knotsU, net, weights).withKnots(degreeU, alongU)
    val columns = Rows(knotsV, rows.points.across(), rows.weights?.across()).withKnots(degreeV, alongV)
    return BSplineSurface(degreeU, degreeV, rows.knots, columns.knots, columns.points.across(), columns.weights?.across())
}

/** A net's rows of control points along one way, `points[i][j]`, with their [weights] where rational, over [knots] that way. */
private class Rows(val knots: List<Double>, val points: List<List<Vec3>>, val weights: List<List<Double>>?)

/** The rows of this net read across: the j-th of each row in the j-th. */
private fun <T> List<List<T>>.across(): List<List<T>> = first().indices.map { j -> map { it[j] } }

private fun Rows.withKnots(degree: Int, ts: List<Double>): Rows = ts.fold(this) { rows, t -> rows.withKnot(degree, t) }

/**
 * These rows with one knot more at [t] (Boehm), remade in their weights' space. A [t] a rounding away from a knot they
 * have is that knot: written as a knot of its own it would bound a piece too short to hold its points, along which the
 * surface's slope is out by the reciprocal of the rounding. Where that knot is written as often as the degree already,
 * the rows keep no finer net there and stay as they are. Unweighted, the rows before the piece and after it are kept as
 * they are and only the [degree] of it are remade.
 */
private fun Rows.withKnot(degree: Int, t: Double): Rows {
    val near = knots.firstOrNull { abs(it - t) <= KNOT_ROUNDING * (knots.last() - knots.first()) }
    if (near != null && knots.count { it == near } >= degree) return this
    val at = near ?: t
    DisplacingWork.knots++
    val count = knots.size - degree - 1
    val piece = pieceOf(knots, degree, count, at)
    val share = { i: Int -> (at - knots[i]) / (knots[i + degree] - knots[i]) }
    val rational = weights
    val knotted = (knots + at).sorted()
    if (rational == null) {
        DisplacingWork.surfacePoints += degree * points.first().size
        val remade = (piece - degree + 1..piece).map { i ->
            val s = share(i)
            when {
                s >= 1.0 -> points[i]
                s > 0.0 -> points[i].zip(points[i - 1]) { p, q -> (p * s + q * (1.0 - s)) / (s + (1.0 - s)) }
                else -> points[i - 1]
            }
        }
        return Rows(knotted, points.subList(0, piece - degree + 1) + remade + points.subList(piece, points.size), null)
    }
    // Weighted, every row is lifted into its weights' space and brought back, as each knot remade them all before.
    DisplacingWork.surfacePoints += (count + 1) * points.first().size
    val back = { i: Int -> points[i].indices.map { j -> rational[i][j].let { w -> points[i][j] * w / w } } }
    val remade = (0..count).map { i ->
        val s = when {
            i <= piece - degree -> 1.0
            i > piece -> 0.0
            else -> share(i)
        }
        when {
            s >= 1.0 -> back(i) to rational[i]
            s > 0.0 -> points[i].indices.map { j ->
                val (w, x) = rational[i][j] to rational[i - 1][j]
                val weight = w * s + x * (1.0 - s)
                (points[i][j] * w * s + points[i - 1][j] * x * (1.0 - s)) / weight to weight
            }.unzip()
            else -> back(i - 1) to rational[i - 1]
        }
    }
    return Rows(knotted, remade.map { it.first }, remade.map { it.second })
}

/**
 * The piece [t] lies in among [knots] of [count] functions of [degree], as the index of the knot it starts at, as
 * [Basis.span] finds it: a knot is in the piece it starts, and a parameter at the end or past it in the last.
 */
private fun pieceOf(knots: List<Double>, degree: Int, count: Int, t: Double): Int {
    if (t >= knots[count]) return (count - 1 downTo degree).first { knots[it] < knots[it + 1] }
    var low = degree
    var high = count
    while (high - low > 1) {
        val middle = (low + high) / 2
        if (knots[middle] <= t) low = middle else high = middle
    }
    return low
}

/** Knots this near, as a share of the span they lie in, differ by rounding alone. */
private const val KNOT_ROUNDING = 1e-12

/** This curve with a knot more at the middle of each of its pieces: the same points over the same parameters, of a finer net. */
internal fun BSplineCurve.halved(): BSplineCurve = withKnots(knots.distinct().zipWithNext().map { (a, b) -> (a + b) / 2 })

/**
 * This curve, clamped, one degree higher: the same points over the same parameters. Its pieces are parted first where
 * they join, each knot inside written as often as the degree ([withKnot]); each piece is then raised alone, a point more,
 * each between two of the old in their weights' space (The NURBS Book, equation 5.36), and the pieces joined again at a
 * knot written once more.
 */
internal fun BSplineCurve.raised(): BSplineCurve {
    val p = degree
    check(knots.take(p + 1).distinct().size == 1 && knots.takeLast(p + 1).distinct().size == 1) { "only a clamped curve is raised" }
    val inner = knots.distinct().drop(1).dropLast(1)
    val parted = withKnots(inner.flatMap { t -> List(maxOf(p - knots.count { it == t }, 0)) { t } })
    val lifted = parted.points.indices.map { i -> (parted.weights?.get(i) ?: 1.0).let { w -> parted.points[i] * w to w } }
    val raised = (0..inner.size).flatMap { piece ->
        val bezier = lifted.subList(piece * p, piece * p + p + 1)
        val points = (0..p + 1).map { i ->
            val share = i.toDouble() / (p + 1)
            val before = bezier.getOrNull(i - 1)
            val here = bezier.getOrNull(i)
            when {
                before == null -> checkNotNull(here)
                here == null -> before
                else -> before.first * share + here.first * (1 - share) to before.second * share + here.second * (1 - share)
            }
        }
        if (piece == 0) points else points.drop(1)
    }
    val joined = BSplineCurve(
        p + 1,
        List(p + 2) { knots.first() } + inner.flatMap { t -> List(p + 1) { t } } + List(p + 2) { knots.last() },
        raised.map { (q, w) -> q / w },
        weights?.let { raised.map { it.second } },
    )
    // Each join written once more than it was, as smooth as before: the knots the parting put in taken out again.
    return inner.fold(joined) { curve, t ->
        (0 until p - knots.count { it == t }).fold(curve) { c, _ -> c.withoutKnot(t) ?: c }
    }
}

/**
 * This curve with knot [t] inside it written once less, the same points over the same parameters (The NURBS Book,
 * algorithm A5.8): null where it cannot be, the curve turning there more than a net without it can.
 */
private fun BSplineCurve.withoutKnot(t: Double): BSplineCurve? {
    val p = degree
    val r = knots.lastIndexOf(t)
    val s = knots.count { it == t }
    val inside = t > knots.first() && t < knots.last()
    if (r < 0 || s < 1 || !inside) return null
    val lifted = points.indices.map { i -> (weights?.get(i) ?: 1.0).let { w -> points[i] * w to w } }
    val first = r - p
    val last = r - s
    val off = first - 1
    val temp = MutableList(last - off + 2) { lifted[off] }
    temp[last + 1 - off] = lifted[last + 1]
    val share = { i: Int -> (t - knots[i]) / (knots[i + p + 1] - knots[i]) }
    var (i, j) = first to last
    while (j - i > 0) {
        val (ai, aj) = share(i) to share(j)
        temp[i - off] = (lifted[i] - temp[i - off - 1] * (1 - ai)) / ai
        temp[j - off] = (lifted[j] - temp[j - off + 1] * aj) / (1 - aj)
        i++
        j--
    }
    // The point the removal reaches from either end, which agree where the knot goes exactly.
    val (left, right) = if (j < i) {
        temp[i - off - 1] to temp[j - off + 1]
    } else {
        lifted[i] to temp[i - off + 1] * share(i) + temp[i - off - 1] * (1 - share(i))
    }
    val size = points.maxOf { maxOf(abs(it.x), abs(it.y), abs(it.z)) } + 1.0
    if (left.first.distanceTo(right.first) > size * EXACT_REMOVAL || abs(left.second - right.second) > EXACT_REMOVAL) return null
    val kept = lifted.toMutableList()
    for (k in first..last) kept[k] = temp[k - off]
    kept.removeAt((2 * r - s - p) / 2)
    return BSplineCurve(p, knots.filterIndexed { k, _ -> k != r }, kept.map { (q, w) -> q / w }, weights?.let { kept.map { it.second } })
}

/** How near, against the curve's size, the two ways of reaching a removed knot's point agree for it to go exactly. */
private const val EXACT_REMOVAL = 1e-10

private operator fun Pair<Vec3, Double>.minus(o: Pair<Vec3, Double>) = first - o.first to second - o.second

private operator fun Pair<Vec3, Double>.plus(o: Pair<Vec3, Double>) = first + o.first to second + o.second

private operator fun Pair<Vec3, Double>.times(k: Double) = first * k to second * k

private operator fun Pair<Vec3, Double>.div(k: Double) = first / k to second / k

/**
 * [middle] with [before] put on ahead of its start and [after] past its end, where given: clamped curves whose
 * parameters run on from each other's, joined where they meet, where the joined curve may turn. Each is raised to the
 * highest degree of them first, and a joint lies where [middle]'s end does. Null where one is rational or not clamped.
 */
internal fun joinedEnds(before: BSplineCurve?, middle: BSplineCurve, after: BSplineCurve?): BSplineCurve? {
    val pieces = listOfNotNull(before, middle, after)
    if (pieces.any { it.weights != null || !it.clamped }) return null
    val degree = pieces.maxOf { it.degree }
    val raised = pieces.map { piece -> generateSequence(piece) { c -> c.takeIf { it.degree < degree }?.raised() }.last() }
    return raised.drop(1).fold(raised.first()) { joined, next ->
        val at = joined.knots.last()
        BSplineCurve(
            degree,
            joined.knots.dropLast(1) + next.knots.drop(degree + 1).map { it - next.knots.first() + at },
            joined.points + next.points.drop(1),
        )
    }
}

/** Whether this curve's knots are each end's written once more than the degree, as it ends on its control points. */
internal val BSplineCurve.clamped: Boolean
    get() = knots.take(degree + 1).distinct().size == 1 && knots.takeLast(degree + 1).distinct().size == 1

/**
 * This curve with a knot more at each of [ts] in turn, each inside a piece of it (Boehm), its control points remade in
 * their weights' space: the knots and points are remade in place, one knot after another, and the curve made once at the
 * end. Halving a file's edge of hundreds of pieces made a basis and a curve for each knot, the most of a corner's move.
 */
private fun BSplineCurve.withKnots(ts: List<Double>): BSplineCurve {
    if (ts.isEmpty()) return this
    if (weights == null) return withKnotsUnweighted(ts)
    val knots = this.knots.toMutableList()
    var points = this.points
    var weights = this.weights
    for (t in ts) {
        val count = knots.size - degree - 1
        val piece = spanOf(knots, count, t)
        val share = { i: Int -> (t - knots[i]) / (knots[i + degree] - knots[i]) }
        val rational = weights
        if (rational == null) {
            // Unweighted, the points before the piece and after it are kept as they are; those of it are remade.
            DisplacingWork.curvePoints += degree
            val remade = (piece - degree + 1..piece).map { i ->
                val s = share(i)
                // A knot put in where one is already leaves the points it does not part as they were.
                when {
                    s >= 1.0 -> points[i]
                    s > 0.0 -> (points[i] * s + points[i - 1] * (1.0 - s)) / (s + (1.0 - s))
                    else -> points[i - 1]
                }
            }
            points = points.subList(0, piece - degree + 1) + remade + points.subList(piece, points.size)
        } else {
            DisplacingWork.curvePoints += points.size + 1
            val lifted = points.indices.map { i -> rational[i].let { points[i] * it to it } }
            val remade = (0..count).map { i ->
                when {
                    i <= piece - degree -> lifted[i]
                    i > piece -> lifted[i - 1]
                    else -> share(i).let { s ->
                        val (here, before) = lifted[i] to lifted[i - 1]
                        when {
                            s >= 1.0 -> here
                            s > 0.0 -> here.first * s + before.first * (1.0 - s) to here.second * s + before.second * (1.0 - s)
                            else -> before
                        }
                    }
                }
            }
            points = remade.map { (p, w) -> p / w }
            weights = remade.map { it.second }
        }
        knots.add(knots.indexOfFirst { it > t }.takeIf { it >= 0 } ?: knots.size, t)
    }
    return BSplineCurve(degree, knots, points, weights)
}

/**
 * [withKnots] of a curve without weights. Each knot remakes the points of its piece alone, so the knots and points
 * before it are written once and those after it are read from the curve as it was, none written again for a knot
 * that leaves them be: halving a curve of thousands of pieces wrote every knot and point of it anew for each knot.
 */
private fun BSplineCurve.withKnotsUnweighted(ts: List<Double>): BSplineCurve {
    val knots = Grown(this.knots)
    val points = Grown(this.points)
    for (t in ts) {
        val piece = spanOf(knots, knots.size - degree - 1, t)
        val share = { i: Int -> (t - knots[i]) / (knots[i + degree] - knots[i]) }
        DisplacingWork.curvePoints += degree
        val remade = (piece - degree + 1..piece).map { i ->
            val s = share(i)
            // A knot put in where one is already leaves the points it does not part as they were.
            when {
                s >= 1.0 -> points[i]
                s > 0.0 -> (points[i] * s + points[i - 1] * (1.0 - s)) / (s + (1.0 - s))
                else -> points[i - 1]
            }
        }
        points.replace(piece - degree + 1, piece, remade)
        knots.firstAfter(t).let { knots.replace(it, it, listOf(t)) }
    }
    return BSplineCurve(degree, knots.toList(), points.toList(), null)
}

/**
 * A list read as [was] and changed a few places at a time, mostly ever further along it: what has been reached is
 * [written] anew, the rest still read from [was], so a change costs what lies between it and the furthest reached,
 * not the whole list.
 */
private class Grown<T>(private val was: List<T>) : AbstractList<T>() {
    private val written = ArrayList<T>()

    // How many of [was] have been written.
    private var taken = 0

    override val size: Int get() = written.size + was.size - taken

    override fun get(index: Int): T = if (index < written.size) written[index] else was[taken + index - written.size]

    /** The places [from] until [until] made [with]. */
    fun replace(from: Int, until: Int, with: List<T>) {
        val reached = written.size
        while (written.size < until) written.add(was[taken++])
        DisplacingWork.curveMoved += written.size - reached + written.size - until + with.size
        written.subList(from, until).clear()
        written.addAll(from, with)
    }

    /** The first place whose item [comes] after [t], the list in rising order: its size where none does. */
    fun firstAfter(t: T, comes: Comparator<in T>): Int {
        var (low, high) = 0 to size
        while (low < high) {
            val middle = (low + high) / 2
            if (comes.compare(this[middle], t) > 0) high = middle else low = middle + 1
        }
        return low
    }
}

/** The first place among rising knots whose knot is greater than [t]. */
private fun Grown<Double>.firstAfter(t: Double): Int = firstAfter(t, naturalOrder())

/** The piece [t] lies in, as the index of the knot it starts at, among [knots] of [count] functions ([Basis.span]). */
private fun BSplineCurve.spanOf(knots: List<Double>, count: Int, t: Double): Int {
    var low = degree
    var high = count
    while (high - low > 1) {
        val middle = (low + high) / 2
        if (knots[middle] <= t) low = middle else high = middle
    }
    return low
}

/**
 * This curve with each point moved as [move] says at its parameter, within [within] of where that takes it, its ends
 * within [endsWithin]: the pieces where it does not, and those beside them, are halved until its control points can
 * follow, at most [HALVINGS] times; null where they still cannot. A move that turns sharply at one place along an edge
 * halved the whole of it, thousands of pieces to fit one. Each try is fitted to and checked at [PER_POINT] points in each of its pieces and at [SAMPLES]
 * along it, so it follows the move between them too, however short its pieces. Where [ends] are given and the curve is clamped, its
 * ends go exactly there. At [kinks], parameters inside it where the move itself turns (as an offset along a face where
 * the face's curvature jumps), it is given a knot of the full degree and may turn there too: halving never reaches a
 * kink.
 */
internal fun BSplineCurve.followed(
    move: (Double) -> Vec3,
    within: Double,
    ends: Pair<Vec3, Vec3>? = null,
    endsWithin: Double = within,
    kinks: List<Double> = emptyList(),
): BSplineCurve? {
    // A curve of a low degree, as a ruled face's straight line, follows a move that bends along it only roughly however
    // fine its pieces: where it does not as it is, it is raised and tried again.
    val raised = generateSequence(this) { c -> c.takeIf { it.degree < FOLLOWING_DEGREE && it.clamped }?.raised() }.last()
    // Each try asks where the move takes points it asked of the tries before, about half of them at the very same
    // parameter, and the raised curve's tries all of them again: each is asked once. A move along a file's B-spline face
    // finds the face's normal at each, a whole search for the nearest point (Voron toolhead: most of a refused move).
    val asked = LinkedHashMap<Double, Vec3>()
    val once = { t: Double -> asked.getOrPut(t) { move(t) } }
    val inside = kinks.filter { it > from && it < to }.distinct().sorted()
    return kinked(inside).followedAsIs(once, within, ends, endsWithin, inside)
        ?: raised.takeIf { it !== this }?.kinked(inside)?.followedAsIs(once, within, ends, endsWithin, inside)
}

/** This curve with a knot of the full degree at each of [kinks], where it may turn. */
private fun BSplineCurve.kinked(kinks: List<Double>): BSplineCurve {
    val near = (to - from) * KNOT_ROUNDING
    return withKnots(kinks.flatMap { t -> List(maxOf(0, degree - knots.count { abs(it - t) <= near })) { t } })
}

private fun BSplineCurve.followedAsIs(
    move: (Double) -> Vec3,
    within: Double,
    ends: Pair<Vec3, Vec3>?,
    endsWithin: Double,
    kinks: List<Double>,
): BSplineCurve? {
    // A curve that closes on itself still does: its two ends go to where they go on average.
    val closes = point(from).distanceTo(point(to)) <= Tolerance.DEFAULT.linear
    // Each try's misses say which pieces the next halves: the tries are made one after another, each from the last.
    var finer = this
    repeat(HALVINGS) {
        // Points along the whole of it, and as many in each of its pieces as it has control points there: a file's edge
        // written with short pieces near an end has control points no even spread of points draws, which stay put.
        val pieces = finer.knots.filter { it in from..to }.plus(listOf(from, to)).distinct().sorted().zipWithNext()
        val inPieces = pieces.flatMap { (a, b) -> (1 until PER_POINT).map { a + (b - a) * it / PER_POINT } }
        val spread = (0..SAMPLES).map { from + (to - from) * it / SAMPLES }
        // Each kink is asked too, so the curve turns at it where the move does.
        val moves = (spread + pieces.map { it.first } + inPieces + kinks).distinct().sorted().map { it to move(it) }
        val moved = finer.displaced(moves, keepJoins = true, kinks) { Vec3.ZERO }.let { moved ->
            val joined = if (closes) ((moved.point(moved.from) + moved.point(moved.to)) * HALF).let { it to it } else null
            (ends ?: joined)?.let { moved.endingAt(it) } ?: moved
        }
        // A piece is left as it is only where it follows twice as nearly as asked: halved with all the rest, as each
        // was before, a piece that just followed came out several times nearer than it had to, and what is laid on
        // the curve counts on some of that.
        val fittedOff = moves.withIndex().filter { (i, at) ->
            val (t, by) = at
            moved.point(t).distanceTo(point(t) + by) > if (i == 0 || i == moves.lastIndex) endsWithin else within * HALF
        }.map { it.value.first }
        // Where it follows at every point it was fitted to, it is asked between them too: a piece left as it was is
        // fitted at few points, and may stray between them where one halved with all the rest would not have.
        val missed = fittedOff.ifEmpty {
            moves.zipWithNext { a, b -> (a.first + b.first) * HALF }
                .filter { t -> moved.point(t).distanceTo(point(t) + move(t)) > within * HALF }
        }
        if (missed.isEmpty() || jumpOf(moves, move, within) != null) return moved.takeIf { missed.isEmpty() }
        // The pieces a missed point lies in or at the end of, and the piece either side of each.
        val holding = pieces.indices.filter { i -> missed.any { it >= pieces[i].first && it <= pieces[i].second } }
        val halved = holding.flatMap { listOf(it - 1, it, it + 1) }.distinct().filter { it in pieces.indices }
        finer = finer.withKnots(halved.sorted().map { (pieces[it].first + pieces[it].second) * HALF })
    }
    return null
}

/** Where over [from] to [to] a curve cannot follow [move] within [within], as the move jumps there; null where no jump is found. */
internal fun jumpOf(from: Double, to: Double, within: Double, move: (Double) -> Vec3): Double? =
    jumpOf((0..SAMPLES).map { from + (to - from) * it / SAMPLES }.map { it to move(it) }, move, within)

/**
 * Where [move] jumps between two of the points it was asked at, [moves], by more than a curve [within] of it on both
 * sides can turn: no pieces however short follow it there. Sought wherever it changes more than it does either side,
 * halved down to a rounding.
 */
private fun jumpOf(moves: List<Pair<Double, Vec3>>, move: (Double) -> Vec3, within: Double): Double? {
    val steps = moves.zipWithNext()
    val changes = steps.map { (a, b) -> a.second.distanceTo(b.second) }
    val beside = listOf(0.0) + changes + 0.0
    val steepest = steps.indices.filter { changes[it] > beside[it] && changes[it] >= beside[it + 2] }.sortedByDescending { changes[it] }
    return steepest.firstNotNullOfOrNull { jumpWithin(steps[it].first, steps[it].second, move, within) }
}

/** The jump of [move] between [before] and [after], in whichever half it changes more in; null where it is only steep. */
private fun jumpWithin(before: Pair<Double, Vec3>, after: Pair<Double, Vec3>, move: (Double) -> Vec3, within: Double): Double? {
    var (a, b) = before to after
    while (a.second.distanceTo(b.second) > within + within) {
        val t = (a.first + b.first) * HALF
        if (t <= a.first || t >= b.first) return a.first
        val middle = t to move(t)
        if (a.second.distanceTo(middle.second) > middle.second.distanceTo(b.second)) b = middle else a = middle
    }
    return null
}

/** The degree a curve of a lower one is raised to where it does not follow a move as it is ([followed]). */
private const val FOLLOWING_DEGREE = 3

/** The fewest points [followed] fits a curve to. */
private const val SAMPLES = 48

/** How many points [followed] fits a curve to in each of its pieces: one at its start, the rest inside it. */
private const val PER_POINT = 4

private const val HALF = 0.5

/** This curve, clamped, with its first and last control points, which are its ends, at [ends]; null where it is not clamped. */
private fun BSplineCurve.endingAt(ends: Pair<Vec3, Vec3>): BSplineCurve? {
    val clamped = knots.take(degree + 1).distinct().size == 1 && knots.takeLast(degree + 1).distinct().size == 1
    return if (clamped) copy(points = listOf(ends.first) + points.drop(1).dropLast(1) + ends.second) else null
}

/** How many times [followed] halves a curve's pieces, the first try with none. */
private const val HALVINGS = 9
