package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * What the chamfer along [line] takes off where its bevel, wider than the round it runs in, crosses itself: the bevel is
 * trimmed at [crossing] and stands in two faces, one from each end, that run into each other smoothly past its tip.
 */
internal class CrossedBevel(private val line: BevelLine, private val crossing: SelfCrossing) {
    private val ctx = line.ctx
    private val passings = listOf(0, 1).map { i -> listOf(false, true).map { line.passings(i, it) } }

    /** A place on a side of the bevel, [at] along the line. */
    private class Mark(val at: Double, val vertex: Vertex)

    /** What runs to a side of the bevel at [mark] from the line's corner [k] there: a border between two faces, or a section's foot. */
    private class Rib(val k: Int, val mark: Mark, val edge: Edge)

    private val corners = (line.stretches.map { it.from } + line.to).map { Vertex(line.at(it).first) }
    private val spine: List<Edge> = line.stretches.mapIndexed { k, stretch ->
        val (one, other) = if (stretch.forward) corners[k] to corners[k + 1] else corners[k + 1] to corners[k]
        stretch.edge?.let { Edge(it.curve, it.start, it.end, one, other) }
            ?: line.curves(listOf { line.at(it).first }, stretch.from, stretch.to).single()
                .let { Edge(it, stretch.from, stretch.to, corners[k], corners[k + 1]) }
    }

    private val breaks = passings.flatten().flatten().map { it.at } + crossing.before + crossing.after

    /** Both sides of the bevel up to the crossing's tip, and on from there. */
    private val rails: List<List<BSplineCurve>> = listOf(line.from to crossing.tip, crossing.tip to line.to).map { (low, high) ->
        line.curves(listOf(0, 1).map { i -> { u: Double -> crossing.trimmed(i, u) } }, low, high, breaks)
    }
    private val met = Vertex(rails[0][crossing.inner].point(crossing.before))
    private val top = Vertex(rails[0][1 - crossing.inner].point(crossing.tip))
    private val tip = Vertex(crossing.crease.point(0.0))

    /** The places on each side: from the low end to the crossing, and from there to the high end. */
    private val marks: List<List<List<Mark>>> = listOf(0, 1).map { i ->
        val (last, first) = if (i == crossing.inner) {
            Mark(crossing.before, met) to Mark(crossing.after, met)
        } else {
            Mark(crossing.tip, top) to Mark(crossing.tip, top)
        }
        val (low, high) = passings[i].mapIndexed { half, all -> all.map { mark(half, i, it.at) } }
        listOf(listOf(mark(0, i, line.from)) + low + last, listOf(first) + high + mark(1, i, line.to))
    }
    private val sides: List<List<List<Edge>>> = marks.mapIndexed { i, halves ->
        halves.mapIndexed { half, places -> places.zipWithNext { a, b -> Edge(rails[half][i], a.at, b.at, a.vertex, b.vertex) } }
    }
    private val rungs = listOf(0, 1).map { end -> marks.map { it.end(end).vertex }.let { (a, b) -> segment(a, b) } }
    private val feet = listOf(0, 1).map { i -> listOf(0, 1).map { end -> footAt(i, end) } }

    /** Where the bevel's two faces meet: smoothly from its outer side to the tip, and on along the crossing. */
    private val seam = listOf(segment(top, tip), Edge(crossing.crease, 0.0, 1.0, tip, met))

    private fun mark(half: Int, i: Int, at: Double) = Mark(at, Vertex(rails[half][i].point(at)))

    private fun List<List<Mark>>.end(end: Int): Mark = if (end == 0) first().first() else last().last()

    private fun footAt(i: Int, end: Int): Edge = marks[i].end(end).let { mark ->
        Edge(line.across(i, mark.at), 0.0, 1.0, if (end == 0) corners.first() else corners.last(), mark.vertex)
    }

    fun solid(): Body = Body(listOf(0, 1).flatMap(::flanks) + listOf(0, 1).map(::bevel) + listOf(0, 1).map(::cap), null)

    /** The faces the bevel's side [i] lies on, each between the borders it has with the next. */
    private fun flanks(i: Int): List<Face> {
        val places = marks[i].flatten()
        val borders = passings[i].flatten().map { passing ->
            val mark = places.singleOrNull { it.at == passing.at } ?: notApart()
            val from = corners[passing.corner]
            Rib(passing.corner, mark, along(passing.border.curve, from, mark.vertex, (from.position + mark.vertex.position) / 2.0))
        }
        val ribs = listOf(Rib(0, marks[i].end(0), feet[i][0])) + borders + Rib(corners.lastIndex, marks[i].end(1), feet[i][1])
        return ribs.zipWithNext { low, high ->
            val face = line.stretches[low.k].faces[i]
            val rail = sides[i].flatten().filter { it.start >= low.mark.at && it.end <= high.mark.at }
            val edges = spine.subList(low.k, high.k)
            val start = if (i == 0) corners[low.k] else corners[high.k]
            val loop = loop(start, (if (i == 0) edges else edges.reversed()) + rail + low.edge + high.edge)
            named(face.surface, face.forward, loop, "flank$i")
        }
    }

    private fun bevel(half: Int): Face {
        val (one, other) = rails[half]
        val net = one.points.zip(other.points) { p, q -> listOf(p, q) }
        val surface = BSplineSurface(one.degree, 1, one.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val middle = (one.knots.first() + one.knots.last()) / 2
        // Read on the side the bevel spreads out on, where it does not turn over.
        val normal = surface.normal(Vec2(middle, 1.0 - crossing.inner))
        val (first, second) = sides.map { it[half] }
        val round = first + second + seam + rungs[half]
        return named(surface, (normal dot line.outward(middle)) < 0.0, loop(marks[0][half].first().vertex, round), "face")
    }

    private fun cap(end: Int): Face {
        val (left, right) = feet.map { it[end] }
        val corner = if (end == 0) corners.first() else corners.last()
        val way = line.at(if (end == 0) line.from else line.to).second * (if (end == 0) -1.0 else 1.0)
        val round = if (end == 0) listOf(left, rungs[0], right) else listOf(right, rungs[1], left)
        return named(Plane(Frame.fromZ(corner.position, way)), true, loop(corner, round), if (end == 0) "low" else "high")
    }

    private fun notApart(): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a chamfer's side passes over two borders in one place", listOf(ctx.edge.midpoint))

    private fun loop(start: Vertex, edges: List<Edge>): Loop = Loop(walk(start, edges))

    private fun named(surface: Surface, forward: Boolean, loop: Loop, part: String): Face {
        val name = FaceName("${ctx.name}.chamfer.$part")
        return Face(surface, forward, listOf(loop), name, setOf(name))
    }

    companion object {
        /** The chamfer of the outside edge of [ctx], alone, whose bevel crosses itself; null for any other. */
        fun made(ctx: CarriedChamferContext): Body? {
            val line = ctx.takeIf { it.convex && !it.edge.isClosed }?.let(BevelLine::of) ?: return null
            val tool = SelfCrossing.of(line)?.let { CrossedBevel(line, it).solid() }
                ?.takeIf { BodyCheck.findings(it, ctx.fit).isEmpty() } ?: return null
            val (made, lumps) = ctx.cut(ctx.body, tool)
            return made.takeIf { lumps.size == 1 && ctx.leavesNoWall(it) && BodyCheck.wholeSince(it, listOf(ctx.body), ctx.fit) }
        }
    }
}
