package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/** Counted work of [BSplineSurface] Bézier patch extraction in [bezierPieces]. */
internal object BezierExtractionWork {
    var steps: Long = 0L
}

/**
 * Whether every point of this surface lies within the tolerance of [quadric], a plane, a cylinder, a sphere or a cone, proven:
 * a file writes a cylinder's wall as a B-spline that lies on it to the file's accuracy, and the two meet over the whole
 * patch, not in a curve ([Keeping]). Faces on it may [reach] past its border, where it runs on along its slope. Given
 * [near], only its points within that box are asked after.
 */
private fun Surface.exactSignedDistance(): Boolean = this is Plane || this is Cylinder || this is Sphere || this is Torus

internal fun BSplineSurface.liesOn(quadric: Surface, tolerance: Tolerance, reach: Double = 0.0, near: Aabb? = null): Boolean {
    if (near == null && quadric.exactSignedDistance()) {
        val limit = tolerance.linear * 2.0
        if (!samplePointsNear(quadric, limit) || !cornersNear(quadric, limit)) return false
    }
    return Keeping.of(this, quadric, tolerance.linear, reach, near)?.let { keeping -> keeping.sides.all(keeping::keeps) } ?: false
}

// Five surface evaluations reject almost every non-coincident surface before decomposing its Bézier patches.
private fun BSplineSurface.samplePointsNear(quadric: Surface, limit: Double): Boolean {
    val u0 = spanU.start
    val u1 = spanU.endInclusive
    val v0 = spanV.start
    val v1 = spanV.endInclusive
    val um = (u0 + u1) / 2.0
    val vm = (v0 + v1) / 2.0
    return abs(quadric.signedDistance(point(Vec2(u0, v0)))) <= limit &&
        abs(quadric.signedDistance(point(Vec2(u1, v1)))) <= limit &&
        abs(quadric.signedDistance(point(Vec2(u0, v1)))) <= limit &&
        abs(quadric.signedDistance(point(Vec2(u1, v0)))) <= limit &&
        abs(quadric.signedDistance(point(Vec2(um, vm)))) <= limit
}

private fun BSplineSurface.cornersNear(quadric: Surface, limit: Double): Boolean {
    val patches = bezierRead.patches ?: return false
    return patches.all { row ->
        row.all { patch ->
            val firstRow = patch.first()
            val lastRow = patch.last()
            abs(quadric.signedDistance(firstRow.first().point)) <= limit &&
                abs(quadric.signedDistance(firstRow.last().point)) <= limit &&
                abs(quadric.signedDistance(lastRow.first().point)) <= limit &&
                abs(quadric.signedDistance(lastRow.last().point)) <= limit
        }
    }
}

/**
 * Whether no point of this surface lies further than the tolerance on one side of [quadric], proven ([Keeping]): it
 * touches the quadric at most, and crosses it nowhere. A round a file writes where a hole's wall meets its rim, the wall
 * lying on a pin's cylinder, rests on that cylinder along the wall's edge and leaves it, and was searched for a curve
 * all along that edge, several times over and seconds each, its curves ending off the vertices made where they stop.
 */
internal fun BSplineSurface.keepsToOneSideOf(quadric: Surface, tolerance: Tolerance, reach: Double = 0.0, near: Aabb? = null): Boolean =
    Keeping.of(this, quadric, tolerance.linear, reach, near)?.let { keeping -> keeping.sides.any(keeping::keeps) } ?: false

/**
 * Whether no point of this surface within [near] lies further than the tolerance past [quadric] against its normal, the
 * way its own normal points where [natural] or the other way: on the side the normal points from it, or within the
 * tolerance of it ([Keeping]). A ball's face round a set screw's hole dips into the screw's cylinder by less than that.
 */
internal fun BSplineSurface.keepsOff(quadric: Surface, tolerance: Tolerance, natural: Boolean, near: Aabb): Boolean =
    Keeping.of(this, quadric, tolerance.linear, 0.0, near)?.let { keeping -> keeping.keeps(keeping.side(natural)) } ?: false

