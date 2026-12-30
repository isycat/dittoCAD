package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NetDisplacements
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.displaced
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.refined
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** A patch where rounds meet at a corner, made anew: it places the corners round it itself, after the rounds. */
internal interface PatchAnew : RoundAnew

/** Where a move puts the faces round a patch made anew, and the corners where they meet it ([PatchAnew]). */
internal interface PatchPlacing : RoundAnew.Placing {
    /** Where a round made anew among [faces], or a face carried, puts their corner at [p]; null where none of them says. */
    fun corner(faces: List<Face>, p: Vec3): Vec3?

    /** The curve [a] and [b], which meet smoothly along [edge], now touch along; null where the move does not say. */
    fun touchingCurve(edge: Edge, a: Face, b: Face): Curve?

    /** Whether one of [a] and [b] is a sliver of a round, made anew with it, that runs along the other. */
    fun runsAlong(a: Face, b: Face): Boolean

    /** Where the corner [end] of [edge], between [a] and [b], goes where one of them is a sliver that goes with its round; null elsewhere. */
    fun endCarried(edge: Edge, a: Face, b: Face, end: Vertex): Vec3?

    /** The cylinder, torus or other surface [face] now stands for, though written as a B-spline to face its way. */
    fun standsFor(face: Face): Surface

    /** Whether the move leaves all of [faces] where they are. */
    fun stay(faces: List<Face>): Boolean
}

/**
 * A file's patch where rounds meet at a corner, a B-spline that runs smoothly into every face round it, made anew
 * where the move puts those faces: its rim beside a round made anew is the round's end where it now lies, and beside
 * any other face the rim it had, moved as the faces round it go and laid on that face; its corners are where the
 * faces round them now meet; and its net is moved so that its rims are those ([displaced]), inside them as the moves
 * of the faces round it say, each the more the nearer its rim. [around] gives the faces at each corner of the patch.
 * Beside a sliver a file cut from a round ([besideSliver]) its rims are followed as nearly as the file drew them.
 */
