package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

// Parallel rulings cut by two inclined planes have one offset section, including the rounds between successive flats.
internal fun hollowUnderRidges(
    body: Body,
    opening: FaceName?,
    wall: Double,
    name: String,
    asked: Tolerance,
    on: (Edge) -> List<Face> = body::facesOn,
): Body? {
    val face = opening?.let { body.facesCalled(it).singleOrNull() } ?: return null
    if (!panel(face) || (face.surface !is Plane && face.surface !is Cylinder)) return null
    val ends = banks(face, on) ?: return null
    val cross = face.edges.firstOrNull { edge -> on(edge).none { it in ends } } ?: return null
    val tolerance = asked.over(body)
    val frame = ridgeFrame(cross, ends, face, tolerance) ?: return null
    val ordered = ends.sortedBy { it.out() dot frame.x }
    val shape = RidgeSection(body, frame, wall, tolerance, on).read(ordered, face) ?: return null
    return RidgeWalls(frame, name, tolerance).build(body, shape, face)?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}

// A terminal panel also touches the end cap. The two banks lie on opposite edges.
private fun banks(face: Face, on: (Edge) -> List<Face>): List<Face>? {
    val beside = face.loops.single().coedges.map { use -> on(use.edge).singleOrNull { it !== face } ?: return null }
    val half = beside.size / 2
    return beside.take(half).zip(beside.drop(half)) { a, b -> listOf(a, b) }.singleOrNull { pair ->
        pair.all { it.surface is Plane && it.loops.size == 1 && it.edges.size > face.edges.size }
    }
}

private fun ridgeFrame(cross: Edge, ends: List<Face>, face: Face, tolerance: Tolerance): Frame? {
    val line = cross.curve as? Line ?: return null
    val x = line.direction.normalized()
    val a = ends.first().out()
    val b = ends.last().out()
    val rise = a - x * (a dot x)
    if (rise.length <= tolerance.angular || (a dot x) * (b dot x) >= 0.0) return null
    val y = rise.normalized()
    return Frame(cross.midpoint, x, y).takeIf { (b dot y) > tolerance.angular && (face.normalAt(cross.midpoint) dot y) > tolerance.angular }
}

private fun panel(face: Face): Boolean {
    val quadrilateral = 4
    return face.loops.size == 1 && face.edges.size == quadrilateral
}

private fun Face.out() = normalAt((surface as Plane).frame.origin)

private class SidePlane(val face: Face, val intercept: Double, val slope: Double) {
    fun x(y: Double) = intercept + slope * y
}

private class Fold(val upper: SidePlane, val lower: SidePlane) {
    val height = (lower.intercept - upper.intercept) / (upper.slope - lower.slope)
}

private class RidgeStock(val sides: List<Fold>, val caps: List<Face>, val bottom: Face, val floor: Double) {
    fun accepts(top: List<RidgeSpan>, error: Double): Boolean {
        val left = sides.first()
        val right = sides.last()
        val low = top.minOf { minOf(it.start.y, it.end.y, it.arc?.let { a -> a.centre.y - a.radius } ?: it.start.y) }
        val high = top.maxOf { maxOf(it.start.y, it.end.y) }
        return low > maxOf(left.height, right.height) + error && left.upper.x(high) + error < right.upper.x(high)
    }
}

private class RidgeShape(val stock: RidgeStock, val top: List<RidgeSpan>)

private class RoundCut(val centre: Vec2, val radius: Double)

// Coordinates along the run, then up from the base.
private data class RidgeSpan(
    val face: Face,
    val start: Vec2,
    val end: Vec2,
    val arc: RoundCut? = null,
    val opening: Boolean = false,
    val suffix: String = "",
) {
    fun point(x: Double): Vec2? {
        val hit = if (arc == null) {
            start.y + (end.y - start.y) * ((x - start.x) / (end.x - start.x))
        } else {
            val d = x - arc.centre.x
            arc.centre.y - sqrt(arc.radius * arc.radius - d * d)
        }
        return Vec2(x, hit).takeIf { it.isFinite }
    }

    fun normal(q: Vec2): Vec2 {
        val d = end - start
        return if (arc == null) Vec2(-d.y, d.x) * (1.0 / d.length) else (arc.centre - q) * (1.0 / arc.radius)
    }

    fun offset(q: Vec2, wall: Double) = if (opening) q else q - normal(q) * wall
}

