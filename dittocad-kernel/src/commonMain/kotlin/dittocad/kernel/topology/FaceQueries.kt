package dittocad.kernel.topology

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Closing
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Scan
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.chords
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.endsDrawn
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.ruled
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt

/** How many edges have been asked where they cross a scan across their face: work, counted and never timed. */
internal object ScanWork {
    @Volatile
    var edges = 0L
        private set

    fun count() {
        edges++
    }
}

/**
 * Heights along [scan] where this loop's edges cross it, by the half-open rule: a crossing is a sign change of the
 * offset from the scan's plane, with a shared vertex judged once by its stored position, so a scan through a vertex or
 * along an edge counts exactly as one moved infinitesimally to its positive side.
 */
internal fun Edge.crossings(scan: Scan): List<Double> {
    ScanWork.count()
    val parameters = listOf(start) + extremes(scan.normal) + end
    val offsets = parameters.mapIndexed { index, t ->
        scan.offset(
            when (index) {
                0 -> startVertex.position
                parameters.lastIndex -> endVertex.position
                else -> curve.point(t)
            },
        )
    }
    return (0 until parameters.lastIndex)
        .filter { (offsets[it] <= 0.0) != (offsets[it + 1] <= 0.0) }
        .map { curve.point(rootOn(scan, parameters[it], parameters[it + 1], offsets[it], offsets[it + 1])) }
        .filter(scan::accepts)
        .map(scan::height)
}

/**
 * Where the edge crosses [scan] between [from] and [to], whose ends lie [before] and [after] off the scan's plane, on
 * opposite sides of it. An edge that runs along the scan may have its ends, as stored, a rounding apart across the plane
 * while its curve's own points all lie to one side: there is no root to find on the curve then, and the crossing is
 * where the straight run between the ends' offsets passes the plane.
 */
private fun Edge.rootOn(scan: Scan, from: Double, to: Double, before: Double, after: Double): Double {
    val offset = { t: Double -> scan.offset(curve.point(t)) }
    val crosses = (offset(from) <= 0.0) != (offset(to) <= 0.0)
    return if (crosses) monotoneRoot(offset, from, to) else from + (to - from) * (before / (before - after))
}

/**
 * The face's box, given [rim], the box of its edges. A face on a plane, a cylinder, a cone or a ruled surface lies within
 * its edges' box, since a straight line of the surface through any of its points leaves it at its boundary both ways,
 * but for a cone's apex, where its lines end: a face that holds the apex with no edge there has it added. A face on a
 * sphere or a torus can swell beyond its edges, to where the surface turns back along an axis: each such
 * point the face holds is added. Where a torus turns back along a whole circle, the circle crosses the face's edges,
 * which then hold its height, or lies in the face with every one of its points, so one point of it serves. A pipe's
 * face and a set-back corner's swell too, by how much is not worked out: theirs is their edges' box, and [extent] holds
 * them whole.
 */
internal fun Face.boxFrom(rim: Aabb): Aabb = when (val shape = surface) {
    is Plane, is Cylinder, is Ruled, is Pipe, is SetbackPatch -> rim
    // A cone's lines all end at its apex, which a face may hold with no edge there.
    is Cone -> swollen(rim, shape.ends().map { it.point })
    // Elsewhere it may swell beyond its edges anywhere, within its control points' hull; a file's edges may lie past its
    // border, outside that.
    // Straight one way, as an extruded wall is, it is ruled and lies within its edges' box too (RC buggy's stacked shims).
    is BSplineSurface -> if (shape.ruled) rim else rim.union(shape.box)
    is OffsetSurface -> rim.union(shape.box)
    is Sphere -> swollen(rim, AXES.flatMap { listOf(shape.frame.origin + it * shape.radius, shape.frame.origin - it * shape.radius) })
    is Torus -> swollen(rim, AXES.flatMap(shape::turningPoints))
}

/**
 * A box holding the whole face: its bounds, or for a pipe's face those grown by its widest ball, and for a set-back
 * corner's its patch's own box. A file's face whose edges stray off its surface reaches that much past them
 * ([Face.reach]): a cylinder's fitted edges 1.6 µm inside its bulge leave the bulge outside their box.
 */
