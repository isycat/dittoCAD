package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/**
 * How sharply the curve where a B-spline surface meets a plane, a cylinder or a sphere bends, proven from one
 * polynomial: the quadric's implicit value at the surface's point times the weight squared, F(u, v) = W² q(S(u, v)),
 * whose Bernstein coefficients over each span are made exactly ([product]). The curve is where F is nought, in the
 * span's parameters: a level curve, bending there by F's second derivatives across over its gradient's length. Where
 * the two surfaces lie nearly flush, as a bore about the pin it holds, both are small together: F's second derivatives
 * are the two surfaces' bends less each other's, not added, so the curve is proven to bend about as it does, where the
 * two surfaces' bends added over the sine they cross at were hundreds of times more, and a walk along it took
 * thousands of steps a curve. See docs/design/proven-span-bounds.md (stage 3).
 *
 * The parameters are first carried to y = R w, R the Cholesky factor of the span's metric at a piece's middle, in which
 * the surface is an isometry there: the curve's bend in y, κ_y ≤ |F_yy| / |∇_y F|, carries to the surface's own as
 * ((1 + r) κ_y + |S_yy|) / (1 − r)², r the most the surface's derivatives differ from the middle's over the piece.
 */
internal class SplineQuadricBends private constructor(private val spline: BSplineSurface, private val levels: QuadricLevels) {
    private val spans: List<SpanPatch> by lazy { spline.spans }
    private val tree: BoxTree by lazy { BoxTree(spans.map { it.hull() }) }
    private val roots by lazy { arrayOfNulls<CrossingPiece>(spans.size) }
    private val splitOwner = Any()

    /**
     * The boxes of the spline's borders, each side of a span on a side of the surface that is no seam: each the box of
     * that side's points, which the side lies within.
     */
    private val borders: BoxTree by lazy {
        val (fromU, toU) = spans.minOf { it.span.fromU } to spans.maxOf { it.span.toU }
        val (fromV, toV) = spans.minOf { it.span.fromV } to spans.maxOf { it.span.toV }
        val openU = spline.periodU == null
        val openV = spline.periodV == null
        BoxTree(
            spans.flatMap { patch ->
                listOfNotNull(
                    patch.side(true, 0).takeIf { openU && patch.span.fromU == fromU },
                    patch.side(true, patch.degreeU).takeIf { openU && patch.span.toU == toU },
                    patch.side(false, 0).takeIf { openV && patch.span.fromV == fromV },
                    patch.side(false, patch.degreeV).takeIf { openV && patch.span.toV == toV },
                )
            },
        )
    }

    /**
     * A proven bound on how sharply the curve from its point [from] bends at its points within [reach] of [p], [from]
     * among them: the most of the pieces of the spans there that the curve may cross, each halved while its bound is
     * more than [wanted] and it is wider than half the reach; infinite where a piece the curve may cross has no bound,
     * as where the surfaces touch. Past the spline's border the curve runs on along its slope carried on, which no span
     * holds: so infinite where [from] lies past it, or a border comes within the reach, and the curve from [from] may
     * cross it there.
     */
    fun bend(from: Vec3, p: Vec3, reach: Double, wanted: Double): Double {
        stillWanted()
        if (borders.any(p, reach, { false }) { true } || spline.beyond(from) > 0.0) return Double.POSITIVE_INFINITY
        var most = 0.0
        val reachSq = reach * reach
        tree.any(p, reach, { false }) { at ->
            val found = most(root(at), p, reach, reachSq, max(wanted, most))
            if (wanted > 0.0 && found > wanted) {
                most = Double.POSITIVE_INFINITY
                true
            } else {
                most = max(most, found)
                most == Double.POSITIVE_INFINITY
            }
        }
        return most
    }

    /**
     * Whether all of [piece] lies on the quadric's own side where its form is nought on more than the quadric, as a
     * cone's on its other nappe: true where it does, false where none of it does, null where it may lie either side.
     */
    fun onNappe(piece: CrossingPiece): Boolean? {
        val nappe = levels.nappe ?: return true
        val weighted = piece.patch.weighted
        // Each point's x·w, y·w, z·w and w, one after another.
        val stride = 4
        var allPos = true
        var allNeg = true
        var from = 0
        while (from < weighted.size) {
            val h = Homogeneous(weighted[from], weighted[from + 1], weighted[from + 2], weighted[from + stride - 1])
            val v = nappe(h.movedBy(levels.frame))
            if (!(v > 0.0)) allPos = false
            if (!(v < 0.0)) allNeg = false
            if (!allPos && !allNeg) return null
            from += stride
        }
        return allPos
    }