/**
 * Whether every point of a surface keeps a side of a [quadric] within [t] of it, proven: a point within that of a
 * quadric holds its implicit value between two levels, and that value along a Bézier piece of the surface, the
 * homogeneous net put into the quadric's form, is a polynomial whose Bernstein coefficients bound it. A piece not proven
 * by them is halved both ways, which brings its coefficients nearer its values; a point of it outside the levels is a
 * point that does not keep them. A piece no wider than the model's resolution and still not proven is not taken to keep
 * them.
 *
 * Past its border, as far as faces on it [reach], the surface runs on along its slope there ([beyond]): a point out
 * there is a border point moved no further than the reach across the plane it touches. That moves it from the quadric
 * by no more than the reach times the sine of how far that plane tilts from the quadric's, and the quadric's bend over
 * the reach. Either the whole surface keeps within the tolerance less the reach, whatever the tilt, or each border keeps
 * half the tolerance for its tilt while the interior keeps the full tolerance. A border can also lie far enough
 * off the quadric on the kept side that no tilt brings it across.
 */
private class Keeping(
    private val surface: BSplineSurface,
    private val quadric: Levels,
    private val t: Double,
    private val reach: Double,
    private val near: Aabb?,
) {
    /** Where the surface is asked after, in the quadric's frame: a piece of it whose points all lie outside keeps anything. */
    private val within = near?.let { if (reach > 0.0) it.grown(reach) else it }?.let { box ->
        listOf(box.minX, box.maxX).flatMap { x ->
            listOf(box.minY, box.maxY).flatMap { y -> listOf(box.minZ, box.maxZ).map { Vec3(x, y, it) } }
        }
            .map(quadric.frame).let { corners -> corners.drop(1).fold(Aabb(corners.first(), corners.first()), Aabb::including) }
    }

    private fun away(points: List<Homogeneous>): Boolean = within?.let { box ->
        val at = points.map { it.point }
        !at.drop(1).fold(Aabb(at.first(), at.first()), Aabb::including).overlaps(box)
    } == true

    val sides: List<Int> = quadric.forms(t)?.indices?.toList().orEmpty()

    /** The side of the quadric its normal points to where [natural], the other where not. */
    fun side(natural: Boolean): Int = quadric.side(natural)
    private val bent = reach * reach * quadric.bend(t + reach) / 2

    /**
     * Its Bézier patches ([BSplineSurface.bezierPatches], read once of the surface's shape) in the quadric's frame; null
     * where a weight is not above nought.
     */
    private val read = surface.bezierRead
    private val grid: List<List<List<List<Homogeneous>>>>? = read.patches

    /**
     * Each patch moved into the quadric's frame, the first time a proof asks of it: one whose box lies clear of where
     * the surface is asked after keeps anything and is never moved. Moved whole up front, point by point, every proof
     * about a part's quadric moved every patch of a large surface, gigabytes of points in the RC buggy's search.
     */
    private val moved = grid?.map { row -> arrayOfNulls<List<List<Homogeneous>>>(row.size) }

    private fun moved(i: Int, j: Int): List<List<Homogeneous>> = moved!![i][j] ?: grid!![i][j].map { points ->
        points.map { it.movedBy(quadric.frame) }
    }.also { moved[i][j] = it }

    /** Whether patch [i], [j] lies clear of where the surface is asked after, by its box where it is. */
    private fun clear(i: Int, j: Int): Boolean = near != null && read.hulls?.get(i)?.get(j)?.overlaps(near) == false

    /** Each border of the surface, piece by piece: its points and those of the row next within. */
    private val borders: List<Pair<List<Homogeneous>, List<Homogeneous>>> by lazy {
        val pieces = grid ?: return@lazy emptyList()
        val (last, lastAcross) = pieces.lastIndex to pieces.first().lastIndex
        val acrossU = if (surface.periodU != null) {
            emptyList()
        } else {
            pieces.first().indices.map { j -> moved(0, j).let { it[0] to it[1] } } +
                pieces.last().indices.map { j -> moved(last, j).let { it[it.lastIndex] to it[it.lastIndex - 1] } }
        }
        val acrossV = if (surface.periodV != null) {
            emptyList()
        } else {
            pieces.indices.map { i -> moved(i, 0).let { patch -> patch.map { it[0] } to patch.map { it[1] } } } +
                pieces.indices.map { i ->
                    moved(i, lastAcross).let { patch ->
                        patch.map { it[it.lastIndex] } to
                            patch.map { it[it.lastIndex - 1] }
                    }
                }
        }
        // A border closed to a point is no border: what runs past it runs past those that meet there.
        (acrossU + acrossV).filter { (rim, _) -> wide(listOf(rim)) > 0.0 }
    }

    fun keeps(side: Int): Boolean {
        val pieces = grid ?: return false
        val form = { within: Double -> quadric.forms(within)?.get(side) }
        val all = { kept: KeptSide? ->
            kept != null && cornersHold(pieces, kept) &&
                pieces.indices.all { i -> pieces[i].indices.all { j -> clear(i, j) || holds(moved(i, j), kept) } }
        }
        if (reach <= 0.0) return all(form(t))
        val anyTilt = form(t - reach - bent)
        val half = form(t / 2) ?: return false
        val tilt = (t / 2 - bent) / reach
        return (t - reach - bent > 0.0 && all(anyTilt)) ||
            (tilt > 0.0 && all(form(t)) && borders.all { (rim, next) -> rimKeeps(rim, next, anyTilt, tilt, half) })
    }

    private fun cornersHold(pieces: List<List<List<List<Homogeneous>>>>, form: KeptSide): Boolean {
        for (i in pieces.indices) {
            val row = pieces[i]
            for (j in row.indices) {
                if (clear(i, j)) continue
                val patch = row[j]
                val firstRow = patch.first()
                val lastRow = patch.last()
                val fails = form.at(firstRow.first().movedBy(quadric.frame)) < 0.0 ||
                    form.at(firstRow.last().movedBy(quadric.frame)) < 0.0 ||
                    form.at(lastRow.first().movedBy(quadric.frame)) < 0.0 ||
                    form.at(lastRow.last().movedBy(quadric.frame)) < 0.0
                if (fails && (within == null || !away(moved(i, j).flatten()))) return false
            }
        }
        return true
    }

    private fun patchCornersHold(patch: List<List<Homogeneous>>, form: KeptSide): Boolean {
        val firstRow = patch.first()
        val lastRow = patch.last()
        return listOf(firstRow.first(), firstRow.last(), lastRow.first(), lastRow.last()).all { form.at(it) >= 0.0 }
    }

    private fun holds(patch: List<List<Homogeneous>>, form: KeptSide): Boolean = when {
        away(patch.flatten()) -> true
        !patchCornersHold(patch, form) -> false
        else -> {
            val coefficients = form.over(patch)
            val (first, last) = coefficients.first() to coefficients.last()
            val corners = listOf(first.first(), first.last(), last.first(), last.last())
            when {
                coefficients.all { row -> row.all { it >= 0.0 } } -> true
                corners.any { it < 0.0 } || wide(patch) <= Tolerance.DEFAULT.linear -> false
                else -> halves(patch).all { holds(it, form) }
            }
        }
    }

    /**
     * Whether the surface carried past [rim], [next] the row within, keeps the side: off it on the kept side by the
     * reach ([far]), or within [half] and tilted by less than [tilt].
     */
    private fun rimKeeps(rim: List<Homogeneous>, next: List<Homogeneous>, far: KeptSide?, tilt: Double, half: KeptSide): Boolean {
        if (away(rim + next)) return true
        SplineQuadricWork.borders++
        val off = far?.over(listOf(rim))?.first()
        if (off?.all { it >= 0.0 } == true) return true
        val gap = half.over(listOf(rim)).first()
        val turned = turn(rim, next, tilt)
        val ends = listOf(0 to 0, turned.lastIndex to gap.lastIndex)
        val endFails = ends.any { (a, b) -> (turned[a] < 0.0 || gap[b] < 0.0) && (off == null || off[b] < 0.0) }
        return when {
            turned.all { it >= 0.0 } && gap.all { it >= 0.0 } -> true
            endFails || wide(listOf(rim)) <= Tolerance.DEFAULT.linear -> false
            else -> {
                val (rims, nexts) = halved(rim) to halved(next)
                rimKeeps(rims.first, nexts.first, far, tilt, half) && rimKeeps(rims.second, nexts.second, far, tilt, half)
            }
        }
    }

    /**
     * The Bernstein coefficients along [rim] of how far the plane the surface touches there may tilt from the
     * quadric's, by [tilt], less how far it does: [tilt]² |n|² |g|² − |n × g|², the surface's normal n across the rim
     * from [next] and along it, the quadric's gradient g.
     */
    private fun turn(rim: List<Homogeneous>, next: List<Homogeneous>, tilt: Double): DoubleArray {
        val c = Bernstein.of(rim)
        val d = Bernstein.of(next).zip(c) { n, r -> n - r }
        val e = c.map { it.derivative() }
        // A rational point's derivative is w X' − w' X over w², the weight last of the coordinates.
        val across = c.dropLast(1).zip(d.dropLast(1)) { x, dx -> c.last() * dx - d.last() * x }
        val along = c.dropLast(1).zip(e.dropLast(1)) { x, ex -> c.last() * ex - e.last() * x }
        val normal = cross(across, along)
        val g = quadric.gradient(c)
        val tilted = cross(normal, g)
        return (dot(normal, normal) * dot(g, g) * (tilt * tilt) - dot(tilted, tilted)).coefficients
    }

    companion object {
        fun of(surface: BSplineSurface, quadric: Surface, t: Double, reach: Double, near: Aabb?): Keeping? =
            Levels.of(quadric, surface.bezierRead)?.let { Keeping(surface, it, t, reach, near) }?.takeIf { it.sides.isNotEmpty() }
    }
}