internal val Face.extent: Aabb
    get() = when (val shape = surface) {
        is Plane, is Cylinder, is Cone, is Ruled, is Sphere, is Torus, is BSplineSurface, is OffsetSurface ->
            reach.takeIf { it > 0.0 }?.let(bounds::grown) ?: bounds
        is Pipe -> {
            val widest = edges.flatMap { edge -> listOf(edge.start, edge.end, (edge.start + edge.end) / 2).map(edge.curve::point) }
                .maxOf { shape.radiusAt(shape.spine.parameter(it)) }
            Vec3(widest, widest, widest).let { swell -> Aabb(bounds.min - swell * 2.0, bounds.max + swell * 2.0) }
        }
        is SetbackPatch -> shape.box
    }

/**
 * How far each edge of [face] strays from its surface, in millimetres. On a B-spline surface it is the furthest of the
 * points the edge is drawn through to find the face's rim, their parameters known already; elsewhere it is taken at
 * the edge's middle and ends, and where a file fitted its curve at twice its degree of points across each piece of it,
 * or on a plane at the control points that draw it where they all lie on it. A fitted curve passes through the points it was fitted to, where
 * its pieces meet, and between them wanders off the surface and back as often as its degree lets it: a screw head's
 * edge of degree 10 lay 0.14 µm off its sphere at its pieces' middles and 2.1 µm between. A file's line a few degrees
 * of a micron askew of its wall lies furthest off at its ends, nothing at its middle.
 */
internal fun straysOf(face: Face): Map<Edge, Double> = if (face.surface.splineBase != null) {
    face.rim.strays
} else {
    face.edges.associateWith { edge ->
        val gauged =
            (edge.curve as? BSplineCurve)?.let { curve ->
                // Within the hull of its control points: where a plane's distance from them all is below the resolution, so is the curve's.
                val hull = curve.hullOver(edge.start, edge.end).takeIf { face.surface is Plane }
                if (hull != null && hull.all { abs(face.surface.signedDistance(it)) <= Tolerance.DEFAULT.linear }) {
                    hull
                } else {
                    // A fitted piece of degree n wanders off a surface up to 2n times between the points it was fitted through.
                    val each = 2 * curve.degree
                    curve.pieces(edge.start, edge.end).zipWithNext().flatMap { (a, b) ->
                        (1 until each).map { curve.point(a + (b - a) * it / each) }
                    }
                }
            }
                ?: listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(edge.curve::point)
        gauged.maxOf { abs(face.surface.signedDistance(it)) }
    }
}

/** The control points that draw the curve from [from] to [to]: with positive weights, it lies within their hull. */
private fun BSplineCurve.hullOver(from: Double, to: Double): List<Vec3> {
    val first = (degree until points.size).firstOrNull { knots[it + 1] > from } ?: (points.size - 1)
    val last = (degree until points.size).lastOrNull { knots[it] < to } ?: degree
    return points.subList(first - degree, maxOf(first, last) + 1)
}

/**
 * Whether a point lies out past an edge of this surface's own patch: its nearest point of the surface, at [uv], is on
 * a side the patch ends at, and the point lies [off] it along the surface, out of the patch, by more than [reach], as
 * far as the face's own edges are drawn past the patch and the tolerance besides. A line meets the surface run on past
 * its end there, as a ruled patch runs on straight, and no face on the patch holds that point.
 */
private fun BSplineSurface.endsShortOf(derivatives: Pair<Vec3, Vec3>, uv: Vec2, off: Vec3, reach: Double): Boolean {
    val normal = (derivatives.first cross derivatives.second).takeIf { it.length > 0.0 }?.normalized() ?: return false
    if ((off - normal * (off dot normal)).length <= reach) return false
    val leaves = { at: Double, span: ClosedFloatingPointRange<Double>, along: Vec3 ->
        (at <= span.start && (off dot along) < 0.0) || (at >= span.endInclusive && (off dot along) > 0.0)
    }
    return (periodU == null && leaves(uv.x, spanU, derivatives.first)) || (periodV == null && leaves(uv.y, spanV, derivatives.second))
}

