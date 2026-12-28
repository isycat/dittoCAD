package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The rounds of a step that runs on straight sides round sharp corners, each side of its own width and with its own
 * radii: a boss with sharp corners set in unevenly on its base, or one whose sides are rounded unevenly. Along a side
 * the section is one all the way ([StepSection.carried]), so its rounds are cylinders. At a corner each side's rounds
 * are carried straight on and end where they cut the next side's, as the mitres of ordinary rounds do, whichever of
 * the next side's faces that is: no face is made up between them.
 *
 * Every side's section falls all the way from the wall beyond its concave edge to the one beyond its convex edge, so
 * at a corner the two sides' sections cut each other in one line that falls with them: it is worked out from height to
 * height, where the one side's section or the other's goes over from one face to the next.
 */
internal class SharpStep(private val body: Body, private val between: Face, private val pieces: List<Piece>, private val how: How) {
    /** A side: its convex edge [rim] with the face [outer] beyond it, its concave edge [root] with the face [inner] beyond it, and the radii there. */
    class Piece(
        val rim: Edge,
        val outer: Face,
        val root: Edge,
        val inner: Face,
        val round: Double,
        val fill: Double,
        val holdOutside: Boolean = false,
    )

    /** The [name] the rounds are called by, and what ends the build where the faces are too short for them. */
    class How(val name: String, val tolerance: Tolerance, val refuse: () -> Nothing)

    private val tolerance = how.tolerance
    private val up = between.normalAt(pieces.first().root.midpoint)

    /** The kinds of face a side's section falls through, in order. */
    private enum class Part { WALL, FILL, FLOOR, ROUND, OUTER }

    /** Where a side's section, [across] from its concave edge and at a height, goes over from [above] to [below]. */
    private class Station(val above: Part, val below: Part, val at: Vec2)

    /** One side as the ring runs, [use] its concave edge in the step's face. */
    private inner class Side(val piece: Piece, val use: Coedge) {
        val along: Vec3 = (use.endVertex.position - use.startVertex.position).normalized()
        val across: Vec3 = up cross along
        private val origin = use.startVertex.position
        private val section = piece.rim.startVertex.position.let { p ->
            StepSection.across(origin + across * ((p - origin) dot across), origin, piece.outer, between, piece.inner)
        }
        private val laid = section.carried(piece.round, piece.fill, tolerance.linear, piece.holdOutside) ?: how.refuse()

        /** Where the section goes over from face to face, from the top down. */
        val stations: List<Station> = laid.run {
            listOf(Station(Part.WALL, Part.FILL, top)) +
                (
                    touch?.let { listOf(Station(Part.FILL, Part.ROUND, it)) }
                        ?: listOf(Station(Part.FILL, Part.FLOOR, rest.first), Station(Part.FLOOR, Part.ROUND, rest.second))
                    ) + Station(Part.ROUND, Part.OUTER, bottom)
        }

        fun point(at: Vec2): Vec3 = origin + across * at.x + up * at.y

        /** How far across from the concave edge the section is at [height], on [part] of it. */
        fun reach(part: Part, height: Double): Double = laid.reach(part.ordinal, height)

        fun radius(part: Part): Double = if (part == Part.FILL) piece.fill else piece.round

        /** How far across from the concave edge the axis of the round on [part] is. */
        fun foot(part: Part): Double = (if (part == Part.FILL) laid.concave else laid.convex).x

        /** Whether [part] is a round that touches the step's face, as an ordinary one does. */
        fun leaves(part: Part): Boolean = when (part) {
            Part.FILL -> abs(laid.concave.y - piece.fill) <= tolerance.linear
            Part.ROUND -> abs(laid.convex.y + piece.round) <= tolerance.linear
            else -> false
        }

        fun surface(part: Part): Surface = when (part) {
            Part.WALL -> piece.inner.surface
            Part.FLOOR -> between.surface
            Part.OUTER -> piece.outer.surface
            Part.FILL -> Cylinder(Frame.fromZ(point(laid.concave), along, -across), piece.fill)
            Part.ROUND -> Cylinder(Frame.fromZ(point(laid.convex), along, across), piece.round)
        }.let { made -> surfaces.getOrPut(part) { made } }

        private val surfaces = mutableMapOf<Part, Surface>()
    }

    /** A piece of a corner's line, run down, between the part of the side before it and the one after; no [edge] between two of the step's face. */
    private class Rung(val before: Part?, val after: Part?, val edge: Along?)

    /** Where two sides meet, or one ends: its [rungs] from the top down, and where each side's stations come to it. */
    private class Corner(val rungs: List<Rung>, val before: List<Vertex>, val after: List<Vertex>, val top: Vertex, val bottom: Vertex)