/** A value that is at or above nought at a point on one side of a surface: its value at one point and its Bernstein coefficients over a Bézier patch. */
private interface KeptSide {
    fun at(p: Homogeneous): Double
    fun over(patch: List<List<Homogeneous>>): List<DoubleArray>
}

/** The side where [form], a quadratic form of homogeneous points, is at or above nought. */
private fun sideOf(form: Form): KeptSide = object : KeptSide {
    override fun at(p: Homogeneous): Double = form.at(p, p)
    override fun over(patch: List<List<Homogeneous>>): List<DoubleArray> = product(patch, form)
}

/**
 * A plane, a cylinder, a sphere, a cone or a torus in its own frame: its implicit forms, the gradient of its implicit
 * value at a homogeneous point, and how sharply it bends.
 */
private class Levels(
    val frame: (Vec3) -> Vec3,
    /** The values a point within a distance of the surface keeps at or above nought, outside first; null where none are told. */
    private val formsWithin: (Double) -> List<KeptSide>?,
    /** The gradient of its implicit value at the homogeneous points given, x·w, y·w, z·w and w, a positive multiple of it. */
    private val gradientAt: (List<Bernstein>) -> List<Bernstein>,
    /** How sharply it bends at most at points within a distance of it. */
    private val bendWithin: (Double) -> Double,
    /** Whether its normal points up, as a plane's, rather than out. */
    private val up: Boolean = false,
) {
    /**
     * The forms a point within [t] of the quadric keeps at or above nought, homogeneous: a plane's height between −[t]
     * and [t], a round one's squared distance from its axis or centre between those of its radius less and more [t], a
     * cone's from its axis between those of its radius at the point's height less and more [t] across its slope, a
     * torus's from its middle circle between its minor radius less and more [t]. Null where [t] reaches past the axis or
     * centre.
     */
    fun forms(t: Double): List<KeptSide>? = formsWithin(t)

    fun gradient(c: List<Bernstein>): List<Bernstein> = gradientAt(c)

    /**
     * Which of its [forms] holds of the side its own normal points to where [natural]: a plane's normal points up, its
     * height above −t the second; a round one's and a cone's out, the first.
     */
    fun side(natural: Boolean): Int = if (up == natural) 1 else 0

    /** How sharply it bends at most, its points within [t] of it: none for a plane. */
    fun bend(t: Double): Double = bendWithin(t)

    companion object {
        fun of(quadric: Surface, surface: BezierPatches): Levels? = when (quadric) {
            is Plane -> Levels(
                quadric.frame::toLocal,
                { t -> listOf(-1.0, 1.0).map { sign -> sideOf { a, b -> sign * (a.z * b.w + a.w * b.z) / 2 + t * a.w * b.w } } },
                { listOf(Bernstein.ZERO, Bernstein.ZERO, Bernstein.ONE) },
                { 0.0 },
                up = true,
            )
            is Cylinder -> round(quadric.frame::toLocal, quadric.radius, false)
            is Sphere -> round(quadric.frame::toLocal, quadric.radius, true)
            is Cone -> cone(quadric, surface)
            is Torus -> torus(quadric)
            is Pipe, is Ruled, is BSplineSurface, is OffsetSurface -> null
        }

        private fun round(frame: (Vec3) -> Vec3, radius: Double, ball: Boolean): Levels {
            val square = { a: Homogeneous, b: Homogeneous -> a.x * b.x + a.y * b.y + if (ball) a.z * b.z else 0.0 }
            return Levels(
                frame,
                { t ->
                    if (abs(t) >= radius) {
                        null
                    } else {
                        val (low, high) = (radius - t) * (radius - t) to (radius + t) * (radius + t)
                        listOf(sideOf { a, b -> square(a, b) - low * a.w * b.w }, sideOf { a, b -> high * a.w * b.w - square(a, b) })
                    }
                },
                { c -> listOf(c[0], c[1], if (ball) c[2] else Bernstein.ZERO) },
                { t -> if (t < radius) 1 / (radius - t) else Double.POSITIVE_INFINITY },
            )
        }

        /**
         * A cone's, of radius r at its frame's origin and slope k: a point within t of it lies off its axis by its radius
         * at the point's height, h = r + k z, less and more t √(1 + k²), on its own nappe. The quadric's form holds both
         * nappes, so a cone is told only of a [surface] whose every point, and every point as far past its border as a
         * reach that keeps its height above that of the apex, has h above nought: its points' h, a linear form, are above
         * the least of its net's. The cone bends by at most one over the least radius there.
         */
        private fun cone(cone: Cone, surface: BezierPatches): Levels? {
            val (r, k) = cone.radius to cone.slope
            val frame = cone.frame::toLocal
            val least = surface.patches?.minOfOrNull { row ->
                row.minOf { patch -> patch.minOf { line -> line.minOf { r + k * frame(it.point).z } } }
            } ?: return null
            if (least <= 0.0) return null
            val across = sqrt(1 + k * k)
            val height = { a: Homogeneous -> r * a.w + k * a.z }
            val square = { a: Homogeneous, b: Homogeneous -> a.x * b.x + a.y * b.y }
            return Levels(
                frame,
                { t ->
                    val off = t * across
                    if (off >= least) {
                        null
                    } else {
                        listOf(
                            sideOf { a, b -> square(a, b) - (height(a) - off * a.w) * (height(b) - off * b.w) },
                            sideOf { a, b -> (height(a) + off * a.w) * (height(b) + off * b.w) - square(a, b) },
                        )
                    }
                },
                { (x, y, z, w) -> listOf(x, y, (w * r + z * k) * -k) },
                { t -> (least - t * (abs(k) + across)).let { if (it > 0.0) 1 / it else Double.POSITIVE_INFINITY } },
            )
        }

        /**
         * A torus's, of major radius R and minor r: a point lies within a of its middle circle where
         * T_a = (x² + y² + z² + R² − a²)² − 4 R² (x² + y²) is at or below nought, which is ((ρ − R)² + z² − a²) times
         * ((ρ + R)² + z² − a²), the latter above nought for a below R. So a point within t of it has T at r − t at or above
         * nought, and T at r + t at or below, for r + t below R. It bends by at most one over the least of its minor radius
         * and its inner radius there.
         */
        private fun torus(torus: Torus): Levels? {
            val (big, small) = torus.major to torus.minor
            if (small >= big) return null
            val axial = Form { a, b -> a.x * b.x + a.y * b.y }
            val weight = Form { a, b -> a.w * b.w }
            val value = { a: Double, patch: List<List<Homogeneous>> ->
                val shift = big * big - a * a
                val around = product(patch, { p, q -> p.x * q.x + p.y * q.y + p.z * q.z + shift * p.w * q.w }).toTypedArray()
                val squared = bernsteinProduct(around, around)
                val ring = bernsteinProduct(product(patch, axial).toTypedArray(), product(patch, weight).toTypedArray())
                List(squared.size) { i -> DoubleArray(squared[i].size) { j -> squared[i][j] - 4 * big * big * ring[i][j] } }
            }
            val atPoint = { a: Double, p: Homogeneous ->
                val shift = big * big - a * a
                val around = p.x * p.x + p.y * p.y + p.z * p.z + shift * p.w * p.w
                around * around - 4 * big * big * (p.x * p.x + p.y * p.y) * p.w * p.w
            }
            return Levels(
                torus.frame::toLocal,
                { t ->
                    if (t >= small || small + t >= big) {
                        null
                    } else {
                        val inner = small - t
                        val outer = small + t
                        listOf(
                            object : KeptSide {
                                override fun at(p: Homogeneous): Double = atPoint(inner, p)
                                override fun over(patch: List<List<Homogeneous>>): List<DoubleArray> = value(inner, patch)
                            },
                            object : KeptSide {
                                override fun at(p: Homogeneous): Double = -atPoint(outer, p)
                                override fun over(patch: List<List<Homogeneous>>): List<DoubleArray> =
                                    value(outer, patch).map { row -> DoubleArray(row.size) { -row[it] } }
                            },
                        )
                    }
                },
                { (x, y, z, w) ->
                    val around = x * x + y * y + z * z + w * w * (big * big - small * small)
                    val ring = around - w * w * (2 * big * big)
                    listOf(x * ring, y * ring, z * around)
                },
                { t -> if (t < small && small + t < big) 1 / minOf(small - t, big - small - t) else Double.POSITIVE_INFINITY },
            )
        }
    }
}