/** How many times the tolerance a point lies from a B-spline surface before it is no point of a face on it. */
private const val OFF_SURFACE = 1000.0

private val AXES = listOf(Vec3.X, Vec3.Y, Vec3.Z)

/** [rim] grown to hold each of [points] that lies outside it and on the face. */
private fun Face.swollen(rim: Aabb, points: List<Vec3>): Aabb {
    val closings = surface.ends()
    return points.filter { point ->
        !rim.contains(point) && (
            closings.firstOrNull { it.point.distanceTo(point) <= Tolerance.DEFAULT.linear }?.let { holds(it, rim) }
                ?: (locate(point, Tolerance.DEFAULT) != Containment.OUTSIDE)
            )
    }.fold(rim, Aabb::including)
}

/**
 * Whether the face holds the point its surface closes to at [closing], a cone's apex or a sphere's pole: whether it
 * holds the surface beside it, a little way off it round the axis. The point itself has no u of its own, and is
 * found on no face: a drill point's cone, whole, was boxed from its rim alone, and a ray from under the point passed
 * through it uncounted, so a block drilled blind was found to hold nothing below its hole (report 405).
 */
private fun Face.holds(closing: Closing, rim: Aabb): Boolean {
    val step = (if (surface is Cone) rim.size.length else 1.0) * CLOSING_STEP * (if (closing.highest == true) -1.0 else 1.0)
    return (0 until CLOSING_SIDES).any { k ->
        locate(surface.point(Vec2(TWO_PI * k / CLOSING_SIDES, closing.level + step)), Tolerance.DEFAULT) == Containment.INSIDE
    }
}

/** How far off a point a surface closes to, as a share of its face's size or in radians, the surface is looked at beside it. */
private const val CLOSING_STEP = 1e-4

/** How many places round the axis the surface is looked at beside such a point. */
private const val CLOSING_SIDES = 4

/** Where the torus turns back along [axis]: its highest and lowest points along it and the two saddles between. */
private fun Torus.turningPoints(axis: Vec3): List<Vec3> {
    val along = axis dot frame.z
    val across = axis - frame.z * along
    val u = atan2(across dot frame.y, across dot frame.x)
    val v = atan2(along, across.length)
    return listOf(Vec2(u, v), Vec2(u, v + PI), Vec2(u + PI, PI - v), Vec2(u + PI, -v)).map(::point)
}

/** Whether [p], near this face's surface, lies inside the face, on its boundary or outside it. */
fun Face.locate(p: Vec3, tolerance: Tolerance): Containment = when {
    edges.any { it.bounds.contains(p, tolerance.linear) && it.distanceTo(p) <= tolerance.linear } -> Containment.BOUNDARY
    holds(p, tolerance) -> Containment.INSIDE
    else -> Containment.OUTSIDE
}

/**
 * Whether [p], near this face's surface, lies within the face's boundary, however near an edge: by the edges that
 * cross a line through it across the face, counted beyond it.
 */
internal fun Face.holds(p: Vec3, tolerance: Tolerance): Boolean {
    val uv = surface.parameters(p)
    // A set-back corner's face is its whole patch.
    (surface as? SetbackPatch)?.let { return it.inside(uv) }
    surface.splineBase?.let { base ->
        // A curve traced along one smooth piece of it runs on past a crease, off the surface: no point of that is in the face.
        val off = p - surface.point(uv)
        val onSurface = off.length <= tolerance.linear * OFF_SURFACE &&
            !base.endsShortOf(surface.derivatives(uv), uv, off, tolerance.linear + rim.past)
        // Counted the way the face's boundary lets a line leave it: down, from a dome whose pole is the top of its patch.
        return onSurface && rim.crossings(uv.x).count { if (rim.heldAbove) it < uv.y else it > uv.y } % 2 == 1
    }
    val scan = surface.scan(surface.scanLevel(uv))
    val height = scan.height(p)
    // A cone's scan is one of its lines, which ends at its apex: the edges are counted the way it runs on without end.
    val apex = (surface as? Cone)?.ends()?.singleOrNull()?.let { scan.height(it.point) }
    // A sphere's scan is a meridian, which ends at both poles: the edges are counted towards the one the face does not hold.
    val up = if (surface is Sphere) heldPole()?.highest != true else apex == null || apex < height
    val beyond = edges.filterNot { scan.clears(it.bounds, tolerance.linear) }.sumOf { edge ->
        edge.crossings(scan).count { if (up) it > height else it < height }
    }
    return beyond % 2 == 1
}