    /** The place at [height] of the corner of [a] and [b], as far [across] from each one's concave edge. */
    private fun place(a: Side, b: Side, across: Vec2, height: Double): Vec3 {
        val corner = b.use.startVertex.position
        // Off the corner by p·a + q·b, square on each side the reach asked for.
        val turn = a.across dot b.across
        val square = 1.0 - turn * turn
        val (p, q) = (across.x - across.y * turn) / square to (across.y - across.x * turn) / square
        return corner + a.across * p + b.across * q + up * height
    }

    private fun cut(a: Surface, b: Surface, from: Vertex, to: Vertex): Along = ending(a, b, from, to, tolerance) ?: how.refuse()

    /**
     * Where the round on [part] of [a] cuts the one on the same part of [b], both ordinary rounds on the step's face
     * and of different radii, from [from] down to [to]. They have one tangent plane where they leave the face, so there
     * neither tells which way the line runs. Looked at by the angle the smaller one has turned through off the face,
     * each reach is 2·s·√(r·R − r²·s²) with s the sine of half that angle: smooth from the face on.
     */
    private fun offTheFace(a: Side, b: Side, part: Part, from: Vertex, to: Vertex): Along {
        val sides = listOf(a, b)
        val least = sides.minOf { it.radius(part) }
        val way = if (part == Part.ROUND) 1.0 else -1.0
        val origin = place(a, b, Vec2(a.foot(part), b.foot(part)), 0.0)
        val at = { angle: Double, rate: Boolean ->
            val (s, c) = sin(angle / 2) to cos(angle / 2)
            val (p, q) = sides.map {
                val root = sqrt(least * it.radius(part) - least * least * s * s)
                way * if (rate) c * (root - least * least * s * s / root) else 2 * s * root
            }
            val height = -way * least * if (rate) sin(angle) else 1.0 - cos(angle)
            place(a, b, Vec2(p, q), height) - place(a, b, Vec2(0.0, 0.0), 0.0)
        }
        val angle = { v: Vertex -> acos((1.0 - abs(v.position.minus(origin) dot up) / least).coerceIn(-1.0, 1.0)) }
        val (first, last) = listOf(from, to).sortedBy(angle)
        val curve = hermiteThrough({ origin + at(it, false) }, { at(it, true) }, angle(first), angle(last), tolerance.linear)
        return Along(Edge(curve, angle(first), angle(last), first, last), first === from)
    }

    /** The line between the first of [parts] of [a] and the second of [b] from [from] down to [to]. */
    private fun mitre(a: Side, b: Side, parts: Pair<Part, Part>, from: Vertex, to: Vertex): Along {
        val (part, other) = parts
        val ordinary = part == other && a.leaves(part) && b.leaves(part)
        val uneven = ordinary && abs(a.radius(part) - b.radius(part)) > tolerance.linear
        return if (uneven) offTheFace(a, b, part, from, to) else cut(a.surface(part), b.surface(other), from, to)
    }

    /** The corner between side [a] and the next one, [b]. */
    private fun corner(a: Side, b: Side): Corner {
        val sides = listOf(a, b)
        val at = mutableListOf(0, 0)
        val part = { i: Int -> at[i].let { n -> sides[i].stations.getOrNull(n)?.above ?: Part.OUTER } }
        val ends = sides.map { mutableListOf<Vertex>() }
        val rungs = mutableListOf<Rung>()
        var last: Vertex? = null
        val go = { to: Vertex ->
            last?.takeIf { it !== to }?.let { from ->
                val edge = if (part(0) == Part.FLOOR && part(1) == Part.FLOOR) null else mitre(a, b, part(0) to part(1), from, to)
                rungs += Rung(part(0), part(1), edge)
            }
            last = to
        }
        while (sides.indices.any { at[it] < sides[it].stations.size }) {
            val height = sides.indices.mapNotNull { sides[it].stations.getOrNull(at[it])?.at?.y }.max()
            // A side's flat part starts and ends at one height: every side goes over to it first, and off it after.
            val due = sides.indices.map { i -> sides[i].stations.getOrNull(at[i])?.takeIf { height - it.at.y <= tolerance.linear } }
            val reach = sides.indices.map { i -> due[i]?.at?.x ?: sides[i].reach(part(i), height) }
            val vertex = Vertex(place(a, b, Vec2(reach[0], reach[1]), height))
            go(vertex)
            due.forEachIndexed { i, station -> if (station != null) ends[i].add(vertex).also { at[i]++ } }
        }
        val all = ends.flatten()
        return Corner(
            rungs,
            ends[0],
            ends[1],
            all.first { v -> all.none { height(it) > height(v) } },
            all.first { v ->
                all.none {
                    height(it) <
                        height(v)
                }
            },
        )
    }

