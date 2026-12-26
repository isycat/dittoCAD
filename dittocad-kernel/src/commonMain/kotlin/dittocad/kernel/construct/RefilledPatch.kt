package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.CUBIC_DEGREE
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.cubicThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The face a corner between rounds is closed with, filled anew ([SmoothFill]) where a resize puts the rounds that end on
 * it: an edge between corners that stay is kept; a round made anew ends square across; and an edge on any other face runs
 * on it from corner to corner, on a flat one as the lines the rounds touch it along lead into it. [around] gives the faces
 * at each corner of the patch, and [neighbours] the face beyond each of its edges.
 */
internal class RefilledPatch(
    private val patch: Face,
    private val neighbours: Map<Edge, Face>,
    private val around: (Vertex) -> List<Face>,
    private val tolerance: Tolerance,
) : PatchAnew {
    override val face: FaceName get() = patch.name

    private val names = neighbours.values.mapTo(LinkedHashSet()) { it.name }

    private fun notBuilt(what: String): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(patch.edges.first().midpoint), listOf(patch.name) + names)

    override fun touches(face: Face): Boolean = face.name in names

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made =
        Filled(placing as? PatchPlacing ?: notBuilt("a patch where rounds meet is made anew only by a shift of faces"))

    private inner class Filled(private val placing: PatchPlacing) : RoundAnew.Made {
        private val vertices = patch.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()

        /** The lines two faces at each corner touch along, off the patch, where they now run. */
        private val lines: Map<Vertex, List<Curve>> = vertices.associateWith { vertex ->
            val faces = around(vertex)
            faces.flatMap {
                it.edges
            }.distinct().filter { edge -> vertex in listOf(edge.startVertex, edge.endVertex) && edge !in neighbours }
                .mapNotNull { edge ->
                    faces.filter { edge in it.edges }.takeIf { it.size == 2 && smoothAlong(edge, it[0], it[1], tolerance) }
                        ?.let { (a, b) -> placing.touchingCurve(edge, a, b) }
                }
        }

        /**
         * Where each corner now lies: where two of its [lines] cross, where it was if no face there moves, and else where
         * its one line crosses the end, square across, of the round made anew between it and a corner so found.
         */
        private val corners: Map<Vertex, Vec3> = run {
            val crossed = vertices.mapNotNull { vertex ->
                lines.getValue(vertex).takeIf { it.size > 1 }?.let { (one, other) -> vertex to curvesCrossing(one, other, vertex.position) }
            }.toMap()
            vertices.associateWith { vertex ->
                crossed[vertex] ?: vertex.position.takeIf { placing.stay(around(vertex) - patch) }
                    ?: lines.getValue(vertex).singleOrNull()?.let { squareFrom(vertex, it, crossed) }
                    ?: notBuilt("a corner of a patch between rounds is not found where a resize puts it")
            }
        }

        private fun squareFrom(vertex: Vertex, line: Curve, crossed: Map<Vertex, Vec3>): Vec3? =
            neighbours.entries.firstNotNullOfOrNull { (edge, beside) ->
                val other = if (edge.startVertex === vertex) edge.endVertex else edge.startVertex.takeIf { edge.endVertex === vertex }
                val on = anew(beside)
                crossed[other]?.let { corner -> on?.let { curvesCrossing(sectionOf(it.frame, it, corner), line, vertex.position) } }
            }

        /** The cylinder [beside] is made anew as, where it is. */
        private fun anew(beside: Face): Cylinder? = if (placing.stay(listOf(beside))) null else placing.standsFor(beside) as? Cylinder

        private val rims: Map<Edge, Curve> = neighbours.mapValues { (edge, beside) ->
            val (start, end) = corners.getValue(edge.startVertex) to corners.getValue(edge.endVertex)
            val on = placing.standsFor(beside)
            val stays = placing.stay(listOf(beside)) && start == edge.startVertex.position && end == edge.endVertex.position
            when {
                stays -> edge.curve
                on is Plane -> ledOn(edge, on, start to end)
                else -> anew(beside)?.let { round ->
                    sectionOf(round.frame, round, start).takeIf {
                        it.point(it.parameter(end)).distanceTo(end) <=
                            tolerance.linear
                    }
                        ?: endOn(round, start, end)
                }
                    ?: laidOn(edge, on, start to end)
            }
        }

        /** [edge] made anew on [on], a plane, between [ends]: it leaves each as it did, or as a line a round there touches [on] along runs. */
        private fun ledOn(edge: Edge, on: Plane, ends: Pair<Vec3, Vec3>): Curve {
            val curve = edge.curve
            val shorter = ends.first.distanceTo(ends.second) / curve.point(edge.start).distanceTo(curve.point(edge.end))
            val lead = { vertex: Vertex, t: Double ->
                val was = curve.derivative(t)
                val line = lines.getValue(vertex).firstOrNull()?.let { it.derivative(it.parameter(corners.getValue(vertex))).normalized() }
                val way = line?.let { if ((it dot was) < 0.0) it * -was.length else it * was.length } ?: was
                (way - on.frame.z * (way dot on.frame.z)) * (shorter * (edge.end - edge.start) / CUBIC_DEGREE)
            }
            val points = listOf(ends.first, ends.first + lead(edge.startVertex, edge.start)) +
                listOf(ends.second - lead(edge.endVertex, edge.end), ends.second)
            return BSplineCurve(CUBIC_DEGREE, List(points.size) { edge.start } + List(points.size) { edge.end }, points)
        }

        /** [edge] moved between [ends], leaving each the way it did, and laid on [on]. */
        private fun laidOn(edge: Edge, on: Surface, ends: Pair<Vec3, Vec3>): Curve {
            val (from, to) = (ends.first - edge.curve.point(edge.start)) to (ends.second - edge.curve.point(edge.end))
            return cubicThrough(edge.start, edge.end, tolerance.linear) { t ->
                val s = (t - edge.start) / (edge.end - edge.start)
                // Hermite's cubic from none to one, level at both.
                val moved = edge.curve.point(t) + from + (to - from) * (s * s * (1 + 2 * (1 - s)))
                on.point(on.parameters(moved))
            } ?: notBuilt("an edge of a patch between rounds is not laid on the face beside it")
        }

        /** The end of a round on [on], a cylinder, between the corners [start] and [end], in the plane through both nearest square to its axis. */
        private fun endOn(on: Cylinder, start: Vec3, end: Vec3): Curve? {
            val across = (end - start).normalized()
            val square = (on.frame.z - across * (on.frame.z dot across)).normalized()
            val middle = (start + end) / 2.0
            // Seen from either side of the plane the end turns one way or the other: from the side it runs on from [start] to [end].
            return listOf(square, -square).firstNotNullOfOrNull { out ->
                (intersect(Plane(Frame.fromZ(start, out)), on, tolerance) as? SurfaceIntersection.Curves)?.curves
                    ?.minByOrNull { it.point(it.parameter(middle)).distanceTo(middle) }
                    ?.takeIf { (it.derivative(it.parameter(middle)) dot across) > 0.0 }
            }
        }

        /** Where along its rim [edge] starts and ends. */
        private fun span(edge: Edge): Pair<Double, Double> {
            val rim = rims.getValue(edge)
            if (rim === edge.curve || rim is BSplineCurve) return edge.start to edge.end
            val (from, to) = rim.parameter(corners.getValue(edge.startVertex)) to rim.parameter(corners.getValue(edge.endVertex))
            // A round's end, less than half a turn, goes the shorter way round.
            val period = checkNotNull(rim.period)
            return from to listOf(to, to - period, to + period).minBy { abs(it - from) }
        }

        override val surface: Surface = SmoothFill(
            patch.loops.single().coedges.map { use ->
                val beside = placing.standsFor(neighbours.getValue(use.edge))
                val (from, to) = span(use.edge)
                FillRim(rims.getValue(use.edge), if (use.forward) from to to else to to from) { beside.normal(beside.parameters(it)) }
            },
            tolerance.linear,
        ).surface ?: notBuilt("a face filled between rounds does not keep to their ends")

        override fun gone(p: Vec3): Vec3 = placing.gone(neighbours.entries.minBy { (edge, _) -> edge.distanceTo(p) }.value, p)

        override val distance: Double = patch.edges.first().midpoint.let { gone(it) dot patch.normalAt(it) }

        override val spine: Curve? get() = null

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = corners.minBy { it.key.position.distanceTo(p) }.value

        override fun section(edge: Edge, beside: Curve?): Curve =
            rims[edge] ?: notBuilt("an edge no patch between rounds has was asked of it")

        override fun touching(edge: Edge, beside: Face, on: Surface): Curve = section(edge, null)
    }
}