/**
 * The pole of a sphere the face holds where its loops run round the sphere, as a dome's rim does: the north pole
 * where they run round it the way u rises with the face above them, the south pole the other way. Null where they
 * do not run round it, or on any other surface.
 */
private fun Face.heldPole(): Closing? {
    if (surface !is Sphere) return null
    val turns = rim.closes.sumOf { it.second } * (if (forward) 1 else -1)
    return surface.ends().singleOrNull { turns != 0 && it.highest == (turns > 0) }
}

/**
 * Points of the face's interior, the best separated from its boundary first: the middle of each chord a scan cuts
 * across the face, then its thirds, so a face whose middles all lie on one line still has points off it.
 */
internal fun Face.interiorPoints(): List<Vec3> {
    (surface as? SetbackPatch)?.let { return it.interior() }
    if (surface.splineBase != null) return rim.interior()
    val (low, high) = scanRange()
    return LEVEL_ORDER.flatMap { fraction ->
        val scan = surface.scan(low + (high - low) * fraction)
        // An edge whose box the scan passes clear of crosses it nowhere: a face of many holes is cut by a scan through few.
        val crossings = edges.filterNot { scan.clears(it.bounds, Tolerance.DEFAULT.linear) }.flatMap { it.crossings(scan) }
        // A scan that crosses the boundary an odd number of times runs out of the face at a point the surface closes
        // to, as a cone's apex the face holds.
        val closed = (heldPole()?.let(::listOf) ?: surface.ends()).map {
            scan.height(it.point)
        }.takeIf { crossings.size % 2 == 1 }.orEmpty()
        chordPoints(crossings + closed.take(1), scan::pointAt)
    }.sortedByDescending { it.first }.map { it.second }
}

/**
 * Points along the chords a line cuts across a face, entering and leaving it at [crossings]: each chord's middle and
 * thirds, with how far each lies from the chord's nearer end.
 */
private fun chordPoints(crossings: List<Double>, pointAt: (Double) -> Vec3): List<Pair<Double, Vec3>> = crossings
    .sorted()
    .chunked(2)
    .filter { it.size == 2 && it[1] > it[0] }
    .flatMap { (from, to) -> CHORD_SHARES.map { share -> (to - from) * minOf(share, 1.0 - share) to pointAt(from + (to - from) * share) } }

/**
 * A face's boundary in its surface's parameters, for a surface no plane scans: each edge cut into [pieces], their ends
 * in parameters, u running on continuously round each loop where the surface repeats. A line of constant u stands for
 * the scan; where the boundary crosses it is found on the edge's own curve, not on the pieces' chords. Each loop is
 * closed exactly: an edge starts at the parameters the edge before it ended at, and the last ends where the first
 * began, so a line through a vertex, as one along a seam the vertex lies on, is crossed there once and not twice or never.
 */