internal class BlendPatchAnew(
    private val patch: Face,
    private val neighbours: List<Pair<Edge, Face>>,
    private val around: (Vertex) -> List<Face>,
    private val tolerance: Tolerance,
    besideSliver: Boolean = false,
) : PatchAnew {
    override val face: FaceName get() = patch.name

    private val surface: BSplineSurface = patch.surface as? BSplineSurface
        ?: notBuilt("a ${patch.surface::class.simpleName} where rounds meet is not made anew yet")

    private val names: Set<FaceName> = neighbours.mapTo(LinkedHashSet()) { it.second.name }

    private fun notBuilt(what: String): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        what,
        listOf(patch.edges.first().midpoint),
        listOf(patch.name) + neighbours.map { it.second.name },
    )

    /** Beside a sliver, how far its rims lie off the patch and the faces round it as drawn; null elsewhere, and where they lie on them to the resolution. */
    private val drawn: Double? = neighbours.takeIf { besideSliver }
        ?.maxOf { (edge, beside) -> maxOf(patch.strays[edge] ?: 0.0, beside.strays[edge] ?: 0.0) }?.takeIf { it > tolerance.linear }

    override fun touches(face: Face): Boolean = face.name in names

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made =
        Patch(placing as? PatchPlacing ?: notBuilt("a patch where rounds meet is made anew only by a shift of faces"))

    private inner class Patch(private val placing: PatchPlacing) : RoundAnew.Made {
        /** How far [p], a point of the patch, goes as the faces round it go: each face's move, the more the nearer its rim. */
        private fun guess(p: Vec3): Vec3 {
            val weighted = neighbours.map { (edge, beside) ->
                val near = edge.distanceTo(p)
                1.0 / (near * near + tolerance.linear * tolerance.linear) to placing.gone(beside, p)
            }
            return weighted.fold(Vec3.ZERO) { sum, (weight, by) -> sum + by * weight } / weighted.sumOf { it.first }
        }

        /**
         * Each corner of the patch where it now lies: where two lines the faces round it touch along now cross; else
         * where the one line there crosses the end of a round the patch runs along from a corner so found; else where
         * the faces made before the patch put it.
         */
        private val corners: Map<Vertex, Vec3> by lazy {
            val vertices = patch.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            val lines = vertices.associateWith(::touchingLines)
            val crossed = vertices.mapNotNull { vertex ->
                val (one, other) = lines.getValue(vertex).takeIf { it.size >= 2 } ?: return@mapNotNull null
                vertex to curvesCrossing(one, other, went(vertex.position))
            }.toMap()
            vertices.associateWith { vertex ->
                val faces = around(vertex)
                crossed[vertex] ?: carriedEnd(vertex)
                    ?: lines.getValue(vertex).singleOrNull()?.let { line -> alongEnd(vertex, line, crossed) }
                    ?: placing.corner(faces, vertex.position)
                    ?: settled(faces.filter { it !== patch }.map(placing::surfaceOf), vertex.position)
            }
        }

        /** The edges at [vertex] other than the patch's own, each with the two faces it lies between. */
        private fun othersAt(vertex: Vertex): List<Pair<Edge, List<Face>>> = around(vertex).let { faces ->
            faces.flatMap { it.edges }.distinct()
                .filter { (it.startVertex === vertex || it.endVertex === vertex) && it !in patch.edges }
                .map { edge -> edge to faces.filter { edge in it.edges } }.filter { it.second.size == 2 }
        }

        /** Where [vertex] goes with an edge there of a sliver carried with its round. */
        private fun carriedEnd(vertex: Vertex): Vec3? =
            othersAt(vertex).firstNotNullOfOrNull { (edge, faces) -> placing.endCarried(edge, faces[0], faces[1], vertex) }

        /** The lines the faces round [vertex] touch along, other than the patch's own edges, as the faces made before it put them. */
        private fun touchingLines(vertex: Vertex): List<Curve> = othersAt(vertex)
            .filter { (edge, faces) -> smoothAlong(edge, faces[0], faces[1], tolerance) || placing.runsAlong(faces[0], faces[1]) }
            .mapNotNull { (edge, faces) -> placing.touchingCurve(edge, faces[0], faces[1]) }

        /**
         * Where [line] crosses the end of a round the patch runs along from [vertex] to a corner in [crossed]: the
         * round's section through that corner, square to its middle line.
         */
        private fun alongEnd(vertex: Vertex, line: Curve, crossed: Map<Vertex, Vec3>): Vec3? =
            neighbours.firstNotNullOfOrNull { (edge, beside) ->
                val other = if (edge.startVertex === vertex) edge.endVertex else edge.startVertex.takeIf { edge.endVertex === vertex }
                val corner = other?.let { crossed[it] }
                val on = placing.standsFor(beside).takeIf { it is Cylinder || it is Torus }
                val turning = turningOf(edge)
                if (corner == null || on == null || turning == null) {
                    null
                } else {
                    curvesCrossing(sectionOf(turning, on, corner), line, went(vertex.position))
                }
            }

        /** Where [p], a point of the patch, goes as a first guess. */
        private fun went(p: Vec3): Vec3 = p + guess(p)

        /** Where [on], the faces at a corner, now meet, nearest where the corner at [p] goes. */
        private fun settled(on: List<Surface>, p: Vec3): Vec3 = (0 until SETTLING).fold(p + guess(p)) { q, _ ->
            val rows = on.map { it.gradient(q) }
            val values = on.map { it.signedDistance(q) }
            q - nearestStep(rows, values)
        }

        /**
         * Each rim's curve as a cubic B-spline over the edge's own span, as a rim laid anew is moved from it: in pieces
         * short enough to follow where its points go, and so near the curve it was that it is that curve still.
         */
        private val splines: Map<Edge, BSplineCurve> by lazy {
            neighbours.associate { (edge, _) -> edge to edge.curve.asCubic(edge.start, edge.end, tolerance.linear * RESAMPLED) }
        }

        /** Each rim of the patch where it now lies, by the edge it was. */
        private val rims: Map<Edge, Curve> by lazy { neighbours.associate { (edge, beside) -> edge to rim(edge, beside) } }

        private fun rim(edge: Edge, beside: Face): Curve {
            val on = placing.standsFor(beside)
            val (start, end) = corners.getValue(edge.startVertex) to corners.getValue(edge.endVertex)
            val curve = edge.curve
            // A rim whose corners both go the same way, staying on the face beside it, goes whole with them.
            whole(edge, on, start, end)?.let { return it }
            val turning = turningOf(edge).takeIf { on is Cylinder || on is Torus }
            return when {
                // A round's end lies where the corners the round now ends at lie along it: on a cylinder, in the plane
                // through both nearest square to its axis, which they may no longer both lie square to.
                turning != null && on is Cylinder && meets(on, start, end) ->
                    endOn(turning, on, start, end)
                turning != null && on is Torus && sectionOf(turning, on, (start + end) / 2.0).passes(start, end) ->
                    sectionOf(turning, on, (start + end) / 2.0)
                curve is Circle && on is Plane -> arcOn(edge, curve, on, start, end)
                curve is Line -> (end - start).normalized().let { way ->
                    if ((way dot curve.direction) < 0.0) Line(end, way * -1.0) else Line(start, way)
                }
                // Any other rim, a circle on a curved face among them, is moved as the B-spline it is written as.
                else -> laid(edge, splines.getValue(edge), on, start, end)
            }
        }

        /** Whether the end of the round [on] can pass both corners: a file's own looseness may put one a hair off it. */
        private fun meets(on: Surface, start: Vec3, end: Vec3): Boolean =
            drawn == null || listOf(start, end).all { abs(on.signedDistance(it)) <= tolerance.linear }

        private fun Curve.passes(vararg points: Vec3): Boolean =
            points.all { point(parameter(it)).distanceTo(it) <= maxOf(tolerance.linear, LOOSEST_FIT) }

        /**
         * The rim on [on], a plane, that [was] made anew: the circle there through [start] and [end] that runs on from
         * the line a round touches the plane along at one of them, as the lines the faces touch a plane along run on
         * into each other.
         */
        private fun arcOn(edge: Edge, was: Circle, on: Plane, start: Vec3, end: Vec3): Curve {
            val normal = on.frame.z.let { if ((it dot was.frame.z) < 0.0) it * -1.0 else it }
            val ends = listOf(edge.startVertex to (start to end), edge.endVertex to (end to start))
            val (from, to, along) = ends.firstNotNullOfOrNull { (vertex, corners) ->
                val (here, there) = corners
                touchingLines(vertex).firstNotNullOfOrNull { line -> tangentOn(line, on, here) }?.let { Triple(here, there, it) }
            } ?: notBuilt("a patch's rim on ${on::class.simpleName} meets no line a round touches it along")
            val inward = normal cross along
            val chord = to - from
            val across = chord dot inward
            if (abs(across) <= tolerance.linear) {
                notBuilt("a patch's rim on ${on::class.simpleName} runs straight on from the line beside it")
            }
            val centre = from + inward * ((chord dot chord) / (2.0 * across))
            val x = (from - centre).normalized()
            return Circle(Frame(centre, x, normal cross x), centre.distanceTo(from))
        }

        /** The way [line] runs at [at], where it lies on [on], a plane, there and along: null where it leaves the plane. */
        private fun tangentOn(line: Curve, on: Plane, at: Vec3): Vec3? {
            val t = line.parameter(at)
            val way = line.derivative(t).normalized()
            val lies = line.point(t).distanceTo(at) <= tolerance.linear && abs(on.signedDistance(at)) <= tolerance.linear &&
                abs(way dot on.frame.z) <= tolerance.angular
            return way.takeIf { lies }
        }

        /** [edge]'s curve moved as its corners go, to [start] and [end], where they go alike and it then lies on [on]. */
        private fun whole(edge: Edge, on: Surface, start: Vec3, end: Vec3): Curve? {
            val by = start - edge.curve.point(edge.start)
            if ((end - edge.curve.point(edge.end)).distanceTo(by) > tolerance.linear) return null
            val moved = edge.curve.transformed(Transform.translation(by))
            val lies = (0..RIM_POINTS).map { edge.start + (edge.end - edge.start) * it / RIM_POINTS }
                .all { abs(on.signedDistance(moved.point(it))) <= tolerance.linear }
            return moved.takeIf { lies }
        }

        /**
         * The plane [edge] turns in, a circle's or a file's arc's, its z the way the edge turns; null where it lies in
         * no plane, as a line does.
         */
        private fun turningOf(edge: Edge): Frame? {
            val curve = edge.curve
            if (curve is Circle) return curve.frame
            val points = (0..RIM_POINTS).map { curve.point(edge.start + (edge.end - edge.start) * it / RIM_POINTS) }
            val (first, middle, last) = Triple(points.first(), points[RIM_POINTS / 2], points.last())
            val normal = (middle - first) cross (last - middle)
            if (normal.length <= tolerance.linear * tolerance.linear) return null
            val frame = Frame.fromZ(first, normal.normalized())
            return frame.takeIf { points.all { abs((it - first) dot frame.z) <= tolerance.linear } }
        }

        /**
         * The end of a round on [on], a cylinder, between the corners [start] and [end]: where the plane through both,
         * turned least from square to the axis, cuts it, a circle or an ellipse, the branch nearest them.
         */
        private fun endOn(was: Frame, on: Cylinder, start: Vec3, end: Vec3): Curve {
            val across = (end - start).let { if (it.length > tolerance.linear) it.normalized() else Vec3.ZERO }
            val square = (on.frame.z - across * (on.frame.z dot across)).normalized()
            val cut = intersect(Plane(Frame.fromZ(start, if ((square dot was.z) < 0.0) square * -1.0 else square)), on, tolerance)
            val middle = (start + end) / 2.0
            return (cut as? SurfaceIntersection.Curves)?.curves?.minByOrNull { it.point(it.parameter(middle)).distanceTo(middle) }
                ?: notBuilt("the end of a round beside a patch where rounds meet is not found where the move puts it")
        }

        /** [curve], [edge]'s, moved with the faces round it and laid on [on], its ends at [start] and [end]. */
        private fun laid(edge: Edge, curve: BSplineCurve, on: Surface, start: Vec3, end: Vec3): Curve {
            val (from, to) = (start - curve.point(edge.start)) to (end - curve.point(edge.end))
            val between = { t: Double -> from + (to - from) * ((t - edge.start) / (edge.end - edge.start)) }
            val inside = readAt(edge, curve).map { t ->
                val p = curve.point(t)
                t to footOn(on, p + between(t)) - p
            }
            val moved = curve.displaced(listOf(edge.start to from, edge.end to to) + inside) { between(curve.parameter(it)) }
            // A rim on a plane is laid in it: its control points moved into the plane keep the curve in it.
            val points = if (on is Plane) moved.points.map { footOn(on, it) } else moved.points
            return pinned(BSplineCurve(moved.degree, moved.knots, points, moved.weights), edge, start, end)
        }

        /** Where along [edge] its [curve] is read: evenly, and where a file drew it loosely in each of its pieces, however short, as well. */
        private fun readAt(edge: Edge, curve: BSplineCurve): List<Double> {
            val evenly = (1 until RIM_POINTS).map { edge.start + (edge.end - edge.start) * it / RIM_POINTS }
            if (drawn == null) return evenly
            // As many places in each piece as tell a piece of its degree.
            val places = curve.degree + 1
            val pieces = curve.knots.distinct().zipWithNext().flatMap { (a, b) -> (0 until places).map { a + (b - a) * it / places } }
            return (evenly + pieces.filter { it > edge.start && it < edge.end }).distinct()
        }

        /**
         * [curve] ending exactly at [start] and [end], where it ends at the ends of [edge]'s span: its end control
         * points are its ends there, and a fit that meets each only as nearly as it meets the rest is put right. The rims
         * either side of a corner then meet at it, and the patch fits both there.
         */
        private fun pinned(curve: BSplineCurve, edge: Edge, start: Vec3, end: Vec3): BSplineCurve {
            if (curve.weights != null) return curve
            val (first, last) = curve.knots.first() to curve.knots.last()
            val clamped = { at: Double -> curve.knots.count { it == at } > curve.degree }
            val points = curve.points.toMutableList()
            if (edge.start == first && clamped(first)) points[0] = start
            if (edge.end == last && clamped(last)) points[points.size - 1] = end
            return BSplineCurve(curve.degree, curve.knots, points, null)
        }

        override val surface: Surface by lazy {
            val was = this@BlendPatchAnew.surface
            val baseRims = sampleRims(RIM_POINTS)
            // Inside its rims the patch goes as its rims go, each the more the nearer: how far the nearest point of
            // each rim went, weighed by the inverse square of how far off that rim is.
            val inside = { c: Vec3 ->
                val weights = baseRims.map { points ->
                    val (p, by) = points.minBy { it.first.distanceTo(c) }
                    val far = p.distanceTo(c)
                    1.0 / (far * far + tolerance.linear * tolerance.linear) to by
                }
                weights.fold(Vec3.ZERO) { sum, (weight, by) -> sum + by * weight } / weights.sumOf { it.first }
            }
            val baseUvs = baseRims.flatten().map { (p, _) -> was.parameters(p) }
            val bounds = baseUvs.map { it.x } to baseUvs.map { it.y }
            val angular = maxOf(sqrt(tolerance.linear), baseNormalError(baseRims))
            val context = PatchContext(was, baseRims, bounds, inside, drawn ?: (tolerance.linear * FIT), angular)
            // A net too coarse to follow the rims and stay tangent to smooth neighbours is made finer where the patch lies.
            val nets = generateSequence(was) {
                val uMid = halves(it.knotsU, bounds.first.min(), bounds.first.max())
                val vMid = halves(it.knotsV, bounds.second.min(), bounds.second.max())
                it.refined(uMid, vMid)
            }.take(REFINES + 1).toList()
            fitNets(nets, context)
                ?: notBuilt("a patch where rounds meet cannot be made to follow its rims where the move puts them")
        }

        private fun baseNormalError(baseRims: List<List<Pair<Vec3, Vec3>>>): Double = neighbours.indices.maxOfOrNull { idx ->
            val (edge, beside) = neighbours[idx]
            if (!smoothAlong(edge, patch, beside, tolerance)) return@maxOfOrNull 0.0
            baseRims[idx].maxOf { (p, _) -> (patch.normalAt(p) cross beside.normalAt(p)).length }
        } ?: 0.0

        private fun fitNets(nets: List<BSplineSurface>, context: PatchContext): BSplineSurface? {
            var best: Pair<BSplineSurface, Double>? = null
            for (net in nets) {
                val found = fitSingleNet(net, context) ?: continue
                if (found.second <= context.angular) return found.first
                if (best == null || found.second < best.second) best = found
            }
            return best?.first
        }

        private fun fitSingleNet(net: BSplineSurface, context: PatchContext): Pair<BSplineSurface, Double>? {
            val least = neighbours.maxOf { (edge, _) -> readAt(edge, splines.getValue(edge)).size + 1 }
            val samples = if (net === context.was) least else maxOf(least, net.net.size * 2, net.net.first().size * 2)
            val rimsMoved = if (samples == RIM_POINTS) context.baseRims else sampleRims(samples)
            val rimUvs = rimsMoved.map { points -> points.map { (p, _) -> context.was.parameters(p) } }
            val targets = rimUvs.zip(rimsMoved).flatMap { (uvs, moved) -> uvs.zip(moved) { uv, (_, by) -> uv to by } }
            val pinBoundary = clampedBoundaries(net, targets)
            val rimNormals = if (pinBoundary.any) smoothRimNormals(context.was, net, rimsMoved, rimUvs, context.bounds) else emptyList()
            val problem = PatchFit(context.was, targets, rimNormals, context.fit, context.angular)
            val g0 = cornered(net.displaced(targets, context.inside), net)
            val g0Fit = g0.takeIf(problem::fits)?.let { it to if (rimNormals.isEmpty()) 0.0 else problem.maxNormalError(it) }
            if (rimNormals.isEmpty() || (g0Fit != null && g0Fit.second <= context.angular)) return g0Fit
            val g1Fit = smoothed(g0, pinBoundary, problem)?.let { it to problem.maxNormalError(it) }
            return listOfNotNull(g0Fit, g1Fit).minByOrNull { it.second }
        }

        /** [moved], [net] fitted to its rims, with the control points at the patch's corners put there: a fit only comes near them. */
        private fun cornered(moved: BSplineSurface, net: BSplineSurface): BSplineSurface {
            val cornerAt = { p: Vec3 -> corners.entries.firstOrNull { it.key.position.distanceTo(p) <= tolerance.linear }?.value }
            val placed = net.net.zip(moved.net) { from, to -> from.zip(to) { was, now -> cornerAt(was) ?: now } }
            return BSplineSurface(moved.degreeU, moved.degreeV, moved.knotsU, moved.knotsV, placed, moved.weights)
        }

        private fun sampleRims(count: Int): List<List<Pair<Vec3, Vec3>>> = neighbours.map { (edge, _) ->
            (0..count).map { edge.start + (edge.end - edge.start) * it / count }.map { t ->
                (if (rims.getValue(edge) is BSplineCurve) splines.getValue(edge) else edge.curve).point(t)
                    .let { p -> p to onRim(rims.getValue(edge), edge, t) - p }
            }
        }

        private fun smoothRimNormals(
            was: BSplineSurface,
            net: BSplineSurface,
            rimsMoved: List<List<Pair<Vec3, Vec3>>>,
            rimUvs: List<List<Vec2>>,
            bounds: Pair<List<Double>, List<Double>>,
        ): List<RimNormal> {
            val (us, vs) = bounds
            val uSpan = (us.max() - us.min()).coerceAtLeast(tolerance.linear)
            val vSpan = (vs.max() - vs.min()).coerceAtLeast(tolerance.linear)
            val uvMid = Vec2((us.min() + us.max()) / 2.0, (vs.min() + vs.max()) / 2.0)
            val uStep = minSpan(net.knotsU, us.min(), us.max()) * FIT
            val vStep = minSpan(net.knotsV, vs.min(), vs.max()) * FIT
            return neighbours.indices.flatMap { idx ->
                val (edge, beside) = neighbours[idx]
                if (!smoothAlong(edge, patch, beside, tolerance)) return@flatMap emptyList()
                val on = placing.standsFor(beside)
                val uvs = rimUvs[idx]
                val moved = rimsMoved[idx]
                (1 until moved.lastIndex).mapNotNull { i ->
                    val dUv = uvs[i + 1] - uvs[i - 1]
                    val (tx, ty) = (dUv.x / uSpan) to (dUv.y / vSpan)
                    val len = hypot(tx, ty)
                    if (len <= tolerance.angular) return@mapNotNull null
                    val uv = uvs[i]
                    val inward = ((uvMid.x - uv.x) / uSpan) * (-ty / len) + ((uvMid.y - uv.y) / vSpan) * (tx / len)
                    val sign = if (inward < 0.0) -1.0 else 1.0
                    val uvIn = Vec2(
                        (uv.x + (-ty / len) * sign * uStep).coerceIn(was.knotsU.first(), was.knotsU.last()),
                        (uv.y + (tx / len) * sign * vStep).coerceIn(was.knotsV.first(), was.knotsV.last()),
                    )
                    val (p, by) = moved[i]
                    val nOld = patch.normalAt(p)
                    val nOn = on.normal(on.parameters(p + by)).let { if ((it dot nOld) < 0.0) it * -1.0 else it }
                    RimNormal(uv, uvIn, nOn)
                }
            }
        }

        private fun smoothed(g0: BSplineSurface, pinBoundary: Pinned, problem: PatchFit): BSplineSurface? {
            val samples = problem.targets.map { it.first } + problem.rimNormals.map { it.uvIn }
            val system = NetDisplacements(g0, samples)
            val fixed = List(problem.targets.size) { Vec3.ZERO }
            var cur = g0
            var best: BSplineSurface? = null
            var bestErr = problem.maxNormalError(g0)
            repeat(SETTLING) {
                val ribbon = problem.rimNormals.map { rn ->
                    val at = cur.point(rn.uv)
                    val atIn = cur.point(rn.uvIn)
                    val nCur = cur.normal(rn.uv).let { if ((it dot rn.normal) < 0.0) it * -1.0 else it }
                    val dIn = atIn - at
                    rn.normal * ((dIn dot nCur) - (dIn dot rn.normal))
                }
                val shifted = system.moved(cur, fixed + ribbon) { Vec3.ZERO }
                val next = restoreBoundary(shifted, g0, pinBoundary)
                val err = problem.maxNormalError(next)
                if (problem.fits(next)) {
                    if (err <= problem.angular) return next
                    if (err < bestErr) {
                        best = next
                        bestErr = err
                    }
                }
                cur = next
            }
            return best
        }

        private fun clampedBoundaries(s: BSplineSurface, targets: List<Pair<Vec2, Vec3>>): Pinned {
            val u0 = s.knotsU.first()
            val u1 = s.knotsU.last()
            val v0 = s.knotsV.first()
            val v1 = s.knotsV.last()
            val epsU = (u1 - u0) * tolerance.linear
            val epsV = (v1 - v0) * tolerance.linear
            return Pinned(
                s.knotsU.count { it == u0 } > s.degreeU && targets.any { abs(it.first.x - u0) <= epsU },
                s.knotsU.count { it == u1 } > s.degreeU && targets.any { abs(it.first.x - u1) <= epsU },
                s.knotsV.count { it == v0 } > s.degreeV && targets.any { abs(it.first.y - v0) <= epsV },
                s.knotsV.count { it == v1 } > s.degreeV && targets.any { abs(it.first.y - v1) <= epsV },
            )
        }

        private fun restoreBoundary(s: BSplineSurface, ref: BSplineSurface, pin: Pinned): BSplineSurface {
            if (!pin.any) return s
            val rows = s.net.size
            val cols = s.net.first().size
            val fixed = List(rows) { i ->
                List(cols) { j ->
                    val onBorder = (pin.uLow && i == 0) || (pin.uHigh && i == rows - 1) ||
                        (pin.vLow && j == 0) || (pin.vHigh && j == cols - 1)
                    if (onBorder) ref.net[i][j] else s.net[i][j]
                }
            }
            return BSplineSurface(s.degreeU, s.degreeV, s.knotsU, s.knotsV, fixed, s.weights)
        }

        /**
         * The point of [rim], [edge]'s rim made anew, that the point at [t] along the edge went to: as far between the
         * rim's new corners as it lay between the edge's old ones, the way round a closed rim that passes nearest where
         * the edge's middle goes.
         */
        private fun onRim(rim: Curve, edge: Edge, t: Double): Vec3 {
            if (rim is BSplineCurve) return rim.point(t)
            val share = shareAlong(edge, t)
            val (start, end) = corners.getValue(edge.startVertex) to corners.getValue(edge.endVertex)
            if (rim is Line) return start + (end - start) * share
            val (from, to) = rim.parameter(start) to rim.parameter(end)
            val middle = edge.midpoint.let { it + guess(it) }
            val period = rim.period ?: return rim.point(from + (to - from) * share)
            val span = listOf(to - from, to - from - period, to - from + period).filter { abs(it) <= period }
                .minBy { rim.point(from + it / 2.0).distanceTo(middle) }
            return rim.point(from + span * share)
        }

        /** How far along [edge] the point at [t] lies, as a share of its length: its parameter's share where that runs with it. */
        private fun shareAlong(edge: Edge, t: Double): Double {
            val curve = edge.curve
            if (curve is Circle || curve is Line) return (t - edge.start) / (edge.end - edge.start)
            // Simpson's rule on the speed along the curve.
            val lengthTo = { to: Double ->
                val step = (to - edge.start) / LENGTH_STEPS
                (0..LENGTH_STEPS).sumOf { i ->
                    val weight = when {
                        i == 0 || i == LENGTH_STEPS -> 1.0
                        i % 2 == 1 -> 4.0
                        else -> 2.0
                    }
                    weight * curve.derivative(edge.start + step * i).length
                } * step / 3.0
            }
            return lengthTo(t) / lengthTo(edge.end)
        }

        override fun gone(p: Vec3): Vec3 {
            val was = this@BlendPatchAnew.surface
            return was.parameters(p).let { uv -> surface.point(uv) - was.point(uv) }
        }

        override val distance: Double by lazy {
            val middle = patch.edges.first().midpoint
            gone(middle) dot patch.normalAt(middle)
        }

        override val spine: Curve? get() = null

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = corners.minBy { it.key.position.distanceTo(p) }.value

        override fun section(edge: Edge, beside: Curve?): Curve =
            rims[edge] ?: notBuilt("an edge of the patch where rounds meet has no rim made anew")

        override fun touching(edge: Edge, beside: Face, on: Surface): Curve = section(edge, null)
    }

    private companion object {
        /** How many pieces each rim is read in, to say how far the patch goes along it. */
        const val RIM_POINTS = 16

        /** How many steps, an even number, a rim's length is summed over. */
        const val LENGTH_STEPS = 256

        /** How many steps a corner takes towards where the faces round it meet. */
        const val SETTLING = 8

        /** How near a rim's curve its cubic is written, as a share of the resolution. */
        const val RESAMPLED = 1e-2

        /** How many times the net is made finer, at most, to follow the rims. */
        const val REFINES = 4

        /** How near its rims the patch is to lie, as a share of the resolution. */
        const val FIT = 0.25
    }
}