private class RidgeSection(
    private val body: Body,
    private val frame: Frame,
    private val wall: Double,
    private val tolerance: Tolerance,
    private val on: (Edge) -> List<Face>,
) {
    private val error = tolerance.linear
    private val angle = tolerance.angular

    private fun section(p: Vec3) = Vec2((p - frame.origin) dot frame.z, (p - frame.origin) dot frame.y)

    private fun plane(face: Face): SidePlane? {
        val n = face.out()
        val x = n dot frame.x
        if (abs(x) <= angle || abs(n dot frame.z) > angle) return null
        val origin = (face.surface as Plane).frame.origin
        return SidePlane(face, ((n dot (origin - frame.origin)) - wall) / x, -(n dot frame.y) / x)
    }

    private fun fold(side: Face): Fold? {
        val lower = body.facesBeside(side).singleOrNull {
            it.surface is Plane && (it.out() dot frame.y) < -angle && abs(it.out() dot frame.x) > angle
        } ?: return null
        if (!panel(lower) || (lower.out() dot frame.x) * (side.out() dot frame.x) <= 0.0) return null
        val upper = plane(side) ?: return null
        return plane(lower)?.let { Fold(upper, it) }
    }

    private fun stock(ends: List<Face>): RidgeStock? {
        val sides = ends.mapNotNull(::fold).takeIf { it.size == 2 } ?: return null
        val base = body.facesBeside(sides.first().lower.face).singleOrNull {
            it.surface is Plane && (it.out() + frame.y).length <= angle
        }?.takeIf(::panel) ?: return null
        val left = sides.first()
        val right = sides.last()
        if (abs(left.height - right.height) > error) return null
        val floor = section((base.surface as Plane).frame.origin).y + wall
        val clear = floor + error < minOf(left.height, right.height) && left.lower.x(floor) + error < right.lower.x(floor)
        return caps(base, sides)?.takeIf { clear }?.let { RidgeStock(sides, it, base, floor) }
    }

    private fun caps(base: Face, sides: List<Fold>): List<Face>? {
        val caps = body.facesBeside(base).filter { it.surface is Plane && (it.out() cross frame.z).length <= angle }
            .sortedBy { it.out() dot frame.z }
        val lower = sides.map { it.lower.face }
        val walls = lower + sides.map { it.upper.face } + base
        return caps.takeIf {
            it.size == 2 && body.facesBeside(base) == (lower + caps).toSet() &&
                it.all { cap -> cap.loops.size == 1 && cap.edges.size == walls.size + 1 && body.facesBeside(cap).containsAll(walls) }
        }
    }

    fun read(ends: List<Face>, open: Face): RidgeShape? {
        val stock = stock(ends) ?: return null
        val roof = orderedRoof(stock) ?: return null
        if (open !in roof) return null
        val parts = roof.mapNotNull { span(it, ends, open) }.takeIf { it.size == roof.size } ?: return null
        val start = section(stock.caps.first().edges.first().midpoint).x
        val end = section(stock.caps.last().edges.first().midpoint).x
        if (abs(start - parts.first().start.x) > error || abs(end - parts.last().end.x) > error) return null
        val top = OffsetRidges(wall, tolerance).trim(parts, start + wall, end - wall) ?: return null
        return RidgeShape(stock, top).takeIf { stock.accepts(top, error) }
    }

    // One bank already gives the order of the entire roof, from the first end cap to the last.
    private fun orderedRoof(stock: RidgeStock): List<Face>? {
        val left = stock.sides.first().upper.face
        val right = stock.sides.last().upper.face
        val seen = left.loops.single().coedges.map { use -> on(use.edge).singleOrNull { it !== left } ?: return null }
        val below = stock.sides.map { it.lower.face } + stock.bottom + stock.caps
        val start = seen.indexOf(stock.caps.first())
        if (start < 0) return null
        val loop = seen.drop(start + 1) + seen.take(start)
        val roof = if (loop.first() in below) loop.asReversed().takeWhile { it !in below } else loop.takeWhile { it !in below }
        val unique = roof.toSet()
        val complete = unique.size == roof.size && unique.size + below.size + stock.sides.size == body.faces.size
        val both = body.facesBeside(left) - below.toSet() == unique && body.facesBeside(right) - below.toSet() == unique
        return roof.takeIf { complete && both && it.isNotEmpty() }
    }

    private fun span(face: Face, ends: List<Face>, open: Face): RidgeSpan? {
        if (!panel(face)) return null
        val pair = face.edges.filter { edge -> on(edge).none { it in ends } }
        if (pair.size != 2 || pair.any { it.curve !is Line || ((it.curve as Line).direction cross frame.x).length > angle }) return null
        val (a, b) = pair.map { section(it.midpoint) }.sortedBy { it.x }
        if (b.x <= a.x + error) return null
        return when (face.surface) {
            is Plane -> RidgeSpan(face, a, b, opening = face === open).takeIf {
                abs(face.out() dot frame.x) <= angle && (face.out() dot frame.y) > angle
            }
            is Cylinder -> arc(face, pair, a, b)?.copy(opening = face === open)
            else -> null
        }
    }

    private fun arc(face: Face, pair: List<Edge>, a: Vec2, b: Vec2): RidgeSpan? {
        val surface = face.surface as Cylinder
        val centre = section(surface.frame.origin)
        val rightWay = !face.forward && (surface.frame.z cross frame.x).length <= angle && maxOf(a.y, b.y) < centre.y
        val short = face.edges.filterNot { it in pair }.all { section(it.midpoint).y < centre.y }
        return if (rightWay && short) RidgeSpan(face, a, b, RoundCut(centre, surface.radius)) else null
    }
}