internal class ParameterRim(
    private val surface: Surface,
    private val pieces: List<Piece>,
    private val drawn: List<Drawn>,
    /** The v of the side of the surface that closes to a point and that the face holds, where it holds one ([heldSide]). */
    val held: Double? = null,
) {
    /** A piece of an edge from [start] to [end] in parameters; the last of a loop on a surface that repeats ends [closing] its loop. */
    class Piece(val curve: Curve, val from: Double, val to: Double, val start: Vec2, val end: Vec2, val closing: LoopEnd? = null)

    /** A [point] of [edge] the rim is drawn through, and the surface's parameters [at] the point of it nearest. */
    class Drawn(val edge: Edge, val point: Vec3, val at: Vec2)

    /**
     * How far each edge strays from the surface, along its normal: the furthest of the points the edge is drawn through.
     * Past the surface's border that is from its slope there carried on, as a curve across the face is followed: an
     * edge a file draws past the border is not off the surface by how far past.
     */
    val strays: Map<Edge, Double> by cached {
        drawn.groupBy({ it.edge }, { abs((it.point - surface.point(it.at)) dot surface.normal(it.at)) }).mapValues { it.value.max() }
    }

    /**
     * How far past the surface's border the boundary is drawn, along the surface's slope there: the furthest of the
     * points the edges are drawn through. A face a file, or a face made anew, draws past its patch holds the surface
     * carried on that far.
     */
    val past: Double by cached {
        drawn.maxOfOrNull {
            val (off, normal) = it.point - surface.point(it.at) to surface.normal(it.at)
            (off - normal * (off dot normal)).length
        } ?: 0.0
    }

    /** Where a loop closes: at the u its [first] piece began at, whole [turns] of the surface on. */
    class LoopEnd(val first: Double, val turns: Int)

    /**
     * The area the boundary encloses in the surface's parameters, `-∮ v du` along its pieces as they are drawn, counted
     * from the side the face holds where it holds one: a dome's rim alone runs once round at the bottom of the dome.
     */
    val area: Double get() = -pieces.sumOf { ((it.start.y + it.end.y) / 2 - (held ?: 0.0)) * (it.end.x - it.start.x) }

    /** Whether the face holds the side of the surface its v rises to, so that a line up from a point leaves it there. */
    val heldAbove: Boolean get() = held != null && held >= reach.second.y

    private val low = pieces.minOf { minOf(it.start.x, it.end.x) }
    private val high = pieces.maxOf { maxOf(it.start.x, it.end.x) }

    /** The least u and v the boundary is drawn at, and the greatest. */
    val reach: Pair<Vec2, Vec2> =
        Vec2(low, pieces.minOf { minOf(it.start.y, it.end.y) }) to Vec2(high, pieces.maxOf { maxOf(it.start.y, it.end.y) })

    /** Each loop on a surface that repeats: the v it closes at, where it began, and the whole turns it closes on. */
    val closes: List<Pair<Double, Int>> get() = pieces.mapNotNull { piece -> piece.closing?.let { piece.end.y to it.turns } }

    /**
     * The u the boundary is drawn at along [coedge], running on round its loop: at a parameter of its curve, the turn
     * of the point's own u nearest the piece drawn there. A seam's two uses run opposite ways, and are told apart so.
     */
    fun drawnU(coedge: Coedge): (t: Double, raw: Double) -> Double {
        val period = surface.periodU ?: return { _, raw -> raw }
        val onward = coedge.endParameter >= coedge.startParameter
        val own = pieces.filter { it.curve === coedge.edge.curve && (it.to >= it.from) == onward }
        return { t, raw ->
            val piece = own.firstOrNull { (t - it.from) * (t - it.to) <= 0.0 } ?: own.minBy { minOf(abs(t - it.from), abs(t - it.to)) }
            val share = if (piece.to == piece.from) 0.0 else (t - piece.from) / (piece.to - piece.from)
            val drawn = piece.start.x + (piece.end.x - piece.start.x) * share
            wrapped(raw, drawn - period / 2.0, period)
        }
    }

    /** The v of each point where the boundary crosses the line of constant [u], a piece's lower end counted with it. */
    fun crossings(u: Double): List<Double> {
        val period = surface.periodU ?: return pieces.filter { (it.start.x <= u) != (it.end.x <= u) }.map { crossing(it, u) }
        return pieces.flatMap { piece ->
            val from = turnsTo(piece.start.x, u, period)
            val to = piece.closing?.let { turnsTo(it.first, u, period) + it.turns } ?: turnsTo(piece.end.x, u, period)
            (minOf(from, to) until maxOf(from, to)).map { turn -> crossing(piece, u + turn * period) }
        }
    }

    /**
     * How many whole turns on from [u] the first line at or above [x] lies. It never falls as [x] rises, so the lines
     * between two pieces' ends are counted alike from both.
     */
    private fun turnsTo(x: Double, u: Double, period: Double): Int = ceil((x - u) / period).toInt()

    /** The v where [piece] crosses the line of constant [u]: at its nearer end where its curve's own ends are not either side of the line. */
    private fun crossing(piece: Piece, u: Double): Double {
        val near = { t: Double -> surface.parameters(piece.curve.point(t)).let { Vec2(unwrapped(it.x, piece.start.x), it.y) } }
        val (atFrom, atTo) = near(piece.from).x - u to near(piece.to).x - u
        val t = when {
            atFrom * atTo < 0.0 -> monotoneRoot({ t -> near(t).x - u }, piece.from, piece.to, atFrom, atTo)
            abs(atFrom) <= abs(atTo) -> piece.from
            else -> piece.to
        }
        return near(t).y
    }

    private fun unwrapped(u: Double, near: Double): Double = surface.periodU?.let { wrapped(u, near - it / 2.0, it) } ?: u

    /** Points of the face's interior, the best separated from its boundary along their line of constant u first. */
    fun interior(): List<Vec3> {
        val span = surface.periodU?.let { minOf(it, high - low) } ?: (high - low)
        return LEVEL_ORDER.flatMap { fraction ->
            val u = low + span * fraction
            chordPoints(crossings(u) + listOfNotNull(held)) { v -> surface.point(Vec2(u, v)) }
        }.sortedByDescending { it.first }.map { it.second }
    }

    companion object {
        fun of(face: Face): ParameterRim = face.loops.map { piecesOf(face, it) }.let { loops ->
            val pieces = loops.flatMap { it.first }
            ParameterRim(face.surface, pieces, loops.flatMap { it.second }, heldSide(face, pieces))
        }

        /**
         * The v of the side of [face]'s B-spline patch that closes to a point, where the face's loops run round the patch
         * on the whole and so hold that side, as a dome's rim holds its pole: the face lies on their left, above them
         * where they run the way u rises on a face that faces as its surface does. Null where they run round it no whole
         * turn, or that side does not close to a point.
         */
        private fun heldSide(face: Face, pieces: List<Piece>): Double? {
            val patch = face.surface.splineBase ?: return null
            val turns = pieces.sumOf { it.closing?.turns ?: 0 } * (if (face.forward) 1 else -1)
            if (turns == 0) return null
            val row = patch.net.map { if (turns > 0) it.last() else it.first() }
            val side = if (turns > 0) patch.spanV.endInclusive else patch.spanV.start
            return side.takeIf { row.all { it.distanceTo(row.first()) <= Tolerance.DEFAULT.linear } }
        }

        private fun piecesOf(face: Face, loop: Loop): Pair<List<Piece>, List<Drawn>> {
            val samples = loop.coedges.flatMap { coedge ->
                // Gauged in no more pieces than an edge is drawn in: a file's rim of 1 399 control points running back and
                // forth across a bore asked for 120 million, and the memory for them.
                val steps = minOf(coedge.edge.curve.polylineSteps(coedge.startParameter, coedge.endParameter), MAX_POLYLINE_STEPS)
                (0..steps).map { coedge to coedge.startParameter + (coedge.endParameter - coedge.startParameter) * it / steps }
            }
            val period = face.surface.periodU
            val points = samples.map { (coedge, t) -> coedge.edge.curve.point(t) }
            // Each point is searched for from the one before it along the edge, where the surface is a B-spline: taken where
            // it comes within the loosest fit a solid is read at.
            val surface = face.surface
            val raw = when (surface) {
                is BSplineSurface -> points.drop(1).runningFold(surface.parameters(points.first())) { before, p ->
                    surface.parametersNear(p, before, LOOSEST_FIT)
                }
                // A moved face's edges, met anew, lie off its offset by up to a few micrometres (1.2 to 4.8 on the cut
                // bench's bottle): a sheet of the offset that near is the same place.
                is OffsetSurface -> points.drop(1).runningFold(surface.parameters(points.first())) { before, p ->
                    surface.parametersNear(p, before, OFFSET_RIM_FIT)
                }
                else -> points.map(surface::parameters)
            }
            // An edge's first sample is the vertex the edge before it ended at, and takes that one's parameters to the last bit.
            val placed = raw.indices.drop(1).runningFold(raw.first()) { previous, at ->
                when {
                    samples[at].first !== samples[at - 1].first -> previous
                    period == null -> raw[at]
                    else -> Vec2(wrapped(raw[at].x, previous.x - period / 2.0, period), raw[at].y)
                }
            }
            val turns = period?.let { ((placed.last().x - placed.first().x) / it).roundToInt() }
            val pieces = samples.indices.zipWithNext().filter { (a, b) -> samples[a].first === samples[b].first }.map { (a, b) ->
                val last = b == samples.lastIndex
                Piece(
                    samples[a].first.edge.curve,
                    samples[a].second,
                    samples[b].second,
                    placed[a],
                    if (last && turns == null) placed.first() else placed[b],
                    turns?.takeIf { last }?.let { LoopEnd(placed.first().x, it) },
                )
            }
            return pieces to samples.indices.map { Drawn(samples[it].first.edge, points[it], raw[it]) }
        }
    }
}