    private fun height(v: Vertex): Double = v.position dot up

    /** The end of [side] at the flat face [across] it, the side coming to it or, [starts], leaving it. */
    private fun end(side: Side, across: Face, starts: Boolean): Corner {
        val plane = across.surface as Plane
        val on = side.stations.map { station ->
            val from = side.point(station.at)
            Vertex(from - side.along * (plane.signedDistance(from) / (plane.normal(plane.parameters(from)) dot side.along)))
        }
        val rungs = on.zipWithNext().mapIndexed { i, (from, to) ->
            val part = side.stations[i].below
            val edge = if (part == Part.FLOOR) straight(from, to) else cut(side.surface(part), plane, from, to)
            if (starts) Rung(null, part, edge) else Rung(part, null, edge)
        }
        return Corner(rungs, on, on, on.first(), on.last())
    }

    private fun straight(from: Vertex, to: Vertex): Along {
        val way = to.position - from.position
        return Along(Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to), true)
    }

    /** The one edge that runs on from [vertex] between [a] and [b]. */
    private fun upright(a: Face, b: Face, vertex: Vertex): Edge? =
        a.edges.singleOrNull { it in b.edges && (it.startVertex === vertex || it.endVertex === vertex) }

    /** The body with the rounds; null where the step is not one of straight sides round sharp corners. */
    fun made(): Body? {
        val flat = pieces.all { p ->
            val (rim, root) = (p.rim.curve as? Line)?.direction to (p.root.curve as? Line)?.direction
            rim != null && root != null && (rim cross root).length <= tolerance.angular && p.outer.surface is Plane &&
                p.inner.surface is Plane
        }
        val order = if (flat && between.surface is Plane) sides() else null
        val made = order?.let { (sides, closed) -> laid(sides, closed) } ?: return null
        if (BodyCheck.newFindings(made, listOf(body), tolerance.over(body)).isNotEmpty()) how.refuse()
        return made
    }

    /** The sides as the step's face's loop runs along the concave edges, and whether they close; null where they are not one run. */
    private fun sides(): Pair<List<Side>, Boolean>? {
        val by = pieces.associateBy { it.root }
        val loop = between.loops.singleOrNull { loop -> loop.coedges.any { it.edge in by } }?.coedges ?: return null
        val closed = loop.size == pieces.size && between.loops.size == 2
        val first = if (closed) {
            0
        } else {
            loop.indices.firstOrNull { loop[it].edge in by && loop[(it + loop.size - 1) % loop.size].edge !in by }
                ?: return null
        }
        val run = loop.indices.map { loop[(first + it) % loop.size] }.takeWhile { it.edge in by }
        val open = between.loops.size == 1 && loop.size == 2 * pieces.size + 2
        val sharp = run.zipWithNext().plus(if (closed) listOf(run.last() to run.first()) else emptyList()).all { (a, b) ->
            val (from, to) = listOf(a, b).map { (it.endVertex.position - it.startVertex.position).normalized() }
            (from cross to).length > tolerance.angular
        }
        val whole = run.size == pieces.size && (closed || open)
        return if (whole && sharp) run.map { Side(by.getValue(it.edge), it) } to closed else null
    }

    /** What takes the place of each edge of the body the rounds change, in its own sense. */
    private val swaps = mutableMapOf<Edge, List<Along>>()

    /** Ends the edge that runs on from [at] between [a] and [b] at [to] instead; false where there is no one such edge. */
    private fun shorten(a: Face, b: Face, at: Vertex, to: Vertex): Boolean {
        val edge = upright(a, b, at) ?: return false
        swaps[edge] = listOf(Along(shortened(edge, at, to), true))
        return true
    }

    /** The end of [side]'s convex edge where the step runs on from it, [ahead], or where it starts. */
    private fun rimEnd(side: Side, ahead: Boolean): Vertex {
        val rim = side.piece.rim
        val forward = ((rim.endVertex.position - rim.startVertex.position) dot side.along) > 0.0
        return if (forward == ahead) rim.endVertex else rim.startVertex
    }

    private fun laid(sides: List<Side>, closed: Boolean): Body? {
        val joined = sides.zipWithNext() + if (closed) listOf(sides.last() to sides.first()) else emptyList()
        val corners = joined.map { (a, b) -> corner(a, b) }
        val found = joined.zip(corners).all { (pair, corner) ->
            val (a, b) = pair
            shorten(a.piece.inner, b.piece.inner, a.use.endVertex, corner.top) &&
                shorten(a.piece.outer, b.piece.outer, rimEnd(a, true), corner.bottom)
        }
        val all = if (closed) {
            listOf(corners.last()) + corners
        } else {
            listOfNotNull(flatEnd(sides.first(), true)) + corners + listOfNotNull(flatEnd(sides.last(), false))
        }
        return if (found && all.size == sides.size + 1) Body(faces(sides, all), body.motion) else null
    }

    /** The end of the step at [side], the first one if it [starts] there, on the flat face it runs to; null where it ends on no such face. */
    private fun flatEnd(side: Side, starts: Boolean): Corner? {
        val (root, rim) = (if (starts) side.use.startVertex else side.use.endVertex) to rimEnd(side, !starts)
        val edge = between.edges.singleOrNull { setOf(it.startVertex, it.endVertex) == setOf(root, rim) }
        val face = edge?.let { body.facesOn(it).singleOrNull { face -> face !== between } }?.takeIf { it.surface is Plane } ?: return null
        val end = end(side, face, starts)
        swaps[edge] = inSense(end.rungs.mapNotNull { it.edge }, edge.startVertex === root)
        val found = shorten(side.piece.inner, face, root, end.top) && shorten(side.piece.outer, face, rim, end.bottom)
        return end.takeIf { found }
    }

    /** The body's faces with the rounds of [sides], corner i of [corners] before side i, its other edges changed for [swaps]. */
    private fun faces(sides: List<Side>, corners: List<Corner>): List<Face> {
        val rounds = mutableListOf<Face>()
        val floor = mutableListOf<Coedge>()
        sides.forEachIndexed { i, side ->
            val (start, end) = corners[i] to corners[i + 1]
            val lines = side.stations.indices.map { straight(start.after[it], end.before[it]) }
            val down = { part: Part -> end.rungs.filter { it.before == part }.mapNotNull { it.edge } }
            val back = { part: Part -> inSense(start.rungs.filter { it.after == part }.mapNotNull { it.edge }, false) }
            side.stations.zipWithNext().forEachIndexed { n, (above, _) ->
                val part = above.below
                val loop = (listOf(lines[n]) + down(part) + inSense(listOf(lines[n + 1]), false) + back(part)).map { use(it, true) }
                if (part == Part.FLOOR) floor += loop else rounds += round(side, part, lines[n], loop)
            }
            val along = { edge: Edge -> ((edge.endVertex.position - edge.startVertex.position) dot side.along) > 0.0 }
            val wall = inSense(back(Part.WALL), false) + lines.first() + inSense(down(Part.WALL), false)
            swaps[side.piece.root] = inSense(wall, along(side.piece.root))
            val outer = back(Part.OUTER) + lines.last() + down(Part.OUTER)
            swaps[side.piece.rim] = inSense(outer, along(side.piece.rim))
        }
        val kept = body.faces.filter { it !== between }.map { face ->
            if (face.edges.none { it in swaps }) {
                face
            } else {
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            swaps[use.edge]?.let { inSense(it, use.forward).map { made -> use(made, true) } }
                                ?: listOf(use)
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            }
        }
        val left = loopsOf(floor).takeIf { it.isNotEmpty() }?.let { parted(it) }.orEmpty()
        return kept + left + rounds
    }

    /** What is left of the step's face: one face to each of [loops], or the ring between two of them where they run all round it. */
    private fun parted(loops: List<Loop>): List<Face> =
        loops.singleOrNull()?.let { listOf(Face(between.surface, between.forward, listOf(it), between.name, between.origins)) }
            ?: loops.mapIndexed { i, loop ->
                Face(between.surface, between.forward, listOf(loop), FaceName("${between.name.value}#$i"), between.origins)
            }

    /** The loops [uses] make, each run on to the use that starts where it ends. */
    private fun loopsOf(uses: List<Coedge>): List<Loop> {
        val left = uses.toMutableList()
        val loops = mutableListOf<Loop>()
        while (left.isNotEmpty()) {
            val loop = mutableListOf(left.removeAt(0))
            while (loop.last().endVertex !== loop.first().startVertex) {
                val next = left.firstOrNull { it.startVertex === loop.last().endVertex } ?: how.refuse()
                left.remove(next)
                loop += next
            }
            loops += Loop(loop)
        }
        return loops
    }

    private fun round(side: Side, part: Part, line: Along, loop: List<Coedge>): Face {
        val surface = side.surface(part) as Cylinder
        val on = line.edge.midpoint
        val out = on - surface.frame.origin
        val radial = out - surface.frame.z * (out dot surface.frame.z)
        // A concave edge's round faces its axis, a convex edge's away from it.
        val outward = (surface.normal(surface.parameters(on)) dot radial) > 0.0
        val beyond = if (part == Part.FILL) side.piece.inner else side.piece.outer
        val name = listOf(beyond.name.value, between.name.value).sorted().joinToString("|", "${how.name}[", "]")
        return Face(surface, outward == (part == Part.ROUND), listOf(Loop(loop)), FaceName(name))
    }
}
