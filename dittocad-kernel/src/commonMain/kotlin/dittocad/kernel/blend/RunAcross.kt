package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin

/**
 * Two fillets of one radius sharing a flat face `s` at a corner, whose other faces `x` and `y` meet there in an edge `g`
 * that ends a little way off, where both run on smoothly into a flat face `w` between them: the floor of a pocket whose
 * two rounded sides run into each other past its corner, with a wall across them. The ball rolls along `s` from `x`
 * across the tip of `w` onto `y` and never comes to `g`, which it covers whole with the end of `w` beside it. The
 * fillets end on the ball's arcs where its contact crosses from `x` to `w` and from `w` to `y`, and between them it
 * sweeps a cylinder of its own along `s` and `w`, a face that touches neither blended edge.
 */
internal class RunAcross(
    private val a: Ending,
    private val b: Ending,
    private val g: Edge,
    /** The faces' turns at the far end of `g`, the end away from the fillets' corner. */
    private val beyond: List<Turn>,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
    /** The resolution the body was made at: a file's faces that run on into each other meet only as nearly as it fits. */
    private val fit: Tolerance = tolerance,
) {
    private val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
    private val x = other(a)
    private val y = other(b)
    private val far = beyond.first().arriving.endVertex
    private val near = maxOf(a.size * SMOOTH, fit.linear)

    private fun other(ending: Ending) = if (ending.first === s) ending.second else ending.first

    /** The edge at the far end of `g` between [f] and [h]; null where they share none there. */
    private fun seam(f: Face, h: Face): Edge? {
        val edges = beyond.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        return edges.singleOrNull { edge ->
            beyond.count { (it.arriving.edge === edge || it.leaving.edge === edge) && (it.face === f || it.face === h) } == 2
        }
    }

    /** The face past `g`'s end that both `x` and `y` run on into smoothly; null where there is none for a ball on `s` to cross. */
    private fun across(): Face? {
        val w = beyond.map(Turn::face).distinct().takeIf { it.size == FACES_BEYOND }?.singleOrNull { it !== x && it !== y } ?: return null
        val rolled = s.surface is Plane && !a.flat && !b.flat && abs(a.size - b.size) <= tolerance.linear
        if (!rolled) return null
        if (w.surface is Cylinder) return w
        val smooth = listOf(x, y).all { (it.normalAt(far.position) - w.normalAt(far.position)).length <= SMOOTH }
        return w.takeIf { w.surface is Plane && smooth }
    }

    /** [from], one of the fillets' faces, meeting [into] past `g`'s end at [at] with a crease, a turn of [turn]. */
    class Crease(val from: Face, val into: Face, val at: Vec3, val turn: Double)

    /**
     * Where `x` or `y` runs on into the one face past `g`'s end with a crease: a turn larger than a smooth one, as a ball
     * rolls across, and no larger than [CREASE], as a file's two faces that were meant to meet smoothly turn where the
     * system that wrote it fitted them; null where neither does. The larger turn where both do.
     */
    fun crease(): Crease? {
        val w = beyond.map(Turn::face).distinct().takeIf { it.size == FACES_BEYOND }?.singleOrNull { it !== x && it !== y } ?: return null
        val at = far.position
        return listOf(x, y).map { it to turnBetween(it.normalAt(at), w.normalAt(at)) }
            .filter { (_, turn) -> turn > SMOOTH && turn <= CREASE }
            .maxByOrNull { it.second }
            ?.let { (from, turn) -> Crease(from, w, at, turn) }
    }

    /** The joint, or null where no such face lies past `g`'s end or the ball's contact does not cross onto it. */
    fun joint(): Joint? {
        val w = across() ?: return null
        val seams = listOf(seam(x, w) ?: return null, seam(y, w) ?: return null)
        if (w.surface is Cylinder) return listOf(-a.size, a.size).firstNotNullOfOrNull { overCylinder(w, seams, it) }
        val onto = listOf(a.contactOn(x), b.contactOn(y)).zip(seams).map { (contact, seam) -> crossed(contact, seam) ?: return null }
        val out = w.normalAt(far.position)
        // The ball touches `w` from one side or the other: from the side it lies its radius off `s` on.
        val way = listOf(1.0, -1.0).firstOrNull { way ->
            onto.all { abs(abs(s.surface.signedDistance(it + out * (a.size * way))) - a.size) <= near }
        } ?: return null
        val centres = onto.map { it + out * (a.size * way) }
        val axis = (centres[1] - centres[0]).takeIf { it.length > tolerance.linear }?.normalized() ?: return null
        val (onW, onS) = onto.map(::Vertex) to centres.map { Vertex(s.surface.point(s.surface.parameters(it))) }
        val arcs = centres.indices.map { index ->
            val reach = (onW[index].position - centres[index]) + (onS[index].position - centres[index])
            along(Circle(Frame.fromZ(centres[index], axis), a.size), onS[index], onW[index], centres[index] + reach.normalized() * a.size)
        }
        val (alongS, alongW) = segment(onS[0], onS[1]) to segment(onW[0], onW[1])
        val cylinder = Cylinder(Frame.fromZ(centres[0], axis), a.size)
        return Bridge(w, seams, onS, onW, Outline(arcs, alongS, alongW)).joint(cylinder, way < 0.0)
    }

    // The ball crosses a cylinder between the seams on the ellipse cut out by the offset plane.
    private fun overCylinder(w: Face, seams: List<Edge>, size: Double): Joint? {
        fun offset(face: Face) = face.surface.offset(if (face.forward) size else -size)
        val cut = tried { intersect(offset(s), offset(w), tolerance) } as? SurfaceIntersection.Curves
        val path = cut?.curves?.singleOrNull() as? Ellipse ?: return null
        val rail = footOf(path, w.surface, tolerance)
        val onW = seams.map { Vertex(crossed(rail, it) ?: return null) }
        val (from, to) = onW.map { path.point(rail.parameter(it.position)) }
        return if (leadsAway(to - from)) RollOver(w, path, rail, onW).joint(seams, size < 0.0) else null
    }

    private fun leadsAway(way: Vec3): Boolean {
        val startsHere = a.edge.startVertex === g.startVertex || a.edge.startVertex === g.endVertex
        val into = a.edge.curve.derivative(if (startsHere) a.edge.start else a.edge.end) * (if (startsHere) -1.0 else 1.0)
        return (way dot into.normalized()) > tolerance.linear
    }

    /** The ball rolling over the cylinder [w] along [path], touching it along [rail] between the ends [onW]. */
    private inner class RollOver(val w: Face, val path: Ellipse, rail: Curve, val onW: List<Vertex>) {
        private val sides = listOf(x, y)
        private val ends = listOf(a, b)
        private val floor = footOf(path, s.surface, tolerance)
        private val places = onW.map { rail.parameter(it.position) }
        private val onS = places.map { Vertex(floor.point(it)) }
        private val alongS = along(floor, onS[0], onS[1], far.position)
        private val alongW = along(rail, onW[0], onW[1], far.position)

        fun joint(seams: List<Edge>, forward: Boolean): Joint? {
            val missed = ends.indices.flatMap { gapsAt(it) ?: return null }.toMap()
            val gaps = missed.filterValues { it > tolerance.linear }
            val arcs = ends.indices.map(::arcAt)
            val stray = arcs.indices.associate { i -> arcs[i] to (strayOf(arcs[i], i, gaps) ?: return null) }
            val pipe = Pipe(path, a.size, s.surface, -PI)
            return Bridge(w, seams, onS, onW, Outline(arcs, alongS, alongW))
                .joint(pipe, forward, gaps, stray.filterValues { it > tolerance.linear })
        }

        /** How far the blend at end [i] ends from where the ball touches the wall and the floor there; null where it is no smooth end. */
        private fun gapsAt(i: Int): List<Pair<Vertex, Double>>? {
            val (to, side) = onW[i] to sides[i]
            val limit = limitOn(side)
            if ((w.normalAt(to.position) - side.normalAt(to.position)).length * a.size > limit) return null
            val gaps = listOf(to to missed(ends[i].contactOn(side), to), onS[i] to missed(ends[i].contactOn(s), onS[i]))
            return gaps.takeIf { found -> found.none { it.second > limit } }
        }

        private fun arcAt(i: Int): Edge {
            val centre = path.point(places[i])
            val axis = path.derivative(places[i]).normalized()
            val reach = (onW[i].position - centre) + (onS[i].position - centre)
            return along(Circle(Frame.fromZ(centre, axis), a.size), onS[i], onW[i], centre + reach.normalized() * a.size)
        }

        private fun strayOf(arc: Edge, i: Int, gaps: Map<Vertex, Double>): Double? {
            val gap = abs(ends[i].surface.signedDistance(arc.midpoint))
            return if (gap > limitOn(sides[i])) null else maxOf(gap, gaps[onS[i]] ?: 0.0, gaps[onW[i]] ?: 0.0)
        }
    }

    /** The edges round the bridging face: an arc at each end, and between them along the floor and along the wall. */
    private class Outline(val arcs: List<Edge>, val alongS: Edge, val alongW: Edge)

    private inner class Bridge(val w: Face, val seams: List<Edge>, val onS: List<Vertex>, val onW: List<Vertex>, outline: Outline) {
        private val arcs = outline.arcs
        private val alongS = outline.alongS
        private val alongW = outline.alongW

        fun joint(
            surface: Surface,
            forward: Boolean,
            gaps: Map<Vertex, Double> = emptyMap(),
            stray: Map<Edge, Double> = emptyMap(),
        ): Joint {
            val loop = closedLoop(listOf(arcs[0], alongW, arcs[1], alongS), surface, forward)
            return Joint(
                loose = gaps,
                looseEdges = stray,
                contacts = mapOf((a.edge to s) to onS[0], (a.edge to x) to onW[0], (b.edge to s) to onS[1], (b.edge to y) to onW[1]),
                links = mapOf(s to listOf(alongS)),
                blendEnds = mapOf(a.edge to listOf(arcs[0]), b.edge to listOf(arcs[1])),
                corners = listOf(Face(surface, forward, listOf(loop), cornerName(listOf(s, w)))),
                past = Past(far, setOf(g), mapOf(seams[0] to onW[0], seams[1] to onW[1]), mapOf(w to listOf(alongW))),
            )
        }
    }

    private fun limitOn(face: Face): Double = if (face.surface is BSplineSurface) maxOf(near, LOOSEST_FIT) else near

    private fun missed(curve: Curve, end: Vertex): Double = curve.point(curve.parameter(end.position)).distanceTo(end.position)

    /** Where [contact] crosses [seam] between its ends, past the end of `g`; null where it does not. */
    private fun crossed(contact: Curve, seam: Edge): Vec3? {
        val at = tried { crossingNear(contact, seam.curve, far.position, tolerance.copy(linear = near)) } ?: return null
        val along = seam.parameterOf(at)
        return at.takeIf { along > seam.start && along < seam.end && it.distanceTo(far.position) > tolerance.linear }
    }

    private companion object {
        const val FACES_BEYOND = 3

        /** The largest turn between two faces read as a crease where they were meant to run on smoothly: about half a degree. */
        const val CREASE = 1e-2

        /** The angle between two unit normals, [p] and [q]: exact however small, as an arc cosine is not. */
        fun turnBetween(p: Vec3, q: Vec3): Double = 2.0 * asin(((p - q).length / 2.0).coerceAtMost(1.0))
    }
}
