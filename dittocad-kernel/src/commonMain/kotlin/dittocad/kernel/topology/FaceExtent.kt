package dittocad.kernel.topology

import dittocad.kernel.geometry.ARC_PER_CHORD
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.highestAlong
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.ruled
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * A box holding the whole face: its bounds ([around]), or for a pipe's face those grown by its widest ball and brought in
 * to the face where its reach is known ([spanAlong]). A file's face whose edges stray off its surface reaches that much
 * past them ([Face.reach]): a cylinder's fitted edges 1.6 µm inside its bulge leave the bulge outside their box.
 */
internal fun extentOf(face: Face, around: Aabb = face.bounds): Aabb = with(face) {
    when (val shape = surface) {
        is Plane, is Cylinder, is Cone, is Ruled, is Sphere, is Torus ->
            reach.takeIf { it > 0.0 }?.let(around::grown) ?: around
        is BSplineSurface -> splineExtent(shape, around, 0.0)
        is OffsetSurface -> splineExtent(shape.base, around, abs(shape.distance))
        is Pipe -> {
            val widest = edges.flatMap { edge -> listOf(edge.start, edge.end, (edge.start + edge.end) / 2).map(edge.curve::point) }
                .maxOf { shape.radiusAt(shape.spine.parameter(it)) }
            val swollen = Vec3(widest, widest, widest).let { swell -> Aabb(around.min - swell * 2.0, around.max + swell * 2.0) }
            val loose = pipeBox(shape)?.intersection(swollen) ?: swollen
            closeBox(loose).intersection(loose)
        }
    }
}

private fun Face.splineExtent(base: BSplineSurface, around: Aabb, offset: Double): Aabb {
    val ruled = offset == 0.0 && base.ruled
    val baseBox = if (isWhole || ruled || rim.held != null) {
        around
    } else {
        val (low, high) = rim.reach
        val stepV = rim.spanStep.y
        val patch = base.boxOver(low.x, high.x, low.y - stepV, high.y + stepV)
        if (patch == null) {
            around
        } else {
            val swell = offset + rim.past
            val covered = if (swell > 0.0) patch.grown(swell) else patch
            val edgeBox = edges.map(Edge::box).reduce(Aabb::union)
            edgeBox.union(covered).intersection(around)
        }
    }
    return reach.takeIf { it > 0.0 }?.let(baseBox::grown) ?: baseBox
}

/**
 * A box holding a pipe's face: each of its points lies on the ball about the spine at its u, so within the spine's box
 * over the face's span of u grown by the widest ball there. The spine's box is that of points along it, each piece
 * grown by as far as an arc bending no more than the spine does strays from its chord. The box of the face's edges
 * grown by twice its widest ball holds it too, but reaches across to faces of other pipes beside it: a rim's eased
 * fillet at one end of an edge and the one at its other end, a shell's hollow moved in under both, have boxes that met
 * and were searched for curves where their surfaces carried on past the faces touch. Null round a closed spine or one
 * of unknown bend.
 */
private fun Face.pipeBox(pipe: Pipe): Aabb? {
    val spine = pipe.spine
    val bend = spine.curvatureBound()
    if (spine.period != null || !bend.isFinite()) return null
    val (from, to) = spanOf(pipe)
    val along = (0..PIPE_SPINE_SAMPLES).map { spine.point(from + (to - from) * it / PIPE_SPINE_SAMPLES) }
    val stray = along.zipWithNext().maxOf { (a, b) -> (a.distanceTo(b) * ARC_PER_CHORD).let { bend * it * it / 8 } }
    val widest = maxOf(pipe.radiusAt(from), pipe.radiusAt(to), pipe.law?.largest ?: 0.0)
    return Aabb.of(along).grown(widest + stray)
}

/**
 * Whether the face's [extent] reaches no further than the face itself does along each axis, and its reach along any
 * other is known ([spanAlong]): on a surface met by formulas, a ruled surface, or a pipe of one radius.
 */
internal val Face.closelyBoxed: Boolean get() = surface.let { !it.isSearched || it is Ruled || (it is Pipe && !it.varies) }

/**
 * How far along [axis], a unit direction, the face reaches either way. A face is highest and lowest along an axis on its
 * edges or where its normal lies along the axis: nowhere else on a plane, a cylinder or a ruled surface, whose points
 * of a normal along any axis run on in a line to the edges at one height; at a cone's apex, a sphere's two poles about
 * the axis and a torus's turning points; and on a pipe of one radius at its [crests]. Null where that is not known but
 * by a search of the face.
 */
