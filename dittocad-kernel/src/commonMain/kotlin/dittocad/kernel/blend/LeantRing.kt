package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/** The surface turned about [low]'s axis that runs straight from [low] to [high]: a plane, a cylinder or a cone. */
internal fun straightBetween(low: Circle, high: Circle, tolerance: Tolerance): Surface {
    val rise = (high.frame.origin - low.frame.origin) dot low.frame.z
    return when {
        abs(rise) <= tolerance.linear -> Plane(low.frame)
        abs(high.radius - low.radius) <= tolerance.linear -> Cylinder(low.frame, low.radius)
        else -> Cone(low.frame, low.radius, (high.radius - low.radius) / rise)
    }
}

/**
 * The face of a step that runs on round corners, leant: a ring between a chain of convex edges and the chain of
 * concave edges across from them, each piece of it between one edge of either chain. Each piece leans as a step of
 * its own does, to the plane or the cone straight between the lines its two edges are moved back to on the faces
 * beyond them, and the pieces meet along the lines between the corners of the two chains: smoothly where the chains
 * are smooth, at a crease where they turn a corner. Chains that do not close end at the faces the step ends at, and
 * the line between their ends there takes the place of the step's edge on that face.
 */
internal class LeantRing(private val on: Body, private val tolerance: Tolerance) {
    /** One piece of the ring: its convex edge [low] with the face [outer] beyond it, and its concave edge [high] with [inner]. */
    class Piece(val outer: Face, val low: Edge, val inner: Face, val high: Edge)

    /** The [body] with the ring leant, and for each piece the edges that took the place of its convex and its concave one. */
    class Made(val body: Body, val rims: List<Pair<Edge, Edge>>) {
        companion object {
            /** What the piece of the face called [between] beside the face called [outer] is called. */
            fun named(between: FaceName, outer: FaceName): FaceName = FaceName("${between.value}~[${outer.value}]")
        }
    }

    /** The edges and vertices one chain's move back makes, each under the one it takes the place of. */
    private class Side(val vertices: Map<Vertex, Vertex>, val edges: Map<Edge, Edge>)

    /**
     * The body with [between], the ring of [pieces], leant: its convex chain moved [alongOuter] back across the faces
     * beyond it and its concave chain [alongInner]; null where the ring is not such a ring, or a chain cannot move so.
     */
    fun leant(between: Face, pieces: List<Piece>, alongOuter: Double, alongInner: Double): Made? {
        val chains = listOf(pieces.map { it.low to it.outer }, pieces.map { it.high to it.inner })
        val chained = chains.flatten().map { it.first }.toSet()
        val corners = chains.map { chain -> chain.flatMap { (edge, _) -> listOf(edge.startVertex, edge.endVertex) }.toSet() }
        // Between its two chains and nothing else but an edge across it at either end of them, from one chain's end to
        // the other's: any other edge of it would lie on the face no longer.
        val ends = between.loops.flatMap { loop -> loop.coedges.map { it.edge } }.filter { it !in chained }
        val across = ends.all { edge ->
            corners.all { of -> listOf(edge.startVertex, edge.endVertex).count { it in of } == 1 }
        }
        val beside = between.edges.toSet()
        val sides = if (across) listOfNotNull(back(chains[0], beside, alongOuter), back(chains[1], beside, alongInner)) else emptyList()
        return sides.takeIf { it.size == chains.size }?.let { (low, high) -> made(between, pieces, Ring(low, high, ends)) }
    }

    /** A ring's two chains moved back, and the edges across it at the chains' [ends]. */
    private class Ring(val low: Side, val high: Side, val ends: List<Edge>) {
        val edges: Map<Edge, Edge> = low.edges + high.edges
    }

    /** The line across a ring between two moved corners, and whether it runs from the convex chain to the concave one. */
    private class Across(val edge: Edge, val inward: Boolean) {
        val inner: Vertex get() = if (inward) edge.endVertex else edge.startVertex
    }

