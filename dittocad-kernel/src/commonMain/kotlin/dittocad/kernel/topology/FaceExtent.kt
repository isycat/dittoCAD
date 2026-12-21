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
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.highestAlong
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * A box holding the whole face: its bounds ([around]), or for a pipe's face those grown by its widest ball and brought in to the
 * face where its reach is known ([spanAlong]), and for a set-back corner's its patch's own box. A file's face whose edges stray off its surface reaches that much past them
 * ([Face.reach]): a cylinder's fitted edges 1.6 µm inside its bulge leave the bulge outside their box.
 */
internal fun extentOf(face: Face, around: Aabb = face.bounds): Aabb = with(face) {
    when (val shape = surface) {
        is Plane, is Cylinder, is Cone, is Ruled, is Sphere, is Torus, is BSplineSurface, is OffsetSurface ->
            reach.takeIf { it > 0.0 }?.let(around::grown) ?: around
        is Pipe -> {
            val widest = edges.flatMap { edge -> listOf(edge.start, edge.end, (edge.start + edge.end) / 2).map(edge.curve::point) }
                .maxOf { shape.radiusAt(shape.spine.parameter(it)) }
            val swollen = Vec3(widest, widest, widest).let { swell -> Aabb(around.min - swell * 2.0, around.max + swell * 2.0) }
            val loose = pipeBox(shape)?.intersection(swollen) ?: swollen
            closeBox(loose).intersection(loose)
        }
        is SetbackPatch -> shape.box
    }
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
internal fun Face.spanAlong(axis: Vec3): ClosedFloatingPointRange<Double>? = SpanSearch.of(this, axis)?.let { span ->
    while (span.searchFurthest()) Unit
    span.known
}

/**
 * Whether the face and [other] reach apart along [axis], a unit direction: their spans ([spanAlong]) overlapping by no
 * more than [tolerance], each longer than that. Null where either span is not known. Of the edges whose boxes reach past
 * what the faces' corners and turns already span, only those that may yet change the answer are searched for their
 * extremes, first those reaching toward the other face: two faces a little apart each search only their near sides, and
 * two that overlap at their corners search none.
 */
internal fun Face.apartAlong(other: Face, axis: Vec3, tolerance: Double): Boolean? {
    val one = SpanSearch.of(this, axis) ?: return null
    val two = SpanSearch.of(other, axis) ?: return null
    while (true) {
        if (overlapOf(one.known, two.known) > tolerance) return false
        val sure = overlapOf(one.most, two.most) <= tolerance
        val long = one.known.length > tolerance && two.known.length > tolerance
        if ((sure && long) || !searchedFurther(one, two, sure)) return sure && long
    }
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
private class SpanSearch(private val axis: Vec3, heights: List<Double>, edges: List<Edge>, private val reach: Double) {
    private var low = heights.min()
    private var high = heights.max()
    private val pending = edges.map { it to it.bounds.spanAlong(axis) }.toMutableList().also { prune(it) }

    val known: ClosedFloatingPointRange<Double> get() = (low - reach)..(high + reach)

    val most: ClosedFloatingPointRange<Double>
        get() {
            val bottom = minOf(low, pending.minOfOrNull { it.second.start } ?: low)
            val top = maxOf(high, pending.maxOfOrNull { it.second.endInclusive } ?: high)
            return (bottom - reach)..(top + reach)
        }

    /** Searches the edge whose box reaches furthest above [known]; false where none does. */
    fun searchUp(): Boolean = search(pending.filter { it.second.endInclusive > high }.maxByOrNull { it.second.endInclusive })

    /** Searches the edge whose box reaches furthest below [known]; false where none does. */
    fun searchDown(): Boolean = search(pending.filter { it.second.start < low }.minByOrNull { it.second.start })

    /** Searches the edge whose box is longest along the axis, as it most likely holds the furthest; false where none is left. */
    fun searchFurthest(): Boolean = search(pending.maxByOrNull { it.second.length })

    private fun search(next: Pair<Edge, ClosedFloatingPointRange<Double>>?): Boolean {
        val edge = next?.first ?: return false
        pending.remove(next)
        edge.extremes(axis).forEach { t ->
            val height = edge.curve.point(t) dot axis
            low = minOf(low, height)
            high = maxOf(high, height)
        }
        prune(pending)
        return true
    }

    private fun prune(edges: MutableList<Pair<Edge, ClosedFloatingPointRange<Double>>>) {
        edges.removeAll { (_, span) -> span.start >= low && span.endInclusive <= high }
    }

    companion object {
        fun of(face: Face, axis: Vec3): SpanSearch? {
            val crests = face.knownTurns(axis) ?: return null
            val turns = crests.filter { face.locate(it, Tolerance.DEFAULT) != Containment.OUTSIDE }.map { it dot axis }
            val edges = face.edges
            return if (axis in AXES) {
                val heights = edges.flatMap { edge -> edge.bounds.let { listOf(it.min dot axis, it.max dot axis) } } + turns
                heights.takeIf { it.isNotEmpty() }?.let { SpanSearch(axis, it, emptyList(), face.reach) }
            } else {
                val ends = edges.flatMap { listOf(it.startVertex.position dot axis, it.endVertex.position dot axis) } + turns
                ends.takeIf { it.isNotEmpty() }?.let { SpanSearch(axis, it, edges, face.reach) }
            }
        }
    }
}

/** How far along [axis] the box reaches either way: its centre's height less and more its half size seen along it. */
private fun Aabb.spanAlong(axis: Vec3): ClosedFloatingPointRange<Double> {
    val middle = center dot axis
    val reach = (abs(size.x * axis.x) + abs(size.y * axis.y) + abs(size.z * axis.z)) / 2
    return (middle - reach)..(middle + reach)
}

/** Where the face's surface turns back along [axis] by formula ([spanAlong]), inside the face or not; null where only a search finds it. */
private fun Face.knownTurns(axis: Vec3): List<Vec3>? = when (val shape = surface) {
    is Plane, is Cylinder, is Ruled -> emptyList()
    is Cone -> shape.ends().map { it.point }
    is Sphere -> listOf(shape.frame.origin + axis * shape.radius, shape.frame.origin - axis * shape.radius)
    is Torus -> shape.turningPoints(axis)
    is Pipe -> crests(shape, axis)
    is BSplineSurface, is OffsetSurface, is SetbackPatch -> null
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
    if (!curve.halvedInBoxes) return { whole.overlaps(it, margin) }
    val root = Piece(curve, minOf(start, end), maxOf(start, end))
    return { box ->
        val near = box.grown(margin)
        whole.overlaps(near) && (whole.within(near) || root.meets(near, margin))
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
private val Curve.halvedInBoxes: Boolean get() = this is Line || this is Circle || this is Ellipse

private fun Aabb.within(other: Aabb): Boolean = minX >= other.minX && minY >= other.minY && minZ >= other.minZ &&
    maxX <= other.maxX && maxY <= other.maxY && maxZ <= other.maxZ

/** A box the face keeps within, from its edges' [box]es as [Face.bounds] is from their bounds: no edge searched along. */
internal val Face.box: Aabb
    get() = boxKept ?: (if (tiled) bounds else boxFrom(edges.map { it.box }.reduce(Aabb::union))).also { boxKept = it }