private class OffsetRidges(private val wall: Double, private val tolerance: Tolerance) {
    private val error = tolerance.linear

    private fun corner(a: RidgeSpan, b: RidgeSpan): Vec2? {
        val n = a.normal(a.end)
        val m = b.normal(b.start)
        val first = a.offset(a.end, wall)
        val second = b.offset(b.start, wall)
        val det = n cross m
        if (a.arc != null || b.arc != null || det >= -tolerance.angular) return null
        return first + Vec2(-n.y, n.x) * (((second - first) dot m) / det)
    }

    private fun between(a: RidgeSpan, b: RidgeSpan): Pair<Vec2, Vec2>? {
        if (a.end.distanceTo(b.start) > error) return null
        val first = a.offset(a.end, wall)
        val second = b.offset(b.start, wall)
        return when {
            first.distanceTo(second) <= error -> first to first
            (a.normal(a.end) - b.normal(b.start)).length * wall <= error -> first to second
            else -> corner(a, b)?.let { it to it }
        }
    }

    private fun shifted(parts: List<RidgeSpan>): List<RidgeSpan>? {
        val joins = parts.zipWithNext().map { (a, b) -> between(a, b) ?: return null }
        val result = parts.mapIndexed { i, part ->
            val start = joins.getOrNull(i - 1)?.second ?: part.offset(part.start, wall)
            val end = joins.getOrNull(i)?.first ?: part.offset(part.end, wall)
            val arc = if (part.opening) part.arc else part.arc?.let { RoundCut(it.centre, it.radius + wall) }
            part.copy(start = start, end = end, arc = arc)
        }
        val i = result.indexOfFirst { it.opening }
        return when (i) {
            -1 -> result
            0, result.lastIndex -> null
            else -> opening(parts, result, i)?.let { joined -> result.take(i - 1) + joined + result.drop(i + 2) }
        }
    }

    private fun opening(parts: List<RidgeSpan>, result: List<RidgeSpan>, i: Int): List<RidgeSpan>? {
        val slot = result[i]
        return when {
            slot.end.x < slot.start.x - error -> corner(parts[i - 1], parts[i + 1])?.let {
                closed(result[i - 1], slot, result[i + 1], it)
            }
            slot.start.x < parts[i].start.x - error || slot.end.x > parts[i].end.x + error -> null
            else -> opened(result[i - 1], slot, result[i + 1])
        }
    }

    private fun closed(before: RidgeSpan, slot: RidgeSpan, after: RidgeSpan, apex: Vec2): List<RidgeSpan>? {
        val below = apex.x in slot.end.x..slot.start.x && apex.y < minOf(slot.start.y, slot.end.y) - error
        return if (below) listOf(before.copy(end = apex), after.copy(start = apex)) else null
    }

    private fun opened(before: RidgeSpan, slot: RidgeSpan, after: RidgeSpan): List<RidgeSpan> = buildList {
        add(before)
        if (slot.start != before.end) add(RidgeSpan(slot.face, before.end, slot.start, suffix = ".opening.${before.face.name}"))
        add(slot)
        if (slot.end != after.start) add(RidgeSpan(slot.face, slot.end, after.start, suffix = ".opening.${after.face.name}"))
        add(after)
    }