    /** The piece of [patch], a patch of this spline's or of what it carries on to past its border ([slopeStrips]), made anew. */
    fun pieceOf(patch: SpanPatch): CrossingPiece = CrossingPiece.of(patch, levels)

    /** The pieces of the spans whose boxes meet [box], each a whole span, made once and kept for every ask. */
    fun spansMeeting(box: Aabb): List<CrossingPiece> = tree.overlapping(box, 0.0).map(::root)

    /**
     * Lets go of the halves made of its spans' pieces: a search that halved them for itself keeps none of it once done,
     * so what is held between searches is a piece a span.
     */
    fun letGoOfHalves() {
        splits.get().release(splitOwner)
        roots.forEach { it?.letGoOfHalves() }
    }

    /** How many pieces are held, the spans' own and their halves': counted work. */
    fun held(): Int = roots.sumOf { it?.held() ?: 0 }

    private fun root(at: Int): CrossingPiece = roots[at] ?: CrossingPiece.of(spans[at], levels).also { roots[at] = it }

    private fun most(piece: CrossingPiece, p: Vec3, reach: Double, reachSq: Double, wanted: Double): Double = when {
        !piece.crossed || nearestSq(piece.box, p) > reachSq -> 0.0
        piece.lying || piece.bend <= wanted || piece.size <= reach / 2 -> piece.bend
        else -> {
            stillWanted()
            val halves = splits.get().halves(splitOwner, piece) ?: return piece.bend
            val closerFirst = nearestSq(halves[0].box, p) <= nearestSq(halves[1].box, p)
            val firstHalf = if (closerFirst) halves[0] else halves[1]
            val secondHalf = if (closerFirst) halves[1] else halves[0]
            val first = most(firstHalf, p, reach, reachSq, wanted)
            if (first >= piece.bend || (wanted > 0.0 && first > wanted)) {
                piece.bend
            } else {
                min(piece.bend, max(first, most(secondHalf, p, reach, reachSq, max(wanted, first))))
            }
        }
    }

    companion object {
        private data class CrossingsKey(val shape: ShapeRead, val quadric: Surface)

        internal val splits = perThread { SpanSplits() }

        private val crossings = perThread { Recent<CrossingsKey, SplineQuadricBends>(MEETINGS_KEPT) }

        /** The bends of where [first] and [second] meet, where one is a B-spline of positive weights and the other a plane, a cylinder or a sphere. */
        fun of(first: Surface, second: Surface): SplineQuadricBends? {
            val spline = first as? BSplineSurface ?: second as? BSplineSurface
            val quadric = if (spline === first) second else first
            if (spline == null || spline.weights?.any { row -> row.any { it <= 0.0 } } == true) return null
            val memory = crossings.get()
            val key = CrossingsKey(spline.shapeRead, quadric)
            memory[key]?.let { return it }
            return QuadricLevels.of(quadric)?.let { SplineQuadricBends(spline, it) }?.also { memory[key] = it }
        }
    }
}

// Only the current crossing reuses split spans. Its identity holds neither surface.
internal class SpanSplits {
    private var owner: Any? = null
    private val pairs = Recent<ParameterSpan, Array<CrossingPiece>>(MEETINGS_KEPT)

    fun halves(crossing: Any, piece: CrossingPiece): Array<CrossingPiece>? {
        if (owner !== crossing) {
            if (owner != null) pairs.forget()
            owner = crossing
        }
        val span = piece.patch.span
        return pairs[span] ?: piece.splitHalves()?.also { pairs[span] = it }
    }

    fun release(crossing: Any) {
        if (owner === crossing) {
            owner = null
            pairs.forget()
        }
    }
}