internal fun Face.spanAlong(axis: Vec3): ClosedFloatingPointRange<Double>? {
    val crests = knownTurns(axis) ?: return null
    val bounds = if (axis in AXES) axisBoundsAlong(axis) else tiltedBoundsAlong(axis)
    var low = bounds.first
    var high = bounds.second
    for (crest in crests) {
        val h = crest dot axis
        if ((h < low || h > high) && locate(crest, Tolerance.DEFAULT) != Containment.OUTSIDE) {
            low = min(low, h)
            high = max(high, h)
        }
    }
    return if (low > high) null else (low - reach)..(high + reach)
}

private fun Face.axisBoundsAlong(axis: Vec3): Pair<Double, Double> {
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    for (edge in edges) {
        val b = edge.bounds
        low = min(low, minAlong(b, axis))
        high = max(high, maxAlong(b, axis))
    }
    return low to high
}

private fun Face.tiltedBoundsAlong(axis: Vec3): Pair<Double, Double> {
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    for (edge in edges) {
        val a = edge.startVertex.position dot axis
        val b = edge.endVertex.position dot axis
        low = min(low, min(a, b))
        high = max(high, max(a, b))
    }
    for (edge in edges) {
        if (edge.curve is Line) continue
        val b = edge.box
        if (minAlong(b, axis) >= low && maxAlong(b, axis) <= high) continue
        for (t in edge.outermostAlong(axis)) {
            val h = edge.curve.point(t) dot axis
            low = min(low, h)
            high = max(high, h)
        }
    }
    return low to high
}

private fun Edge.outermostAlong(axis: Vec3): List<Double> = when (val shape = curve) {
    is IntersectionCurve -> shape.outermost(listOf(axis), start, end)
    else -> extremes(axis)
}

private fun minAlong(box: Aabb, axis: Vec3): Double = (if (axis.x >= 0.0) box.minX else box.maxX) * axis.x +
    (if (axis.y >= 0.0) box.minY else box.maxY) * axis.y +
    (if (axis.z >= 0.0) box.minZ else box.maxZ) * axis.z

private fun maxAlong(box: Aabb, axis: Vec3): Double = (if (axis.x >= 0.0) box.maxX else box.minX) * axis.x +
    (if (axis.y >= 0.0) box.maxY else box.minY) * axis.y +
    (if (axis.z >= 0.0) box.maxZ else box.minZ) * axis.z

/**
 * Whether the face and [other] reach apart along [axis], a unit direction: their spans ([spanAlong]) overlapping by no
 * more than [tolerance], each longer than that. Null where either span is not known. Of the edges whose boxes reach past
 * what the faces' corners and turns already span, only those that may yet change the answer are searched for their
 * extremes, first those reaching toward the other face: two faces a little apart each search only their near sides, and
 * two that overlap at their corners search none.
 */
internal fun Face.apartAlong(other: Face, axis: Vec3, tolerance: Double): Boolean? {
    val crests = knownTurns(axis) ?: return null
    val otherCrests = other.knownTurns(axis) ?: return null
    return if (firstLoopsOverlap(other, axis, tolerance)) {
        false
    } else {
        val one = SpanSearch.of(this, axis, crests)
        val two = SpanSearch.of(other, axis, otherCrests)
        if (one == null || two == null) null else spansApart(one, two, tolerance)
    }
}

internal fun Face.apartAtRuling(other: Face, tolerance: Double): Boolean {
    val tube = surface as? Cylinder ?: return false
    val wall = other.surface as? OffsetSurface ?: return false
    if (!wall.extruded || loops.size != 1 || other.loops.size != 1) return false
    return edges.any { edge ->
        val line = edge.curve as? Line ?: return@any false
        val axis = tube.frame.z cross (line.origin - tube.frame.origin)
        if (axis.length <= tolerance) return@any false
        val along = axis.normalized()
        val first = SpanSearch.of(this, along, emptyList()) ?: return@any false
        val second = SpanSearch.of(other, along, emptyList()) ?: return@any false
        spansApart(first, second, tolerance)
    }
}

private fun Face.firstLoopsOverlap(other: Face, axis: Vec3, tolerance: Double): Boolean {
    if (axis in AXES || (loops.size <= 1 && other.loops.size <= 1)) return false
    val a = firstLoopSpan(axis)
    val b = other.firstLoopSpan(axis)
    return a != null && b != null && overlapOf(a, b) > tolerance
}