    private fun cut(span: RidgeSpan, low: Double, high: Double): RidgeSpan? {
        val start = if (span.start.x < low) span.point(low) ?: return null else span.start
        val end = if (span.end.x > high) span.point(high) ?: return null else span.end
        return span.copy(start = start, end = end)
    }

    private fun caught(span: RidgeSpan, low: Double, high: Double): Boolean {
        val a = minOf(span.start.x, span.end.x)
        val b = maxOf(span.start.x, span.end.x)
        val crosses = (a <= low + error && b >= low - error) || (a <= high + error && b >= high - error)
        return crosses && (span.suffix.isNotEmpty() || (span.opening && span.arc == null))
    }

    // An end wall can cover a whole flat, or clip the opening in the round leading up to it.
    private fun visible(parts: List<RidgeSpan>, low: Double, high: Double): List<RidgeSpan> {
        val first = parts.first()
        val last = parts.last()
        val under = when {
            first.opening && first.end.x < low - error -> first
            last.opening && last.start.x > high + error -> last
            else -> null
        }
        val buried = under != null && under.arc == null && abs(under.start.y - under.end.y) <= error
        return if (buried) parts.map { it.copy(opening = false) } else parts
    }

    fun trim(parts: List<RidgeSpan>, low: Double, high: Double): List<RidgeSpan>? {
        val moved = shifted(visible(parts, low, high)) ?: return null
        if (moved.any { it.suffix.isEmpty() && it.end.x <= it.start.x + error }) return null
        val spans = moved.first().start.x <= low + error && moved.last().end.x >= high - error
        if (!spans || moved.any { caught(it, low, high) }) return null
        val run = moved.filter { it.end.x > low + error && it.start.x < high - error }.map { cut(it, low, high) ?: return null }
        return run.takeIf { it.isNotEmpty() && it.zipWithNext().all { (a, b) -> a.end.distanceTo(b.start) <= error } }
    }
}

private fun directed(a: Vertex, b: Vertex): Coedge {
    val delta = b.position - a.position
    return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
}

private class RidgeWalls(private val frame: Frame, private val name: String, private val tolerance: Tolerance) {
    private val error = tolerance.linear

    private fun world(x: Double, q: Vec2) = frame.toWorld(Vec3(x, q.y, q.x))

    private fun edge(side: SidePlane, span: RidgeSpan, a: Vertex, b: Vertex): Coedge {
        val arc = span.arc ?: return directed(a, b)
        val centre = world(side.x(arc.centre.y), arc.centre)
        val major = -frame.y - frame.x * side.slope
        val ellipse = Ellipse(Frame(centre, major.normalized(), frame.z), arc.radius * major.length, arc.radius)
        fun parameter(p: Vec2) = atan2(p.x - arc.centre.x, arc.centre.y - p.y)
        return Coedge(Edge(ellipse, parameter(span.start), parameter(span.end), a, b), true)
    }

    private fun inside(face: Face, loop: Loop): Face {
        val p = loop.coedges.first().startVertex.position
        val normal = face.out()
        val x = normal.anyPerpendicular()
        return Face(Plane(Frame(p, x, normal cross x)), false, listOf(loop), FaceName("$name.${face.name}"))
    }

    private inner class Bank(private val shape: RidgeShape, private val fold: Fold, right: Boolean) {
        private fun at(p: Vec2) = Vertex(world(fold.upper.x(p.y), p))

        private val top = shape.top
        val points = top.map { at(it.start) } + at(top.last().end)
        val edges = top.mapIndexed { i, span -> edge(fold.upper, span, points[i], points[i + 1]) }

        private fun down(v: Vertex): List<Coedge> {
            val z = (v.position - frame.origin) dot frame.z
            val mid = at(Vec2(z, fold.height))
            val floor = Vertex(world(fold.lower.x(shape.stock.floor), Vec2(z, shape.stock.floor)))
            return listOf(directed(v, mid), directed(mid, floor))
        }

        val start = down(points.first())
        val end = down(points.last())
        private val crease = directed(start.first().endVertex, end.first().endVertex)
        val floor = directed(end.last().endVertex, start.last().endVertex)

        private fun oriented(edges: List<Coedge>, right: Boolean) = if (right) Loop(edges).reversed() else Loop(edges)

        val faces = listOf(
            inside(fold.upper.face, oriented(edges + end.first() + crease.reversed() + start.first().reversed(), right)),
            inside(fold.lower.face, oriented(listOf(crease, end.last(), floor, start.last().reversed()), right)),
        )
    }