/** How far off its offset a point of a face's rim is searched for from the point before it alone ([ParameterRim.of]). */
private const val OFFSET_RIM_FIT = 10 * LOOSEST_FIT

/** Where along each chord interior points are taken: its middle, then its thirds. */
private val CHORD_SHARES = listOf(0.5, 1.0 / 3.0, 2.0 / 3.0)

private fun Face.scanRange(): Pair<Double, Double> {
    val polylines = loops.map { loop -> loop.parameterPolyline(surface, forward) }
    val levels = polylines.flatMap { line -> line.map { surface.scanLevel(it) } }
    val low = levels.min()
    val high = levels.max()
    val period = surface.periodU ?: return low to high
    return if (high - low >= period) low to low + period else low to high
}

/** Scan levels as fractions of the face's extent, spread so that the first few already sample the whole range. */
private val LEVEL_ORDER = listOf(0.5, 0.25, 0.75, 0.125, 0.375, 0.625, 0.875, 0.0625, 0.3125, 0.6875, 0.9375)

/**
 * The area this face's loops bound in its surface's parameters, `-∮ v du` round each as it is drawn there, counted the
 * way the face looks: more than nothing for loops that keep the face on their left, contractible ones and a pair of
 * rings alike. It is read from a few points of each edge, at the cost of finding their parameters: on a B-spline
 * surface those its rim is drawn through, found once for both.
 */