/** A polynomial over nought to one by its Bernstein [coefficients]. */
private class Bernstein(val coefficients: DoubleArray) {
    private val degree get() = coefficients.lastIndex

    operator fun times(other: Bernstein): Bernstein {
        val (m, n) = degree to other.degree
        return Bernstein(
            DoubleArray(m + n + 1) { k ->
                (maxOf(0, k - n)..minOf(m, k)).sumOf { i ->
                    binomials(m)[i] * binomials(n)[k - i] / binomials(m + n)[k] * coefficients[i] * other.coefficients[k - i]
                }
            },
        )
    }

    operator fun times(scale: Double) = Bernstein(DoubleArray(coefficients.size) { coefficients[it] * scale })

    operator fun plus(other: Bernstein): Bernstein {
        val most = maxOf(degree, other.degree)
        val (a, b) = raised(most) to other.raised(most)
        return Bernstein(DoubleArray(most + 1) { a[it] + b[it] })
    }

    operator fun minus(other: Bernstein) = this + other * -1.0

    /** Its derivative, a polynomial of one degree less. */
    fun derivative(): Bernstein =
        if (degree == 0) ZERO else Bernstein(DoubleArray(degree) { degree * (coefficients[it + 1] - coefficients[it]) })

    /** Its coefficients raised to [to] degrees, the same polynomial. */
    private fun raised(to: Int): DoubleArray = (degree until to).fold(coefficients) { c, _ ->
        val n = c.size
        DoubleArray(n + 1) { i -> (if (i > 0) i.toDouble() / n * c[i - 1] else 0.0) + (if (i < n) (1 - i.toDouble() / n) * c[i] else 0.0) }
    }