/** Where [one] and [other] cross, or pass nearest, nearest [near]: Gauss–Newton steps on the gap between them. */
internal fun curvesCrossing(one: Curve, other: Curve, near: Vec3): Vec3 {
    val (s, t) = (0 until CROSSING_STEPS).fold(one.parameter(near) to other.parameter(near)) { (s, t), _ ->
        val gap = one.point(s) - other.point(t)
        val (a, b) = one.derivative(s) to other.derivative(t) * -1.0
        // The normal equations of the 2 by 2 least-squares step.
        val (aa, ab, bb) = Triple(a dot a, a dot b, b dot b)
        val (ga, gb) = (gap dot a) to (gap dot b)
        val determinant = aa * bb - ab * ab
        if (abs(determinant) <= 0.0) return@fold s to t
        (s - (bb * ga - ab * gb) / determinant) to (t - (aa * gb - ab * ga) / determinant)
    }
    return (one.point(s) + other.point(t)) / 2.0
}

/** How many steps two curves' crossing is sought in. */
private const val CROSSING_STEPS = 8

/** The middle of each piece of [knots] that reaches between [from] and [to]. */
private fun halves(knots: List<Double>, from: Double, to: Double): List<Double> =
    knots.zipWithNext().filter { (a, b) -> b > a && b > from && a < to }.map { (a, b) -> (a + b) / 2 }