private fun spansApart(one: SpanSearch, two: SpanSearch, tolerance: Double): Boolean {
    while (true) {
        if (overlapOf(one.known, two.known) > tolerance) return false
        val sure = overlapOf(one.most, two.most) <= tolerance
        val long = one.known.length > tolerance && two.known.length > tolerance
        if ((sure && long) || !searchedFurther(one, two, sure)) return sure && long
    }
}

// Overlap witnessed on any one loop still holds after every other loop and curve extreme is included.
private fun Face.firstLoopSpan(axis: Vec3): ClosedFloatingPointRange<Double>? {
    val boundary = loops.firstOrNull()?.coedges?.takeIf { it.isNotEmpty() } ?: return null
    val heights = boundary.map { it.startVertex.position dot axis }
    return heights.min()..heights.max()
}

/** Searches one more edge of either face: one reaching toward the other where the faces may yet overlap, first. */
private fun searchedFurther(one: SpanSearch, two: SpanSearch, sure: Boolean): Boolean {
    val (lower, upper) = if (one.known.middle <= two.known.middle) one to two else two to one
    return (!sure && (lower.searchUp() || upper.searchDown())) || one.searchFurthest() || two.searchFurthest()
}

private fun overlapOf(a: ClosedFloatingPointRange<Double>, b: ClosedFloatingPointRange<Double>): Double =
    minOf(a.endInclusive, b.endInclusive) - maxOf(a.start, b.start)

private val ClosedFloatingPointRange<Double>.length get() = endInclusive - start

private val ClosedFloatingPointRange<Double>.middle get() = (start + endInclusive) / 2

/**
 * A face's span along [axis] as far as it is searched: [known] from its corners, its own turns and the extremes of the
 * edges searched, and at [most] as far as the boxes of the edges not yet searched reach past that. Along an axis of the
 * box an edge's kept bounds hold its highest and lowest points, measured once for every face it bounds, and no edge is
 * searched; off them an edge whose box stays within [known] has no extreme past it, and its curve is not searched.
 */
private class SpanSearch(
    private val axis: Vec3,
    private var low: Double,
    private var high: Double,
    edges: List<Edge>,
    private val reach: Double,
) {
    private val pending by lazy(LazyThreadSafetyMode.NONE) {
        edges.mapNotNullTo(ArrayList()) { edge ->
            if (edge.curve is Line) return@mapNotNullTo null
            val box = edge.box
            val bottom = minAlong(box, axis)
            val top = maxAlong(box, axis)
            if (bottom < low || top > high) edge to (bottom..top) else null
        }
    }

    val known: ClosedFloatingPointRange<Double> get() = (low - reach)..(high + reach)

    val most: ClosedFloatingPointRange<Double>
        get() {
            var bottom = low
            var top = high
            for (i in pending.indices) {
                val span = pending[i].second
                if (span.start < bottom) bottom = span.start
                if (span.endInclusive > top) top = span.endInclusive
            }
            return (bottom - reach)..(top + reach)
        }

    /** Searches the edge whose box reaches furthest above [known]; false where none does. */
    fun searchUp(): Boolean {
        var best = -1
        var bestTop = high
        for (i in pending.indices) {
            val top = pending[i].second.endInclusive
            if (top > bestTop) {
                bestTop = top
                best = i
            }
        }
        return searchAt(best)
    }

    /** Searches the edge whose box reaches furthest below [known]; false where none does. */
    fun searchDown(): Boolean {
        var best = -1
        var bestBottom = low
        for (i in pending.indices) {
            val bottom = pending[i].second.start
            if (bottom < bestBottom) {
                bestBottom = bottom
                best = i
            }
        }
        return searchAt(best)
    }

    /** Searches the edge whose box is longest along the axis, as it most likely holds the furthest; false where none is left. */
    fun searchFurthest(): Boolean {
        if (pending.isEmpty()) return false
        var best = 0
        var bestLen = pending[0].second.length
        for (i in 1 until pending.size) {
            val len = pending[i].second.length
            if (len > bestLen) {
                bestLen = len
                best = i
            }
        }
        return searchAt(best)
    }

    private fun searchAt(index: Int): Boolean {
        if (index < 0) return false
        val edge = pending.removeAt(index).first
        for (t in edge.outermostAlong(axis)) {
            val height = edge.curve.point(t) dot axis
            if (height < low) low = height
            if (height > high) high = height
        }
        prune(pending)
        return true
    }

    private fun prune(edges: MutableList<Pair<Edge, ClosedFloatingPointRange<Double>>>) {
        edges.removeAll { (_, span) -> span.start >= low && span.endInclusive <= high }
    }

    companion object {
        fun of(face: Face, axis: Vec3, crests: List<Vec3>): SpanSearch? {
            var low = Double.POSITIVE_INFINITY
            var high = Double.NEGATIVE_INFINITY
            for (crest in crests) {
                if (face.locate(crest, Tolerance.DEFAULT) != Containment.OUTSIDE) {
                    val h = crest dot axis
                    if (h < low) low = h
                    if (h > high) high = h
                }
            }
            val edges = face.edges
            if (axis in AXES) {
                for (edge in edges) {
                    val b = edge.bounds
                    low = min(low, minAlong(b, axis))
                    high = max(high, maxAlong(b, axis))
                }
                return if (low <= high) SpanSearch(axis, low, high, emptyList(), face.reach) else null
            }
            for (edge in edges) {
                val a = edge.startVertex.position dot axis
                val b = edge.endVertex.position dot axis
                low = min(low, min(a, b))
                high = max(high, max(a, b))
            }
            return if (low <= high) SpanSearch(axis, low, high, edges, face.reach) else null
        }
    }
}