internal fun Face.parameterArea(): Double = (if (forward) 1.0 else -1.0) * if (surface.splineBase != null) {
    rim.area
} else {
    loops.sumOf { loop -> -loop.parameterPolyline(surface, forward).zipWithNext { a, b -> (a.y + b.y) * (b.x - a.x) / 2 }.sum() }
}

/**
 * The loop as points in surface parameters, with u running continuously where it is periodic. At a point the surface
 * closes to, as a cone's apex, every u is the same point: the loop runs along the closing's level from the u it arrives
 * by to the u it leaves by, each taken just off the point, the way that keeps the face on its left, [forward] as the
 * face is. So a loop that holds the apex between two of its edges goes the long way round and winds once.
 */
internal fun Loop.parameterPolyline(surface: Surface, forward: Boolean = true): List<Vec2> {
    val closings = surface.endsDrawn()
    val off = { coedge: Coedge, fromStart: Boolean ->
        val step = (coedge.endParameter - coedge.startParameter) * OFF_CLOSING
        val at = if (fromStart) coedge.startParameter + step else coedge.endParameter - step
        surface.parameters(coedge.edge.curve.point(at)).x
    }
    val samples = coedges.flatMapIndexed { index, coedge ->
        val closing = closings.firstOrNull { it.point.distanceTo(coedge.startVertex.position) <= Tolerance.DEFAULT.linear }
        val around = closing?.let { along(surface, it, off(coedges[(index - 1).mod(coedges.size)], false), off(coedge, true), forward) }
        around.orEmpty() + alongEdge(coedge, surface).drop(if (closing == null) 0 else 1)
    }
    val period = surface.periodU ?: return samples + samples.first()
    val closing = samples.first()
    return (samples.drop(1) + closing).runningFold(samples.first()) { previous, uv ->
        Vec2(wrapped(uv.x, previous.x - period / 2.0, period), uv.y)
    }
}