    companion object {
        val ZERO = Bernstein(doubleArrayOf(0.0))
        val ONE = Bernstein(doubleArrayOf(1.0))

        /** The coordinates of a Bézier curve of homogeneous [points], each a polynomial: x·w, y·w, z·w and w. */
        fun of(points: List<Homogeneous>): List<Bernstein> =
            listOf(Homogeneous::x, Homogeneous::y, Homogeneous::z, Homogeneous::w).map { c -> Bernstein(points.map(c).toDoubleArray()) }
    }
}

private fun cross(a: List<Bernstein>, b: List<Bernstein>): List<Bernstein> =
    listOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

private fun dot(a: List<Bernstein>, b: List<Bernstein>): Bernstein = a.zip(b) { x, y -> x * y }.reduce(Bernstein::plus)

/**
 * The Bernstein coefficients of [form] over a Bézier [patch]: the form of a product of two polynomials of degree
 * (p, q) is of degree (2p, 2q), each coefficient a weighted sum of the form of pairs of the patch's points.
 */
internal fun product(patch: List<List<Homogeneous>>, form: Form): List<DoubleArray> {
    val (p, q) = patch.lastIndex to patch.first().lastIndex
    val (shareU, shareV) = productShares(p) to productShares(q)
    return List(2 * p + 1) { u ->
        val alongU = shareU[u]
        DoubleArray(2 * q + 1) { v ->
            val alongV = shareV[v]
            var sum = 0.0
            for (i in maxOf(0, u - p)..minOf(p, u)) {
                val row = patch[i]
                val other = patch[u - i]
                var across = 0.0
                for (j in maxOf(0, v - q)..minOf(q, v)) across += alongV[j] * form.at(row[j], other[v - j])
                sum += alongU[i] * across
            }
            sum
        }
    }
}