/** Where the face's surface turns back along [axis] by formula ([spanAlong]), inside the face or not; null where only a search finds it. */
private fun Face.knownTurns(axis: Vec3): List<Vec3>? = when (val shape = surface) {
    is Plane, is Cylinder, is Ruled -> emptyList()
    is Cone -> shape.ends().map { it.point }
    is Sphere -> listOf(shape.frame.origin + axis * shape.radius, shape.frame.origin - axis * shape.radius)
    is Torus -> shape.turningPoints(axis)
    is Pipe -> crests(shape, axis)
    is BSplineSurface, is OffsetSurface -> null
}

/**
 * The points inside the face where it turns back along [axis], a unit direction, as [spanAlong] lists them; on a
 * B-spline its highest and lowest points along it, found to within [within] ([highestAlong]), each inside the face at
 * [tolerance]. A face that turns where neither finds it lists none there.
 */
internal fun Face.turnsAlong(axis: Vec3, within: Double, tolerance: Tolerance): List<Vec3> {
    val shape = surface
    val turns = knownTurns(axis) ?: if (shape is BSplineSurface) {
        listOf(shape.highestAlong(axis, within), shape.highestAlong(-axis, within))
    } else {
        emptyList()
    }
    return turns.filter { locate(it, tolerance) != Containment.OUTSIDE }
}

/**
 * The points of a pipe of one radius where its normal lies along [axis]: its normals are square to the spine, each
 * from the spine's point out to the surface, so they lie at a turn of the spine's height along the axis, the radius
 * either way along it, over the face's span of the spine. Null where the pipe's radius varies, its normals leaning
 * along the spine, or its spine may run level along the axis over a stretch, as one in a plane square to it does, and
 * turns nowhere that can be listed.
 */
private fun Face.crests(pipe: Pipe, axis: Vec3): List<Vec3>? {
    if (pipe.varies) return null
    val spine = pipe.spine
    val (from, to) = spine.period?.let { 0.0 to it } ?: spanOf(pipe)
    val rises = (0..PIPE_SPINE_SAMPLES).map { k ->
        abs(spine.derivative(from + (to - from) * k / PIPE_SPINE_SAMPLES).normalized() dot axis)
    }
    if (rises.zipWithNext().any { (a, b) -> a <= LEVEL && b <= LEVEL }) return null
    return spine.extremes(axis, from, to).flatMap { u ->
        spine.point(u).let { centre -> listOf(centre + axis * pipe.radius, centre - axis * pipe.radius) }
    }
}

/** A box holding a pipe's face, no larger along each axis than the face where its reach along it is known ([spanAlong]), else [loose]'s. */
private fun Face.closeBox(loose: Aabb): Aabb = AXES.fold(loose) { box, axis ->
    spanAlong(axis)?.let { span ->
        Aabb(box.min + axis * (span.start - (box.min dot axis)), box.max + axis * (span.endInclusive - (box.max dot axis)))
    } ?: box
}