/**
 * The way along [closing]'s level from [from] to [to] in u, in steps short enough to unwrap: the face lies on the
 * left, so along the highest v of the surface the way runs back in u, and along its lowest on in u, for a face that
 * faces the way the surface does.
 */
private fun along(surface: Surface, closing: Closing, from: Double, to: Double, forward: Boolean): List<Vec2> {
    val period = surface.periodU ?: return listOf(Vec2(from, closing.level), Vec2(to, closing.level))
    val onward = closing.highest != forward
    val span = if (onward) wrapped(to - from, 0.0, period) else -wrapped(from - to, 0.0, period)
    return (0..CLOSING_STEPS).map { Vec2(from + span * it / CLOSING_STEPS, closing.level) }
}

/** [coedge] drawn in [surface]'s parameters from its start, its end left to the next. */
private fun alongEdge(coedge: Coedge, surface: Surface): List<Vec2> {
    val span = coedge.endParameter - coedge.startParameter
    val steps = coedge.edge.curve.polylineSteps(coedge.startParameter, coedge.endParameter)
    if (steps > MAX_POLYLINE_STEPS) {
        fail(
            FailureKind.LIMIT_EXCEEDED,
            "an edge along a ${coedge.edge.curve::class.simpleName} would be drawn in $steps pieces, more than $MAX_POLYLINE_STEPS",
            listOf(coedge.edge.midpoint),
        )
    }
    return coedge.edge.drawnOn(surface, coedge.forward) {
        (0 until steps).map { surface.parameters(coedge.edge.curve.point(coedge.startParameter + span * it / steps)) }
    }
}

/** How far along an edge, as a share of it, its u is taken where it leaves or reaches a closing point. */
private const val OFF_CLOSING = 1e-6

/** Into how many steps a loop's way along a closing's level is cut, each short enough to unwrap. */
private const val CLOSING_STEPS = 8

private fun Curve.polylineSteps(from: Double, to: Double): Int = polylineSteps(to - from, from, to)

private fun Curve.polylineSteps(span: Double, from: Double, to: Double): Int = when (this) {
    is Line -> 1
    is Circle, is Ellipse, is TorusSection, is MitreSeam, is NormalFoot, is SectionAcross, is ConicalSpiral, is EasedSpine -> max(
        MIN_ARC_STEPS,
        ceil(abs(span) / (PI / ARC_STEPS_PER_HALF_TURN)).toInt(),
    )
    is IntersectionCurve -> max(MIN_ARC_STEPS, ceil(chords(from, to, ::arcSteps)).toInt())
    is TouchingBranch -> max(MIN_ARC_STEPS, ceil(chords(from, to, ::arcSteps)).toInt())
    is ContactCurve -> max(MIN_ARC_STEPS, ceil(abs(span) / (period ?: abs(span)) * CONTACT_STEPS_PER_TURN).toInt())
    is Parabola -> max(MIN_ARC_STEPS, ceil(abs(span) * PARABOLA_STEPS).toInt())
    is BSplineCurve -> max(MIN_ARC_STEPS, ceil(chords(from, to, ::arcSteps)).toInt())
}

/** As many steps along [length] as an arc of its [curvature] takes at [ARC_STEPS_PER_HALF_TURN] a half turn. */
private fun arcSteps(length: Double, curvature: Double): Double = length * curvature * ARC_STEPS_PER_HALF_TURN / PI

private const val MIN_ARC_STEPS = 4
private const val ARC_STEPS_PER_HALF_TURN = 16
private const val CONTACT_STEPS_PER_TURN = 128
private const val PARABOLA_STEPS = 16

/** The most pieces one edge of a loop is drawn in to find the loop's shape in surface parameters. */
private const val MAX_POLYLINE_STEPS = 1 shl 14

/** The number of turns this loop makes around a periodic surface: zero for a loop that can shrink to a point. */
internal fun List<Vec2>.windings(period: Double?): Int = if (period == null) 0 else round((last().x - first().x) / period).toInt()

/** The signed area enclosed in parameter space, positive counterclockwise. */
internal fun List<Vec2>.signedArea(): Double = zipWithNext { a, b -> a cross b }.sum() / 2