/**
 * A form of two homogeneous points, a number: an interface of its own, so asking it boxes no number, as a function's
 * type does: the collision search of the RC buggy boxed each answer, gigabytes of them.
 */
internal fun interface Form {
    fun at(a: Homogeneous, b: Homogeneous): Double
}

@Volatile
private var keptProductShares: Array<Array<DoubleArray>?> = emptyArray()

/**
 * For a product of two polynomials of degree [n] by their Bernstein coefficients, the share of each pair's in each of
 * the product's: of the k-th, the i-th times the (k − i)-th, n choose i times n choose k − i over 2n choose k.
 */
private fun productShares(n: Int): Array<DoubleArray> {
    val known = keptProductShares
    if (n < known.size) known[n]?.let { return it }
    val (one, both) = binomials(n) to binomials(2 * n)
    val built = Array(2 * n + 1) { k -> DoubleArray(n + 1) { i -> if (k - i in 0..n) one[i] * one[k - i] / both[k] else 0.0 } }
    val grown = Array(maxOf(known.size, n + 1)) { idx -> known.getOrNull(idx) }
    grown[n] = built
    keptProductShares = grown
    return built
}

/** The four quarters of a Bézier patch, halved at the middle of its parameters each way by de Casteljau's steps. */
private fun halves(patch: List<List<Homogeneous>>): List<List<List<Homogeneous>>> {
    val (low, high) = patch.first().indices.map { j -> halved(patch.map { it[j] }) }.unzip()
    return listOf(low, high).flatMap { part ->
        val rows = part.first().indices.map { i -> part.map { it[i] } }
        val (first, second) = rows.map(::halved).unzip()
        listOf(first, second)
    }
}