    private fun panel(span: RidgeSpan, loop: Loop): Face {
        val arc = span.arc
        val surface = if (arc == null) {
            val d = span.end - span.start
            Plane(Frame(world(0.0, span.start), frame.x, (frame.y * d.y + frame.z * d.x).normalized()))
        } else {
            Cylinder(Frame(world(0.0, arc.centre), -frame.y, frame.z), arc.radius)
        }
        return Face(surface, true, listOf(loop), FaceName("$name.${span.face.name}${span.suffix}"))
    }

    fun build(body: Body, shape: RidgeShape, open: Face): Body? {
        val left = Bank(shape, shape.stock.sides.first(), false)
        val right = Bank(shape, shape.stock.sides.last(), true)
        val across = left.points.zip(right.points, ::directed)
        val loops = shape.top.indices.map { i ->
            Loop(listOf(across[i], right.edges[i], across[i + 1].reversed(), left.edges[i].reversed()))
        }
        val added = shape.top.mapIndexedNotNull { i, span -> if (span.opening) null else panel(span, loops[i]) }
        val base = lower(shape, left, right, across)
        val slot = shape.top.indexOfFirst { it.opening }
        val changes = if (slot < 0) {
            emptyMap()
        } else {
            splice(body, open, loops[slot], setOf(across[slot], across[slot + 1])) ?: return null
        }
        return carriedBody(body, changes, added + base + left.faces + right.faces)
    }

    private fun lower(shape: RidgeShape, left: Bank, right: Bank, across: List<Coedge>): List<Face> {
        val last = directed(left.floor.startVertex, right.floor.startVertex)
        val first = directed(left.floor.endVertex, right.floor.endVertex)
        val far = Loop(listOf(across.last()) + right.end + last.reversed() + Loop(left.end).reversed().coedges)
        val near = Loop(listOf(first) + Loop(right.start).reversed().coedges + across.first().reversed() + left.start)
        val base = Loop(listOf(last, right.floor, first.reversed(), left.floor.reversed()))
        return listOf(inside(shape.stock.caps.first(), near), inside(shape.stock.caps.last(), far), inside(shape.stock.bottom, base))
    }

    // Where a slot reaches an edge of the opening face, share that part of the edge with its neighbour.
    private fun coincidentEdge(open: Face, middle: Coedge) = open.edges.singleOrNull { old ->
        old.curve is Line && ((old.curve as Line).direction cross frame.x).length <= tolerance.angular &&
            ((old.midpoint - middle.edge.midpoint) cross frame.x).length <= error
    }

    private fun cut(edge: Edge, middle: Coedge): List<Coedge>? {
        val along = (edge.endVertex.position - edge.startVertex.position) dot frame.x
        val piece = if (along > 0) middle else middle.reversed()
        val left = (piece.startVertex.position - edge.startVertex.position) dot frame.x
        val right = (edge.endVertex.position - piece.endVertex.position) dot frame.x
        if (minOf(abs(left), abs(right)) <= error || left * along <= 0.0 || right * along <= 0.0) return null
        return listOf(directed(edge.startVertex, piece.startVertex), piece, directed(piece.endVertex, edge.endVertex))
    }

    private fun splice(body: Body, open: Face, slot: Loop, across: Set<Coedge>): Map<Face, List<Face>>? {
        val split = mutableMapOf<Edge, List<Coedge>>()
        val changes = mutableMapOf<Face, List<Face>>()
        val shared = mutableSetOf<Edge>()
        for (middle in across) {
            val edge = coincidentEdge(open, middle) ?: continue
            val other = body.facesOn(edge).singleOrNull { it !== open } ?: return null
            split[edge] = cut(edge, middle) ?: return null
            shared += middle.edge
            changes[other] = listOf(other.withLoops(listOf(expand(other, split))))
        }
        val kept = (expand(open, split).coedges + slot.coedges).filter { it.edge !in shared }
        return chainedLoops(kept, emptyList())?.let { loops ->
            changes[open] = if (shared.size == across.size) loops.map { open.withLoops(listOf(it)) } else listOf(open.withLoops(loops))
            changes
        }
    }

    private fun expand(face: Face, split: Map<Edge, List<Coedge>>) = Loop(
        face.loops.single().coedges.flatMap { use ->
            split[use.edge]?.let { if (use.forward) it else Loop(it).reversed().coedges } ?: listOf(use)
        },
    )
}