    /**
     * The line across the ring from each corner of the convex chain to the corner of the concave one beside it: in place
     * of the edge across the ring there, running as it runs, at a chain's end, and between two pieces elsewhere.
     */
    private fun across(pieces: List<Piece>, uses: Map<Edge, Coedge>, ring: Ring): Map<Vertex, Across> {
        val moved = ring.low.vertices + ring.high.vertices
        val ended = ring.ends.associate { end ->
            val inward = end.startVertex in ring.low.vertices
            (if (inward) end.startVertex else end.endVertex) to
                Across(straight(moved.getValue(end.startVertex), moved.getValue(end.endVertex)), inward)
        }
        val joined = pieces.associate { piece ->
            val (from, to) = uses.getValue(piece.low).endVertex to uses.getValue(piece.high).startVertex
            from to Across(straight(moved.getValue(from), moved.getValue(to)), true)
        }
        return joined + ended
    }

    private fun made(between: Face, pieces: List<Piece>, ring: Ring): Made? {
        val uses = between.loops.flatMap { it.coedges }.associateBy { it.edge }
        val across = across(pieces, uses, ring)
        val ended = ring.ends.associateWith { end ->
            across.getValue(
                if (end.startVertex in
                    ring.low.vertices
                ) {
                    end.startVertex
                } else {
                    end.endVertex
                },
            ).edge
        }
        val edges = ring.edges + ended
        val faces = pieces.map { piece ->
            val (convex, concave) = uses.getValue(piece.low) to uses.getValue(piece.high)
            val (there, back) = across[convex.endVertex] to across[convex.startVertex]
            val meet = there?.inner === ring.high.vertices[concave.startVertex] && back?.inner === ring.high.vertices[concave.endVertex]
            val surface = surface(edges.getValue(piece.low), edges.getValue(piece.high))
            if (!meet || surface == null ||
                !listOf(there!!, back!!).all { surface.signedDistance(it.edge.midpoint).let(::abs) <= tolerance.linear }
            ) {
                return null
            }
            val loop = Loop(
                listOf(
                    convex.copy(edge = edges.getValue(piece.low)),
                    Coedge(there.edge, there.inward),
                    concave.copy(edge = edges.getValue(piece.high)),
                    Coedge(back.edge, !back.inward),
                ),
            )
            val middle = (edges.getValue(piece.low).midpoint + edges.getValue(piece.high).midpoint) / 2.0
            val forward = (surface.normal(surface.parameters(middle)) dot between.normalAt(piece.low.midpoint)) > 0.0
            Face(surface, forward, listOf(loop), Made.named(between.name, piece.outer.name), between.origins)
        }
        val kept = on.faces.filter { it !== between }.map { face ->
            if (face.loops.none { loop -> loop.coedges.any { it.edge in edges } }) {
                face
            } else {
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { use -> use.copy(edge = edges[use.edge] ?: use.edge) }) }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            }
        }
        // A line across the ring at a chain's end lies on the face that ended the ring there, as the edge it replaces did.
        val flush = ring.ends.all { end ->
            on.facesOn(end).filter {
                it !== between
            }.all { abs(it.surface.signedDistance(ended.getValue(end).midpoint)) <= tolerance.linear }
        }
        return if (flush) Made(Body(kept + faces, on.motion), pieces.map { edges.getValue(it.low) to edges.getValue(it.high) }) else null
    }

    /** The surface straight between [low] and [high]: the plane through two lines, or the surface turned about two circles' axis. */
    private fun surface(low: Edge, high: Edge): Surface? {
        val (a, b) = low.curve to high.curve
        return when {
            a is Circle && b is Circle -> straightBetween(a, b, tolerance)
            a is Line -> {
                val along = a.direction.normalized()
                val over = (high.midpoint - low.midpoint).let { it - along * (it dot along) }
                over.takeIf { it.length > tolerance.linear }?.let { Plane(Frame(low.midpoint, along, it.normalized())) }
            }
            else -> null
        }
    }

    private fun straight(from: Vertex, to: Vertex): Edge {
        val way = to.position - from.position
        return Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to)
    }

    /**
     * The chain of [edges], each with the face beyond it, moved [far] back across those faces: each corner of it along
     * the straight edge that leaves the chain there, to where the lines [far] back on the faces either side of that edge
     * meet it, and each edge to the line or circle through its two corners moved so. Null where an edge leaving the chain
     * is not straight, is too short, or is not met by both lines at one point.
     */
    private fun back(edges: List<Pair<Edge, Face>>, beside: Set<Edge>, far: Double): Side? {
        val chain = edges.map { it.first }.toSet()
        val corners = chain.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        val leaving = corners.associateWith { corner -> on.edgesAt[corner].orEmpty().filter { it !in beside } }
        val moved = corners.mapNotNull { corner ->
            val reached = leaving.getValue(corner).singleOrNull()?.let { leaves ->
                edges.filter { (edge, _) -> edge.startVertex === corner || edge.endVertex === corner }
                    .map { (edge, face) -> reach(corner, leaves, edge, face, far) }
            }
            reached?.takeIf { it.isNotEmpty() && it.all { at -> at != null && at.distanceTo(it.first()!!) <= tolerance.linear } }
                ?.let { corner to Vertex(it.first()!!) }
        }.toMap()
        val shortened = leaving.values.flatten().distinct().mapNotNull { leaves -> shortened(leaves, moved)?.let { leaves to it } }
        val rims = chain.mapNotNull { edge -> rim(edge, moved[edge.startVertex], moved[edge.endVertex])?.let { edge to it } }
        val whole = moved.size == corners.size && shortened.size == corners.size && rims.size == chain.size
        return if (whole) Side(moved, rims.toMap() + shortened) else null
    }

    /** Where along [leaves], the straight edge leaving a chain at [corner], the line [far] back from [edge] on [face] meets it. */
    private fun reach(corner: Vertex, leaves: Edge, edge: Edge, face: Face, far: Double): Vec3? {
        val line = leaves.curve as? Line
        val use = on.usesOf[edge].orEmpty().singleOrNull { it.first === face }?.second
        if (line == null || use == null) return null
        val away = line.direction.normalized().let { if (leaves.startVertex === corner) it else -it }
        val at = corner.position
        val along = edge.curve.derivative(if (edge.startVertex === corner) edge.start else edge.end).normalized()
        val back = face.normalAt(at) cross (if (use.forward) along else -along)
        val rate = away dot back
        val length = abs(leaves.end - leaves.start) * line.direction.length
        return (far / rate).takeIf { rate > tolerance.angular && it < length - tolerance.linear }?.let { at + away * it }
    }

    /** [leaves] ending at the moved corner in place of the corner it left a chain at. */
    private fun shortened(leaves: Edge, moved: Map<Vertex, Vertex>): Edge? {
        val (first, last) = moved[leaves.startVertex] to moved[leaves.endVertex]
        return when {
            first != null && last == null -> Edge(leaves.curve, leaves.curve.parameter(first.position), leaves.end, first, leaves.endVertex)
            first == null && last != null -> Edge(
                leaves.curve,
                leaves.start,
                leaves.curve.parameter(last.position),
                leaves.startVertex,
                last,
            )
            else -> null
        }
    }

    /** [edge] moved to run from [first] to [last]: the line shifted so, or the circle about the same axis through them. */
    private fun rim(edge: Edge, first: Vertex?, last: Vertex?): Edge? {
        if (first == null || last == null) return null
        val curve: Curve? = when (val curve = edge.curve) {
            is Line -> Line(curve.origin + (first.position - edge.curve.point(edge.start)), curve.direction)
            is Circle -> (first.position - curve.frame.origin).let { off ->
                val height = off dot curve.frame.z
                Circle(curve.frame.copy(origin = curve.frame.origin + curve.frame.z * height), (off - curve.frame.z * height).length)
            }
            else -> null
        }
        val fits = curve != null && curve.point(edge.start).distanceTo(first.position) <= tolerance.linear &&
            curve.point(edge.end).distanceTo(last.position) <= tolerance.linear
        return if (fits) Edge(curve!!, edge.start, edge.end, first, last) else null
    }
}