/** A Bézier curve's points halved at its middle: the two halves' points. */
private fun halved(points: List<Homogeneous>): Pair<List<Homogeneous>, List<Homogeneous>> {
    val steps = generateSequence(points) { row -> row.zipWithNext(Homogeneous::middle).takeIf { it.isNotEmpty() } }
        .toList()
    return steps.map { it.first() } to steps.map { it.last() }.reversed()
}

/** How wide a patch's points spread, the largest of their spreads along the axes. */
private fun wide(patch: List<List<Homogeneous>>): Double {
    val points = patch.flatten().map { it.point }
    return listOf(Vec3::x, Vec3::y, Vec3::z).maxOf { axis -> points.maxOf(axis) - points.minOf(axis) }
}

/**
 * The surface's Bézier patches, row by row of pieces along u, each of (degreeU + 1) by (degreeV + 1) homogeneous points;
 * null where a weight is not above nought. Read once of its shape ([ShapeRead]): every proof of how it lies about a
 * quadric reads the same patches, moved into that quadric's frame, and each made them afresh, Boehm's steps one knot at
 * a time, a sixth of the RC buggy's collision search.
 */
internal val BSplineSurface.bezierPatches: List<List<List<List<Homogeneous>>>>?
    get() = bezierRead.patches

/** The surface's Bézier patches as [ShapeRead] holds them, read once of its shape. */
internal val BSplineSurface.bezierRead: BezierPatches
    get() = shapeRead.bezier ?: BezierPatches(madeBezierPatches()).also { shapeRead.bezier = it }

/** A surface's Bézier patches as [ShapeRead] holds them: null where a weight is not above nought; and each one's box, which it lies within. */
internal class BezierPatches(val patches: List<List<List<List<Homogeneous>>>>?) {
    val hulls: List<List<Aabb>>? by lazy {
        patches?.map { row ->
            row.map { patch ->
                val first = patch.first().first().point
                patch.fold(Aabb(first, first)) { box, points -> points.fold(box) { inner, point -> inner.including(point.point) } }
            }
        }
    }
}

private fun BSplineSurface.madeBezierPatches(): List<List<List<List<Homogeneous>>>>? {
    val homogeneous = net.mapIndexed { i, row ->
        row.mapIndexed { j, p ->
            val w = weights?.get(i)?.get(j) ?: 1.0
            Homogeneous(p.x * w, p.y * w, p.z * w, w)
        }
    }
    if (homogeneous.any { row -> row.any { it.w <= 0.0 } }) return null
    val alongU = homogeneous.first().indices.map { j -> bezierPieces(degreeU, knotsU, homogeneous.map { it[j] }) }
    return alongU.first().indices.map { a ->
        val rows = (0..degreeU).map { i -> alongU.map { it[a][i] } }
        val split = rows.map { bezierPieces(degreeV, knotsV, it) }
        split.first().indices.map { b -> split.map { it[b] } }
    }
}

/**
 * The Bézier pieces of a B-spline of [degree] over [knots] with [points]: single-pass decomposition (Piegl & Tiller
 * Algorithm A5.6) running in O(N * degree^2) without shifting lists. Handles clamped, unclamped and multi-knot spans.
 */