/** The pipe's span of u over the face, from points along its edges. */
private fun Face.spanOf(pipe: Pipe): Pair<Double, Double> = edges.flatMap { edge ->
    (0..PIPE_EDGE_SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / PIPE_EDGE_SAMPLES) }
}.map { pipe.parameters(it).x }.let { it.min() to it.max() }

/** The share along an axis below which a spine's tangent is taken as level with it. */
private const val LEVEL = 1e-9

/** Points along each edge of a pipe's face its span of u is taken over, and along the spine over that span. */
private const val PIPE_EDGE_SAMPLES = 8
private const val PIPE_SPINE_SAMPLES = 32

/** Where the torus turns back along [axis]: its highest and lowest points along it and the two saddles between. */
internal fun Torus.turningPoints(axis: Vec3): List<Vec3> {
    val along = axis dot frame.z
    val across = axis - frame.z * along
    val u = atan2(across dot frame.y, across dot frame.x)
    val v = atan2(along, across.length)
    return listOf(Vec2(u, v), Vec2(u, v + PI), Vec2(u + PI, PI - v), Vec2(u + PI, -v)).map(::point)
}

/**
 * A box [this] edge keeps within: a traced curve's knots' box grown by how far it may lie off their chords
 * ([IntersectionCurve.boxOver]), closed ones too, where its tight [Edge.bounds] are a search along it for each axis;
 * any other's own bounds.
 */
internal val Edge.box: Aabb
    get() = boxKept ?: ((curve as? IntersectionCurve)?.takeIf { start <= end }?.boxOver(start..end) ?: bounds).also { boxKept = it }

/**
 * Whether [this] edge comes within [margin] of a box: where its curve is a line, a circle or an ellipse, whose pieces'
 * boxes are told in closed form and shrink to their points ([boxOver]), by halving its parameters while a piece's box
 * meets the box without lying within it, down to pieces no wider than [margin]; otherwise by its own [box]. A long edge
 * whose box holds many small things passes near few of them, as a round plate's rim does its holes. Each piece's box
 * is worked out once for every box asked, as a box tree's nodes are asked going down it.
 */
internal fun Edge.reaching(margin: Double): (Aabb) -> Boolean {
    val whole = box
    val edgeCurve = curve
    if (edgeCurve is Line) {
        val origin = edgeCurve.point(minOf(start, end))
        val length = abs(end - start) * edgeCurve.direction.length
        val direction = edgeCurve.direction.normalized()
        return { box -> whole.overlaps(box, margin) && box.meetsSegment(origin, direction, length, margin) }
    }
    if (!edgeCurve.halvedInBoxes) return { whole.overlaps(it, margin) }
    val root = Piece(edgeCurve, minOf(start, end), maxOf(start, end))
    return { box ->
        if (!whole.overlaps(box, margin)) {
            false
        } else {
            val near = box.grown(margin)
            whole.within(near) || root.meets(near, margin)
        }
    }
}

/** A piece of a curve from [from] to [to], its box and its halves worked out when first asked. */
private class Piece(private val curve: Curve, private val from: Double, private val to: Double) {
    private val box: Aabb by lazy(LazyThreadSafetyMode.NONE) {
        checkNotNull(curve.boxOver(from..to)) { "a line's, a circle's and an ellipse's pieces have boxes" }
    }
    private val low: Piece by lazy(LazyThreadSafetyMode.NONE) { Piece(curve, from, (from + to) / 2) }
    private val high: Piece by lazy(LazyThreadSafetyMode.NONE) { Piece(curve, (from + to) / 2, to) }

    fun meets(near: Aabb, margin: Double): Boolean = box.overlaps(near) &&
        (box.within(near) || box.size.length <= margin || low.meets(near, margin) || high.meets(near, margin))
}

/** Whether this curve's pieces have boxes told in closed form that shrink to their points as they are halved ([boxOver]). */
internal val Curve.halvedInBoxes: Boolean get() = this is Line || this is Circle || this is Ellipse

private fun Aabb.within(other: Aabb): Boolean = minX >= other.minX && minY >= other.minY && minZ >= other.minZ &&
    maxX <= other.maxX && maxY <= other.maxY && maxZ <= other.maxZ

/** A box the face keeps within, from its edges' [box]es as [Face.bounds] is from their bounds: no edge searched along. */
internal val Face.box: Aabb
    get() = boxKept ?: (if (tiled) bounds else boxFrom(edges.map { it.box }.reduce(Aabb::union))).also { boxKept = it }