private fun minSpan(knots: List<Double>, from: Double, to: Double): Double =
    knots.zipWithNext().filter { (a, b) -> b > a && b > from && a < to }.minOfOrNull { (a, b) -> b - a } ?: (to - from)

/** The point of [on] nearest [p]. */
private fun footOn(on: Surface, p: Vec3): Vec3 = on.point(on.parameters(p))

/**
 * The end of a round on [on], a cylinder, a torus or a pipe, at the place along its middle line nearest [near]: a circle of
 * its radius square to that line there, turning as [was], the plane its end turned in, turned.
 */
internal fun sectionOf(was: Frame, on: Surface, near: Vec3): Circle {
    val (at, along, radius) = when (on) {
        is Cylinder -> Triple(on.frame.origin + on.frame.z * ((near - on.frame.origin) dot on.frame.z), on.frame.z, on.radius)
        is Torus -> {
            val axis = on.frame.z
            val out = (near - on.frame.origin).let { it - axis * (it dot axis) }.normalized()
            Triple(on.frame.origin + out * on.major, axis cross out, on.minor)
        }
        is Pipe -> on.spine.parameter(near).let { t -> Triple(on.spine.point(t), on.spine.derivative(t).normalized(), on.radius) }
        else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a round's end is found only on a cylinder, a torus or a pipe")
    }
    val way = if ((along dot was.z) < 0.0) along * -1.0 else along
    val x = (was.x - way * (was.x dot way)).normalized()
    return Circle(Frame(at, x, way cross x), radius)
}