internal fun bezierPieces(degree: Int, knots: List<Double>, points: List<Homogeneous>): List<List<Homogeneous>> =
    BezierDecomposer(degree, knots, points).decompose()

private class BezierDecomposer(private val degree: Int, private val knots: List<Double>, private val points: List<Homogeneous>) {
    private val lastKnot = knots.lastIndex
    private val endLimit = lastKnot - degree
    private val alphas = DoubleArray(degree)

    fun decompose(): List<List<Homogeneous>> {
        val start = knots[degree]
        var a = degree
        while (a < endLimit && knots[a + 1] == start) a++
        if (a >= endLimit) return emptyList()
        val cur = initialSegment(a, start)
        val next = Array(degree + 1) { cur[it] }
        val pieces = ArrayList<List<Homogeneous>>()
        while (a < endLimit) {
            var b = a + 1
            while (b < lastKnot && knots[b + 1] == knots[b]) b++
            val mult = b - a
            when {
                mult < degree -> splitSegment(a, b, mult, cur, next)
                mult == degree -> next[0] = cur[degree]
            }
            pieces += cur.toList()
            if (b < endLimit) advanceSegment(b, mult, cur, next)
            a = b
        }
        return pieces
    }

    private fun splitSegment(a: Int, b: Int, mult: Int, cur: Array<Homogeneous>, next: Array<Homogeneous>) {
        val numer = knots[b] - knots[a]
        for (j in degree downTo mult + 1) alphas[j - mult - 1] = numer / (knots[a + j] - knots[a])
        val insertCount = degree - mult
        next[insertCount] = cur[degree]
        for (j in 1..insertCount) {
            val save = insertCount - j
            val s = mult + j
            for (k in degree downTo s) {
                BezierExtractionWork.steps++
                cur[k] = cur[k - 1].between(cur[k], alphas[k - s])
            }
            next[save] = cur[degree]
        }
    }

    private fun advanceSegment(b: Int, mult: Int, cur: Array<Homogeneous>, next: Array<Homogeneous>) {
        val startCopy = when {
            mult < degree -> degree - mult + 1
            mult == degree -> 1
            else -> 0
        }
        for (i in startCopy..degree) next[i] = points[b - degree + i]
        for (i in 0..degree) cur[i] = next[i]
    }

    private fun initialSegment(a: Int, start: Double): Array<Homogeneous> {
        var left = a
        while (left > 0 && knots[left - 1] == start) left--
        val mult = a - left + 1
        val cur = Array(degree + 1) { points[a - degree + it] }
        if (mult >= degree) return cur
        val localKnots = ArrayList<Double>(2 * degree + 1)
        for (i in a - degree..a + degree) localKnots += knots[i]
        val localPts = ArrayList<Homogeneous>(2 * degree + 1)
        for (i in 0..degree) localPts += cur[i]
        var span = degree
        var count = mult
        repeat(degree - mult) {
            val first = span - degree + 1
            val last = span - count
            val made = (first..last).map { i ->
                BezierExtractionWork.steps++
                localPts[i - 1].between(localPts[i], (start - localKnots[i]) / (localKnots[i + degree] - localKnots[i]))
            }
            localPts.subList(first, last).clear()
            localPts.addAll(first, made)
            localKnots.add(span + 1, start)
            span++
            count++
        }
        val offset = span - degree
        return Array(degree + 1) { localPts[offset + it] }
    }
}

/** A point of a rational net as its weight carries it: its coordinates times the weight, and the weight. */
internal class Homogeneous(val x: Double, val y: Double, val z: Double, val w: Double) {
    val point: Vec3 get() = Vec3(x / w, y / w, z / w)

    /** The point [move] takes this one to, carrying the same weight. */
    fun movedBy(move: (Vec3) -> Vec3): Homogeneous = move(point).let { Homogeneous(it.x * w, it.y * w, it.z * w, w) }

    /** The point halfway from this one to [other]. */
    fun middle(other: Homogeneous) = Homogeneous((x + other.x) / 2, (y + other.y) / 2, (z + other.z) / 2, (w + other.w) / 2)

    /** The point [share] of the way from this one to [other]. */
    fun between(other: Homogeneous, share: Double) = Homogeneous(
        x + (other.x - x) * share,
        y + (other.y - y) * share,
        z + (other.z - z) * share,
        w + (other.w - w) * share,
    )
}