/** The box of the points of the patch's side where u ([acrossU]) or v is its [index]-th line of points. */
private fun SpanPatch.side(acrossU: Boolean, index: Int): Aabb {
    val stride = 4
    val across = degreeV + 1
    val count = if (acrossU) across else degreeU + 1
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var minZ = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    var maxZ = Double.NEGATIVE_INFINITY
    for (k in 0 until count) {
        val at = (if (acrossU) index * across + k else k * across + index) * stride
        val w = weighted[at + stride - 1]
        val x = weighted[at] / w
        val y = weighted[at + 1] / w
        val z = weighted[at + 2] / w
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
        if (z < minZ) minZ = z
        if (z > maxZ) maxZ = z
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

/**
 * A plane, a cylinder, a sphere or a cone as an implicit value of homogeneous points in its own frame, [form], nought on
 * it: a plane's height, a round one's squared distance from its axis or centre less its radius squared, a cone's less
 * the square of its radius at the point's height, each times the weights; how large the form of two points can come
 * to, at most the larger of each point's [size]; and for a cone, whose form is nought on both its nappes, its radius at
 * a point's height times the weight, [nappe], above nought on its own nappe only.
 */
internal class QuadricLevels(
    val frame: (Vec3) -> Vec3,
    val form: Form,
    private val sized: (Homogeneous) -> Double,
    val nappe: ((Homogeneous) -> Double)? = null,
    /**
     * For surfaces whose implicit polynomial is built directly rather than via a single quadratic form (a plane of
     * degree (dU, dV) and a torus of degree (4 dU, 4 dV)): F's Bernstein coefficients and their rounding bound.
     */
    val direct: Pair<(List<List<Homogeneous>>) -> Array<DoubleArray>, (List<List<Homogeneous>>) -> Double>? = null,
) {
    /** How large the form of this point and any other can come to, at most the larger of the two. */
    fun size(a: Homogeneous): Double = sized(a)

    companion object {
        fun of(quadric: Surface): QuadricLevels? = when (quadric) {
            is Plane -> plane(quadric)
            is Cylinder -> round(quadric.frame::toLocal, quadric.radius, false)
            is Sphere -> round(quadric.frame::toLocal, quadric.radius, true)
            is Cone -> cone(quadric)
            is Torus -> torus(quadric)
            is Pipe, is Ruled, is BSplineSurface, is OffsetSurface -> null
        }

        /**
         * A plane's implicit value in its own frame is linear in homogeneous coordinates: z(u, v) = w(u, v) * d(u, v),
         * sharing the exact zero set and sign of z * w for positive-weight splines at half the degree in both parameters.
         */
        private fun plane(plane: Plane): QuadricLevels {
            val originReach = abs(plane.frame.origin.x) + abs(plane.frame.origin.y) + abs(plane.frame.origin.z)
            val f = { points: List<List<Homogeneous>> ->
                Array(points.size) { i -> DoubleArray(points[i].size) { j -> points[i][j].z } }
            }
            val rounding = { points: List<List<Homogeneous>> ->
                var size = 0.0
                for (row in points) {
                    for (pt in row) {
                        val reach = abs(pt.x) + abs(pt.y) + abs(pt.z) + originReach * pt.w
                        if (reach > size) size = reach
                    }
                }
                size.ulp * (points.size + points.first().size + 2)
            }
            return QuadricLevels(
                plane.frame::toLocal,
                { a, b -> (a.z * b.w + a.w * b.z) / 2 },
                { a -> a.z * a.z + a.w * a.w },
                null,
                f to rounding,
            )
        }

        private fun round(frame: (Vec3) -> Vec3, radius: Double, ball: Boolean): QuadricLevels {
            val squared = radius * radius
            return QuadricLevels(
                frame,
                { a, b -> a.x * b.x + a.y * b.y + (if (ball) a.z * b.z else 0.0) - squared * a.w * b.w },
                { a -> a.x * a.x + a.y * a.y + (if (ball) a.z * a.z else 0.0) + squared * a.w * a.w },
            )
        }

        /**
         * A torus's, of major radius R and minor r: (x² + y² + z² + (R² − r²) w²)² − 4 R² (x² + y²) w², homogeneous, each
         * square a form of the patch's points ([product]) and their products multiplied out by Bernstein's rule
         * ([bernsteinProduct]). Null where the minor radius reaches the axis, where the implicit value holds the
         * spindle's inner part the torus does not.
         */
        private fun torus(torus: Torus): QuadricLevels? {
            val (big, small) = torus.major to torus.minor
            if (small >= big) return null
            val shift = big * big - small * small
            val around = Form { a, b -> a.x * b.x + a.y * b.y + a.z * b.z + shift * a.w * b.w }
            val axial = Form { a, b -> a.x * b.x + a.y * b.y }
            val weight = Form { a, b -> a.w * b.w }
            val ring = 4 * big * big
            val f = { points: List<List<Homogeneous>> ->
                val a = product(points, around).toTypedArray()
                val b = product(points, axial).toTypedArray()
                val c = product(points, weight).toTypedArray()
                val aa = bernsteinProduct(a, a)
                val bc = bernsteinProduct(b, c)
                Array(aa.size) { i -> DoubleArray(aa[i].size) { j -> aa[i][j] - ring * bc[i][j] } }
            }
            // Each square's coefficients are weighted means of forms no larger than its largest size, each rounded once a
            // term; the products' are weighted means of products of those, rounded once a term again.
            val rounding = { points: List<List<Homogeneous>> ->
                var sizeA = 0.0
                var sizeB = 0.0
                var sizeC = 0.0
                val absShift = abs(shift)
                for (row in points) {
                    for (pt in row) {
                        val xy = pt.x * pt.x + pt.y * pt.y
                        val w2 = pt.w * pt.w
                        val aSize = xy + pt.z * pt.z + absShift * w2
                        if (aSize > sizeA) sizeA = aSize
                        if (xy > sizeB) sizeB = xy
                        if (w2 > sizeC) sizeC = w2
                    }
                }
                val terms = (2 * points.size - 1) * (2 * points.first().size - 1) * (points.size + points.first().size + 2).toDouble()
                val ra = sizeA.ulp * terms
                val rb = sizeB.ulp * terms
                val rc = sizeC.ulp * terms
                val most = sizeA * sizeA + ring * sizeB * sizeC
                (2 * sizeA * ra + ra * ra + ring * (sizeB * rc + sizeC * rb + rb * rc) + most.ulp * terms * terms) * 2
            }
            return QuadricLevels(
                torus.frame::toLocal,
                around,
                { a -> a.x * a.x + a.y * a.y + a.z * a.z + abs(shift) * a.w * a.w },
                null,
                f to rounding,
            )
        }

        /** A cone's: x² + y² less (r + k z)², r its radius at its frame's origin and k its slope, homogeneous. */
        private fun cone(cone: Cone): QuadricLevels {
            val (r, k) = cone.radius to cone.slope
            val at = { a: Homogeneous -> r * a.w + k * a.z }
            return QuadricLevels(cone.frame::toLocal, { a, b -> a.x * b.x + a.y * b.y - at(a) * at(b) }, { a ->
                a.x * a.x + a.y * a.y +
                    at(a) * at(a)
            }, at)
        }
    }
}

/**
 * A piece of a span, [patch], with F's Bernstein coefficients over it, [f], each within [rounding] of the exact: whether
 * the curve may cross it, F's coefficients not all of one sign, and if so the bound on its bend there ([bendOf]),
 * infinite where none holds. Its halves are made the first time a search asks more of it than its own bound answers.
 * Where the spline touches the quadric all along a border of the piece, [f] is F over the square of the distance
 * across to that border ([dividedAt]), [touching]: its sign and its nought within the piece are F's, and it does not
 * vanish along the border where F does.
 */
internal class CrossingPiece(val patch: SpanPatch, val f: Array<DoubleArray>, val rounding: Double, val touching: Boolean = false) {
    val box: Aabb = patch.hull()
    val size: Double
    val crossed: Boolean

    /** Whether every coefficient of [f] is within the rounding of nought: the piece lies on the quadric. */
    val lying: Boolean

    @Volatile
    private var bendFound: Double
    private var halves: Array<CrossingPiece>? = null

    init {
        TracingWork.pieces++
        val dx = box.maxX - box.minX
        val dy = box.maxY - box.minY
        val dz = box.maxZ - box.minZ
        size = sqrt(dx * dx + dy * dy + dz * dz)
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (row in f) {
            for (value in row) {
                if (value < low) low = value
                if (value > high) high = value
            }
        }
        crossed = low <= rounding && high >= -rounding
        lying = max(-low, high) <= rounding
        bendFound = when {
            !crossed -> 0.0
            lying -> Double.POSITIVE_INFINITY
            else -> Double.NaN
        }
    }

    val bend: Double
        get() {
            val found = bendFound
            if (!found.isNaN()) return found
            val computed = bendOf(patch, f, rounding).let { if (it.isNaN()) Double.POSITIVE_INFINITY else it }
            bendFound = computed
            return computed
        }

    /** Lets go of its halves, made again when next asked for. */
    fun letGoOfHalves() {
        halves?.let { HalvesHeld.letGo(it.sumOf(CrossingPiece::held)) }
        halves = null
    }

    /** How many pieces it holds, itself and its halves'. */
    fun held(): Int = 1 + (halves?.sumOf { it.held() } ?: 0)

    /** Its two halves across its longer way, F's coefficients halved with it, without keeping them on this piece. */
    fun splitHalves(): Array<CrossingPiece>? {
        val alongU = patch.netLengths().let { (u, v) -> u >= v }
        return splitAlong(alongU)
    }

    fun splitAlong(alongU: Boolean): Array<CrossingPiece>? {
        val span = patch.span
        val middle = if (alongU) span.middleU else span.middleV
        if (middle <= (if (alongU) span.fromU else span.fromV) || middle >= (if (alongU) span.toU else span.toV)) return null
        val (low, high) = patch.halved(alongU)
        val (lowF, highF) = halvedGrid(f, alongU)
        // Each of de Casteljau's steps rounds each coefficient once more, by no more than the largest's ulp each.
        val more = rounding + f.size.toDouble() * f.first().size * largest(f).ulp
        return arrayOf(CrossingPiece(low, lowF, more, touching), CrossingPiece(high, highF, more, touching))
    }

    /** Its two halves across its longer way, F's coefficients halved with it; null where its span can be halved no further. */
    fun halves(): Array<CrossingPiece>? = halves ?: splitHalves()?.also {
        halves = it
        HalvesHeld.made(it.size)
    }

    /** Whether none of F's coefficients is told below nought, or none above: F keeps one sign, or none is told. */
    val oneSided: Boolean
        get() {
            var hasPos = false
            var hasNeg = false
            for (row in f) {
                for (v in row) {
                    if (v > rounding) hasPos = true
                    if (v < -rounding) hasNeg = true
                    if (hasPos && hasNeg) return false
                }
            }
            return true
        }

    /** Whether F is told above nought at one corner and below nought at another: the curve crosses the piece. */
    val toldAcross: Boolean
        get() {
            val firstRow = f.first()
            val lastRow = f.last()
            val c00 = firstRow.first()
            val c01 = firstRow.last()
            val c10 = lastRow.first()
            val c11 = lastRow.last()
            val hasPos = (c00 > rounding || c01 > rounding).let { it || c10 > rounding || c11 > rounding }
            val hasNeg = (c00 < -rounding || c01 < -rounding).let { it || c10 < -rounding || c11 < -rounding }
            return hasPos && hasNeg
        }

    /**
     * The piece with F divided by the [order]-th power of how far across it lies from its side across u ([acrossU]) or
     * v, at the [high] end or the low, where F vanishes along that side to that order: its coefficients on the side and
     * on the lines beside it, [order] lines in all, within the rounding of nought. F is then that power times a
     * polynomial of [order] degrees less across, raised back to F's degree: within the piece it has F's sign and F's
     * nought, and along the side it no longer vanishes, so the curve that crosses the piece is told apart from the side,
     * however near the side it runs. Null where F does not vanish so along the side, or the piece lies on the quadric
     * all over.
     */
    fun dividedAt(acrossU: Boolean, high: Boolean, order: Int): CrossingPiece? {
        val lines = acrossLines(f, acrossU, high)
        val degree = lines.first().lastIndex
        val vanishes = degree >= order && !lying && lines.all { line -> (0 until order).all { abs(line[degree - it]) <= rounding } }
        if (!vanishes) return null
        val (whole, less) = binomials(degree) to binomials(degree - order)
        val divided = Array(lines.size) { k ->
            var c = DoubleArray(degree - order + 1) { j -> lines[k][j] * whole[j] / less[j] }
            repeat(order) { c = raised(c) }
            c
        }
        val g = fromAcrossLines(divided, acrossU, high)
        // Each coefficient is F's times at most the largest of the binomials' ratios, the last, then averaged.
        val more = rounding * whole[degree - order] + (degree + 1) * largest(g).ulp
        return CrossingPiece(patch, g, more, true)
    }

    companion object {
        fun of(patch: SpanPatch, levels: QuadricLevels): CrossingPiece {
            // Each point's x·w, y·w, z·w and w, one after another.
            val stride = 4
            val points = List(patch.degreeU + 1) { i ->
                List(patch.degreeV + 1) { j ->
                    val k = (i * (patch.degreeV + 1) + j) * stride
                    Homogeneous(
                        patch.weighted[k],
                        patch.weighted[k + 1],
                        patch.weighted[k + 2],
                        patch.weighted[k + stride - 1],
                    ).movedBy(levels.frame)
                }
            }
            levels.direct?.let { (f, rounding) -> return CrossingPiece(patch, f(points), rounding(points)) }
            val f = product(points, levels.form).toTypedArray()
            // Each coefficient is a weighted mean of forms of pairs of points, each term no larger than the largest size.
            val size = points.maxOf { row -> row.maxOf(levels::size) }
            return CrossingPiece(patch, f, size.ulp * f.size * f.first().size * (patch.degreeU + patch.degreeV + 2))
        }
    }
}

/**
 * The bound on how sharply the curve F = 0 bends over [patch]: in y = R w, the level curve's bend κ_y is at most F's
 * second derivatives' largest size over the gradient's least, the gradient at the middle less what the second
 * derivatives can take off it over the piece; carried to the surface by its derivatives' least and most stretch
 * there and its second derivatives' size. Infinite where the derivatives cross to nothing, the stretch may come to
 * nothing, or the gradient may.
 */
private fun bendOf(patch: SpanPatch, f: Array<DoubleArray>, rounding: Double): Double {
    val span = patch.span
    // Worked here and let go: a piece kept for its halves would otherwise hold them all its life.
    val k = Numerators(patch)
    val d = k.atMiddle
    val su = d[1][0]
    val sv = d[0][1]
    val r11 = su.length
    val r12 = if (r11 > 0.0) (su dot sv) / r11 else 0.0
    val r22 = sqrt(max(0.0, (sv dot sv) - r12 * r12))
    if (!(r11 > 0.0 && r22 > 0.0)) return Double.POSITIVE_INFINITY
    val a = 1.0 / r11
    val beta = -r12 / (r11 * r22)
    val c = 1.0 / r22
    val b = abs(beta)
    val hu = (span.toU - span.fromU) / 2
    val hv = (span.toV - span.fromV) / 2
    val lenOff = k.off(null)
    val m20 = d[2][0].length + lenOff[index(2, 0)]
    val m11 = d[1][1].length + lenOff[index(1, 1)]
    val m02 = d[0][2].length + lenOff[index(0, 2)]
    val firstOff = m20 * hu + m11 * hv
    val secondOff = m11 * hu + m02 * hv
    val off = hypot(firstOff * a, firstOff * b + secondOff * c)
    if (!(off < 1.0)) return Double.POSITIVE_INFINITY
    val forms = SecondForms(f, 2 * hu, 2 * hv, rounding)
    return curveBendInY(
        BendFrame(a, beta, c, hypot(r11 * hu + abs(r12) * hv, r22 * hv), off),
        forms,
        m20,
        m11,
        m02,
    )
}

private class BendFrame(val a: Double, val beta: Double, val c: Double, val reach: Double, val off: Double)

private fun curveBendInY(frame: BendFrame, forms: SecondForms, m20: Double, m11: Double, m02: Double): Double {
    val a = frame.a
    val beta = frame.beta
    val c = frame.c
    val b = abs(beta)
    val gu = a * forms.u
    val gv = beta * forms.u + c * forms.v
    val gradientOff = (a + b) * forms.uOff + c * forms.vOff
    val uu = a * a * forms.uu
    val uv = a * (b * forms.uu + c * forms.uv)
    val vv = b * b * forms.uu + 2 * b * c * forms.uv + c * c * forms.vv
    // The largest eigenvalue of the entries' sizes bounds every matrix within them (Perron).
    val hessian = (uu + vv) / 2 + hypot((uu - vv) / 2, uv)
    val gradient = hypot(gu, gv)
    val taken = hessian * frame.reach
    val round = (gradient + taken) * forms.gridUlp
    val drift = forms.uu * forms.hu + forms.uv * forms.hv + forms.uOff
    val errorU = a * drift + round
    val errorV = b * drift + c * (forms.uv * forms.hu + forms.vv * forms.hv + forms.vOff) + round
    val isotropic = gradient - taken - gradientOff - round
    val least = max(isotropic, hypot(max(0.0, abs(gu) - errorU), max(0.0, abs(gv) - errorV)))
    if (!(least > 0.0)) return Double.POSITIVE_INFINITY
    val stray = taken + gradientOff + round
    val t1 = min(1.0, (abs(gv) + min(stray, errorV)) / least)
    val t2 = min(1.0, (abs(gu) + min(stray, errorU)) / least)
    val wu = a * t1 + b * t2
    val wv = c * t2
    val second = m20 * wu * wu + 2 * m11 * wu * wv + m02 * wv * wv
    val along = min(hessian, uu * t1 * t1 + 2 * uv * t1 * t2 + vv * t2 * t2)
    val bend = ((1.0 + frame.off) * along / least + second) / ((1.0 - frame.off) * (1.0 - frame.off))
    return if (isotropic <= 0.0 && along >= hessian) Double.POSITIVE_INFINITY else bend * (1.0 + forms.gridUlp)
}

/**
 * F's first derivatives at a piece's middle, [u] and [v], each within [uOff] and [vOff]; and its second derivatives'
 * largest sizes over the piece, [uu], [uv] and [vv], from their Bernstein coefficients, F's own [f] over a piece [wideU]
 * by [wideV], each within [rounding].
 */
private class SecondForms(f: Array<DoubleArray>, wideU: Double, wideV: Double, rounding: Double) {
    val hu: Double = wideU / 2
    val hv: Double = wideV / 2
    val gridUlp: Double = f.size * f.first().size * 1.0.ulp
    val u: Double
    val v: Double
    val uOff: Double
    val vOff: Double
    val uu: Double
    val uv: Double
    val vv: Double

    init {
        val p = f.lastIndex
        val q = f.first().lastIndex
        val du = p / wideU
        val dv = q / wideV
        val bp = binomials(p)
        val bq = binomials(q)
        val scaleU = 1.0 / pow2(p)
        val scaleV = 1.0 / pow2(q)
        u = if (p == 0) 0.0 else du * diffMiddleU(f, p, q, bq, scaleV)
        v = if (q == 0) 0.0 else dv * diffMiddleV(f, p, q, bp, scaleU)
        uOff = 2 * rounding * du * (1.0 + f.size * 1.0.ulp)
        vOff = 2 * rounding * dv * (1.0 + f.size * 1.0.ulp)
        var most = 0.0
        var mostAcross = 0.0
        var mostV = 0.0
        for (i in 0..p) {
            val row = f[i]
            val next = if (i + 1 <= p) f[i + 1] else null
            val next2 = if (i + 2 <= p) f[i + 2] else null
            for (j in 0..q) {
                if (next != null && next2 != null) most = max(most, abs(next2[j] - 2 * next[j] + row[j]))
                if (next != null && j + 1 <= q) mostAcross = max(mostAcross, abs(next[j + 1] - next[j] - row[j + 1] + row[j]))
                if (j + 2 <= q) mostV = max(mostV, abs(row[j + 2] - 2 * row[j + 1] + row[j]))
            }
        }
        val grown = 1.0 + f.size * f.first().size * 1.0.ulp
        uu = p * (p - 1) / (wideU * wideU) * (most + 2 * 2 * rounding) * grown
        uv = du * dv * (mostAcross + 2 * 2 * rounding) * grown
        vv = q * (q - 1) / (wideV * wideV) * (mostV + 2 * 2 * rounding) * grown
    }
}

private fun pow2(n: Int): Double {
    var v = 1.0
    repeat(n) { v *= 2.0 }
    return v
}

/** Midpoint value of the u-forward-difference grid `f[i+1][j] - f[i][j]` in O(p*q) without intermediate 2D allocations. */
private fun diffMiddleU(f: Array<DoubleArray>, p: Int, q: Int, bq: DoubleArray, scaleV: Double): Double {
    val bp1 = binomials(p - 1)
    var prev = 0.0
    var sum = 0.0
    for (i in 0..p) {
        val row = f[i]
        var mid = 0.0
        for (j in 0..q) mid += bq[j] * row[j]
        mid *= scaleV
        if (i > 0) sum += bp1[i - 1] * (mid - prev)
        prev = mid
    }
    return sum / pow2(p - 1)
}

/** Midpoint value of the v-forward-difference grid `f[i][j+1] - f[i][j]` in O(p*q) without intermediate 2D allocations. */
private fun diffMiddleV(f: Array<DoubleArray>, p: Int, q: Int, bp: DoubleArray, scaleU: Double): Double {
    val bq1 = binomials(q - 1)
    var prev = 0.0
    var sum = 0.0
    for (j in 0..q) {
        var mid = 0.0
        for (i in 0..p) mid += bp[i] * f[i][j]
        mid *= scaleU
        if (j > 0) sum += bq1[j - 1] * (mid - prev)
        prev = mid
    }
    return sum / pow2(q - 1)
}

/**
 * The Bernstein coefficients of the product of two polynomials over one patch, by theirs [a] and [b]: of degrees (m, n)
 * and (p, q), the product's (m + p, n + q), each coefficient the sum of the pairs' products weighted by their binomials
 * over the product's.
 */
internal fun bernsteinProduct(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> {
    val m = a.lastIndex
    val n = a.first().lastIndex
    val p = b.lastIndex
    val q = b.first().lastIndex
    val bm = binomials(m)
    val bn = binomials(n)
    val bp = binomials(p)
    val bq = binomials(q)
    val bu = binomials(m + p)
    val bv = binomials(n + q)
    val sharesV = Array(n + q + 1) { l ->
        val lo = maxOf(0, l - q)
        val hi = minOf(n, l)
        val inv = 1.0 / bv[l]
        DoubleArray(hi - lo + 1) { idx ->
            val j = lo + idx
            bn[j] * bq[l - j] * inv
        }
    }
    return Array(m + p + 1) { k ->
        val loU = maxOf(0, k - p)
        val hiU = minOf(m, k)
        val invU = 1.0 / bu[k]
        DoubleArray(n + q + 1) { l ->
            val loV = maxOf(0, l - q)
            val hiV = minOf(n, l)
            val shareV = sharesV[l]
            var sum = 0.0
            for (i in loU..hiU) {
                val rowA = a[i]
                val rowB = b[k - i]
                var across = 0.0
                for (j in loV..hiV) across += shareV[j - loV] * rowA[j] * rowB[l - j]
                sum += bm[i] * bp[k - i] * invU * across
            }
            sum
        }
    }
}

/** A patch's Bernstein coefficients halved at the middle of u ([alongU]) or of v, by de Casteljau's steps: each half's. */
private fun halvedGrid(f: Array<DoubleArray>, alongU: Boolean): Pair<Array<DoubleArray>, Array<DoubleArray>> {
    val rows = f.size
    val columns = f.first().size
    val low = Array(rows) { DoubleArray(columns) }
    val high = Array(rows) { DoubleArray(columns) }
    val count = if (alongU) rows else columns
    val work = evaluationScratch(count)
    for (line in 0 until if (alongU) columns else rows) {
        for (k in 0 until count) work[k] = if (alongU) f[k][line] else f[line][k]
        // De Casteljau's triangle: its left side the low half's, its right side read backwards the high half's.
        for (k in 0 until count) {
            if (alongU) low[k][line] = work[0] else low[line][k] = work[0]
            val last = count - 1 - k
            if (alongU) high[last][line] = work[last] else high[line][last] = work[last]
            for (n in 0 until last) work[n] = (work[n] + work[n + 1]) / 2
        }
    }
    return low to high
}

/**
 * A patch's Bernstein coefficients [f] as lines across u ([acrossU]) or v, one for each coefficient along the other
 * way, each from the side opposite the [high] end or the low to that side.
 */
private fun acrossLines(f: Array<DoubleArray>, acrossU: Boolean, high: Boolean): Array<DoubleArray> {
    val last = if (acrossU) f.lastIndex else f.first().lastIndex
    val turned = { k: Int -> if (high) k else last - k }
    return if (acrossU) {
        Array(f.first().size) { j -> DoubleArray(last + 1) { k -> f[turned(k)][j] } }
    } else {
        Array(f.size) { i -> DoubleArray(last + 1) { k -> f[i][turned(k)] } }
    }
}

/** The patch's own grid of Bernstein coefficients from its [lines] across ([acrossLines]). */
private fun fromAcrossLines(lines: Array<DoubleArray>, acrossU: Boolean, high: Boolean): Array<DoubleArray> {
    val last = lines.first().lastIndex
    val turned = { k: Int -> if (high) k else last - k }
    return if (acrossU) {
        Array(last + 1) { i -> DoubleArray(lines.size) { j -> lines[j][turned(i)] } }
    } else {
        Array(lines.size) { i -> DoubleArray(last + 1) { j -> lines[i][turned(j)] } }
    }
}

/** A polynomial's Bernstein coefficients [c] raised one degree: the same polynomial. */
private fun raised(c: DoubleArray): DoubleArray {
    val n = c.size
    return DoubleArray(n + 1) { j ->
        when (j) {
            0 -> c.first()
            n -> c.last()
            else -> c[j - 1] * j / n + c[j] * (n - j) / n
        }
    }
}

private fun largest(f: Array<DoubleArray>): Double = f.maxOf { row -> row.maxOf { abs(it) } }

/** Squared distance from [p] to the nearest point of [box]: nothing inside it. */
private fun nearestSq(box: Aabb, p: Vec3): Double {
    val x = maxOf(box.minX - p.x, 0.0, p.x - box.maxX)
    val y = maxOf(box.minY - p.y, 0.0, p.y - box.maxY)
    val z = maxOf(box.minZ - p.z, 0.0, p.z - box.maxZ)
    return x * x + y * y + z * z
}

/**
 * How many halves of crossing pieces the calling thread holds now, and the most it held at once since [fromNow]: counted
 * memory, as [TracingWork] counts work. Read between two points of one thread's work.
 */
internal object HalvesHeld {
    private class Count {
        var now = 0L
        var most = 0L
        var held = 0L
    }

    private val count = perThread { Count() }

    /** The most held at once since [fromNow], past what was held then: what earlier work on the thread still holds is not counted. */
    val most: Long get() = count.get().let { it.most - it.held }

    fun made(pieces: Int) {
        val it = count.get()
        it.now += pieces
        it.most = max(it.most, it.now)
    }

    fun letGo(pieces: Int) {
        count.get().now -= pieces
    }

    /** Counts the most held at once anew from what is held now. */
    fun fromNow() {
        count.get().let {
            it.held = it.now
            it.most = it.now
        }
    }
}