/**
 * The shortest step that takes the point to where each value, a surface's signed distance with its gradient in
 * [rows], is none to first order: the gradients' least-norm solution.
 */
private fun nearestStep(rows: List<Vec3>, values: List<Double>): Vec3 {
    val size = rows.size
    val gram = Array(size) { i -> DoubleArray(size) { j -> rows[i] dot rows[j] } }
    val right = values.toDoubleArray()
    // Gaussian elimination with partial pivoting, on at most three rows.
    for (column in 0 until size) {
        val pivot = (column until size).maxBy { abs(gram[it][column]) }
        gram[column] = gram[pivot].also { gram[pivot] = gram[column] }
        right[column] = right[pivot].also { right[pivot] = right[column] }
        if (abs(gram[column][column]) <= 0.0) return Vec3.ZERO
        for (row in column + 1 until size) {
            val factor = gram[row][column] / gram[column][column]
            for (k in column until size) gram[row][k] -= factor * gram[column][k]
            right[row] -= factor * right[column]
        }
    }
    val solved = DoubleArray(size)
    for (row in size - 1 downTo 0) {
        solved[row] = (right[row] - (row + 1 until size).sumOf { gram[row][it] * solved[it] }) / gram[row][row]
    }
    return rows.indices.fold(Vec3.ZERO) { step, i -> step + rows[i] * solved[i] }
}

private data class RimNormal(val uv: Vec2, val uvIn: Vec2, val normal: Vec3)

private data class Pinned(val uLow: Boolean, val uHigh: Boolean, val vLow: Boolean, val vHigh: Boolean) {
    val any: Boolean get() = uLow || uHigh || vLow || vHigh
}

private class PatchContext(
    val was: BSplineSurface,
    val baseRims: List<List<Pair<Vec3, Vec3>>>,
    val bounds: Pair<List<Double>, List<Double>>,
    val inside: (Vec3) -> Vec3,
    val fit: Double,
    val angular: Double,
)

private class PatchFit(
    val was: BSplineSurface,
    val targets: List<Pair<Vec2, Vec3>>,
    val rimNormals: List<RimNormal>,
    val fit: Double,
    val angular: Double,
) {
    fun fits(s: BSplineSurface): Boolean = targets.all { (uv, by) -> s.point(uv).distanceTo(was.point(uv) + by) <= fit }

    fun maxNormalError(s: BSplineSurface): Double = rimNormals.maxOf { rn -> (s.normal(rn.uv) cross rn.normal).length }
}
