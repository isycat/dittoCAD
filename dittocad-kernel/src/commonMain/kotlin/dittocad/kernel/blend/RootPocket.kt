package dittocad.kernel.blend

import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

internal class RootPocket(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val start = edge.startVertex
    private val finish = edge.endVertex
    private val origin = start.position
    private val axis = (finish.position - origin).normalized()
    private val epsilon = tolerance.linear

    private class Wall(val low: Edge, val high: Edge, val face: Face, val posts: Map<Vertex, Edge>)

    private class Cut(val point: Vertex, val post: Edge?)

    private class Piece(val face: Face, val retained: Edge?, val contact: Edge?, val foot: Vertex?)

    private class Span(val i: Int, val j: Int, val walls: List<Wall>, val middle: List<Piece>, val head: Edge, val tail: Edge)

    private class Stop(val foot: Vertex, val tip: Vertex, val parameter: Double)

    private class Rails(val upper: Edge, val lower: Edge?, val floor: Face)

    private class Channel(val extend: Vertex, val end: Wall, val piece: Piece, val walls: List<Wall>)

    private inner class Pocket(val base: Face, val side: Face, val height: Double) {
        private val away = side.normalAt(origin)
        private val up = base.normalAt(origin)
        private val distance = sqrt(height * (2 * radius - height))
        private val tangent = Plane(Frame.fromZ(origin + away * distance, away))
        private val centre = origin + away * distance + up * radius
        private val round = Cylinder(Frame.fromZ(centre, axis, -up), radius)

        private fun x(p: Vec3) = (p - origin) dot away

        private fun point(p: Vec3): Vec3 {
            val remain = distance - x(p)
            return p + up * (radius - sqrt(radius * radius - remain * remain))
        }

        private fun top(post: Edge, at: Vertex): Vertex = if (post.startVertex === at) post.endVertex else post.startVertex

        private fun matches(face: Face): Boolean = when (val s = face.surface) {
            is Plane -> abs(up dot face.normalAt(origin)) <= tolerance.angular
            is BSplineSurface -> s.sweepWay(tolerance)?.let { (it cross up).length <= tolerance.angular } == true
            else -> false
        }

        private fun wall(low: Edge): Wall? {
            val face = body.facesOn(low).singleOrNull { it !== base } ?: return null
            val ends = listOf(low.startVertex, low.endVertex)
            if (face.edges.size != 2 * ends.size || !matches(face)) return null
            val posts = ends.mapNotNull { at ->
                face.edges.singleOrNull { it !== low && it.curve is Line && (it.startVertex === at || it.endVertex === at) }
                    ?.takeIf { top(it, at).position.distanceTo(at.position + up * height) <= epsilon }?.let { at to it }
            }.toMap()
            return face.edges.singleOrNull { it !== low && it !in posts.values }?.let { Wall(low, it, face, posts) }
        }

        private fun cut(at: Vertex, post: Edge): Cut? {
            val p = at.position
            val x = x(p)
            val crown = top(post, at)
            return when {
                at === start || at === finish -> Cut(crown, null)
                x > distance + epsilon -> Cut(at, post)
                x < epsilon || x >= distance - epsilon -> null
                else -> Vertex(point(p)).let { Cut(it, segment(it, crown)) }
            }
        }

        private fun slice(wall: Wall, corners: Map<Vertex, Cut>): Piece? {
            val low = wall.low
            val first = corners.getValue(low.startVertex)
            val last = corners.getValue(low.endVertex)
            val from = first.point !== low.startVertex
            val to = last.point !== low.endVertex
            val turns = low.extremes(away).map { x(low.curve.point(it)) }
            val roots = curveSurfaceContact(low.curve, low.start, low.end, tangent, tolerance)
            val crossings = if (from == to) 0 else 1
            if (turns.any { it <= epsilon } || roots.liesOnSurface || roots.parameters.size != crossings) return null
            if (!from && !to) return Piece(wall.face, low, null, null)
            val t = roots.parameters.singleOrNull()
            val foot = t?.let { Vertex(low.curve.point(it)) }
            val retained = when {
                t == null || foot == null -> null
                from -> Edge(low.curve, t, low.end, foot, low.endVertex)
                else -> Edge(low.curve, low.start, t, low.startVertex, foot)
            }
            val a = if (from) first.point else checkNotNull(foot)
            val b = if (to) last.point else checkNotNull(foot)
            val middle = (a.position + b.position) / 2.0
            val curve = sectionNear(round, wall.face.surface, middle, radius, tolerance, listOf(a.position, b.position))
            val contact = along(curve, a, b, middle)
            val rim = listOfNotNull(wall.high, first.post, last.post, retained, contact)
            val loop = closedLoop(rim, wall.face.surface, wall.face.forward)
            return Piece(wall.face.withLoops(listOf(loop)), retained, contact, foot)
        }

        private fun clear(walls: List<Wall>, cap: Face, cut: Face = base): Boolean {
            val confined = walls.map(Wall::face).toSet() + cap + base
            val covered = cut.extent.corners
            val box = Aabb.of(covered + covered.map { it + up * height })
            val bottom = origin dot up
            return meeting(box, epsilon).all { face ->
                if (face in confined || beyond(face, box)) return@all true
                val span = face.spanAlong(up)
                val to = span?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, up)
                val from = span?.start ?: -face.extent.reachAlong(Vec3.ZERO, -up)
                to <= bottom + epsilon || from >= bottom + height - epsilon || outsideFloor(face, cut)
            }
        }

        // A ring torus can surround the whole pocket even where its bounding box overlaps the pocket.
        private fun beyond(face: Face, box: Aabb): Boolean {
            val shape = face.surface as? Torus ?: return false
            val centre = (box.min + box.max) / 2.0
            val reach = box.max.distanceTo(centre) + face.reach + epsilon
            return shape.major > shape.minor && abs(shape.signedDistance(centre)) > reach
        }

        // A straight wall standing on the same plane but beyond this floor stays outside when carried up.
        private fun outsideFloor(face: Face, cut: Face): Boolean {
            if (!matches(face)) return false
            val floor = face.edges.singleOrNull { edge ->
                listOf(edge.startVertex, edge.endVertex).all { abs((it.position - origin) dot up) <= epsilon }
            } ?: return false
            val ends = listOf(floor.startVertex, floor.endVertex)
            val vertical = ends.all { v ->
                face.edges.any { e ->
                    e.curve is Line && (e.startVertex === v || e.endVertex === v) &&
                        top(e, v).position.distanceTo(v.position + up * height) <= epsilon
                }
            }
            val beyond = cut.locate(floor.midpoint, tolerance) == Containment.OUTSIDE
            return vertical && face.edges.size == ends.size * 2 && beyond && (cut === base || misses(cut, floor))
        }

        private fun misses(cut: Face, floor: Edge): Boolean = cut.edges.filter { it.curve is Line && it !== edge }.all { rim ->
            val start = rim.startVertex.position
            val span = rim.endVertex.position - start
            val plane = Plane(Frame.fromZ(start, up cross span))
            val hit = curveSurfaceContact(floor.curve, floor.start, floor.end, plane, tolerance)
            !hit.liesOnSurface && hit.parameters.none { rim.distanceTo(floor.curve.point(it)) <= epsilon }
        }

        private fun capOf(walls: List<Wall>): Face? {
            val caps = walls.mapNotNull { w -> body.facesOn(w.high).singleOrNull { it !== w.face } }
            return caps.distinct().singleOrNull()?.takeIf { caps.size == walls.size }
        }

        private fun joined(wall: Wall, start: Vertex, retained: Edge, foot: Vertex, post: Edge? = null): Piece {
            val from = top(wall.low, start)
            val crown = top(wall.posts.getValue(start), start)
            val tip = post?.let { top(it, foot) } ?: foot
            val end = wall.face.surface
            val mid = (tip.position + crown.position) / 2.0
            val curve = sectionNear(round, end, mid, radius, tolerance, listOf(crown.position, tip.position))
            val contact = along(curve, crown, tip, mid)
            val rim = listOfNotNull(wall.high, wall.posts.getValue(from), retained, contact, post)
            val changed = wall.face.withLoops(listOf(closedLoop(rim, end, wall.face.forward)))
            return Piece(changed, retained, contact, foot.takeIf { post == null })
        }

        private fun lengthen(wall: Wall, start: Vertex): Piece? {
            val from = top(wall.low, start)
            val direction = start.position - from.position
            val projection = direction dot away
            if (projection <= epsilon || wall.low.curve !is Line || wall.face.surface !is Plane) return null
            val foot = Vertex(start.position + direction * (distance / projection))
            return joined(wall, start, segment(from, foot), foot)
        }

        // A turn beyond the contact line stays on the retained section. The trimmed part crosses it only once.
        private fun reaches(use: Coedge): Boolean {
            val p = x(use.startVertex.position)
            val q = x(use.endVertex.position)
            return q > p + epsilon && use.edge.extremes(away).all { x(use.edge.curve.point(it)) > distance + epsilon }
        }

        private fun forward(use: Coedge): Boolean {
            val p = x(use.startVertex.position)
            val q = x(use.endVertex.position)
            return q > p + epsilon && use.edge.extremes(away).isEmpty()
        }

        // A wall that runs back from the corner lengthens to the rail. The opposite walls shorten instead.
        private fun channel(route: List<Coedge>): Channel? {
            val extend = route.last().endVertex
            val end = wall(route.last().edge) ?: return null
            val piece = lengthen(end, extend) ?: return null
            val run = route.takeWhile { x(it.startVertex.position) < distance - epsilon }
            val across = run.isNotEmpty() && x(run.last().endVertex.position) > distance + epsilon
            val walls = run.mapNotNull { wall(it.edge) }
            return Channel(extend, end, piece, walls).takeIf {
                across && walls.size == run.size && run.all(::reaches) && separated(walls, end)
            }
        }

        private fun removed(former: Edge, now: Edge, stop: Vertex): Edge = if (now.startVertex === stop) {
            Edge(former.curve, former.start, now.start, former.startVertex, stop)
        } else {
            Edge(former.curve, now.end, former.end, stop, former.endVertex)
        }

        private fun footprint(walls: List<Wall>, slices: List<Piece>, extend: Vertex, rail: Edge): Face {
            val curve = walls.last().low
            val finish = slices.last()
            val part = removed(curve, checkNotNull(finish.retained), checkNotNull(finish.foot))
            val extension = segment(extend, top(rail, checkNotNull(finish.foot)))
            val rim = listOf(edge, rail, extension, part) + walls.dropLast(1).map(Wall::low)
            return base.withLoops(listOf(closedLoop(rim, base.surface, base.forward)))
        }

        private fun separated(walls: List<Wall>, end: Wall): Boolean {
            val n = end.face.normalAt(origin)
            val p = end.low.midpoint
            return walls.all { wall ->
                val ends = listOf(wall.low.startVertex.position, wall.low.endVertex.position)
                val values = ends + wall.low.extremes(n).map(wall.low.curve::point)
                values.all { ((it - p) dot n) < -epsilon }
            }
        }

        private fun open(label: String, loop: Loop, route: List<Coedge>, channel: Channel): Body? {
            val sideWall = wall(edge) ?: return null
            val front = clipped(channel.walls) ?: return null
            val pieces = front + channel.piece
            return rail(pieces)?.let { rail ->
                val walls = channel.walls + channel.end
                val cut = footprint(channel.walls, front, channel.extend, rail)
                val surrounding = walls + sideWall
                val cap = capOf(surrounding) ?: return@let null
                if (clear(surrounding, cap, cut)) {
                    val floor = extended(loop, walls, pieces, rail)
                    complete(label, walls, pieces, Rails(sideWall.high, rail, floor))
                } else {
                    null
                }
            } ?: Fold(loop, route, channel, front).split(label)
        }

        private fun extended(loop: Loop, walls: List<Wall>, pieces: List<Piece>, rail: Edge?): Face {
            val lost = walls.map(Wall::low).toSet() + edge
            val kept = loop.coedges.map(Coedge::edge).filterNot { it in lost }
            val contour = closedLoop(kept + pieces.mapNotNull(Piece::retained) + listOfNotNull(rail), base.surface, base.forward)
            return base.withLoops(base.loops.map { if (it === loop) contour.reversed() else it })
        }

        private fun crossing(front: Coedge, end: Coedge, back: Wall): Stop? {
            val plane = back.face.surface as? Plane ?: return null
            val v = front.startVertex
            val n = back.face.normalAt(origin)
            val aim = end.endVertex.position
            val low = front.edge
            val valid = end.edge.curve is Line && x(end.startVertex.position) < -epsilon && forward(front)
            val across = ((v.position - aim) dot n) < -epsilon && ((front.endVertex.position - aim) dot n) > epsilon
            if (!valid || !across) return null
            val roots = curveSurfaceContact(low.curve, low.start, low.end, plane, tolerance)
            return roots.parameters.singleOrNull()?.let { t ->
                val p = low.curve.point(t)
                val to = x(p)
                if (to <= epsilon || to >= distance - epsilon) return@let null
                val tip = point(p)
                Stop(Vertex(p), Vertex(tip), t).takeIf { p.distanceTo(tip) > epsilon }
            }
        }

        private fun stopAt(walls: List<Wall>, front: Coedge, back: Coedge, stop: Stop): List<Piece> {
            val low = front.edge
            val post = segment(stop.foot, stop.tip)
            val clipped = if (front.forward) {
                Edge(low.curve, stop.parameter, low.end, stop.foot, low.endVertex)
            } else {
                Edge(low.curve, low.start, stop.parameter, low.startVertex, stop.foot)
            }
            val a = joined(walls.first(), front.startVertex, clipped, stop.foot, post)
            val b = joined(walls.last(), back.endVertex, segment(back.startVertex, stop.foot), stop.foot, post)
            return listOf(a, b)
        }

        private fun closes(label: String, loop: Loop, front: Coedge, back: Coedge): Body? {
            val walls = listOf(front, back).mapNotNull { wall(it.edge) }
            val sideWall = wall(edge) ?: return null
            if (walls.size != 2) return null
            return crossing(front, back, walls.last())?.let { stop ->
                val cap = capOf(walls + sideWall) ?: return@let null
                val all = stopAt(walls, front, back, stop)
                val part = removed(front.edge, checkNotNull(all.first().retained), stop.foot)
                val extension = segment(back.endVertex, stop.foot)
                val rim = listOf(edge, extension, part)
                val cut = base.withLoops(listOf(closedLoop(rim, base.surface, base.forward)))
                if (clear(walls + sideWall, cap, cut)) {
                    val floor = extended(loop, walls, all, null)
                    complete(label, walls, all, Rails(sideWall.high, null, floor))
                } else {
                    null
                }
            }
        }

        // A second pass of the same rib across the contact line can close a pocket in the old floor.
        private inner class Fold(val loop: Loop, val route: List<Coedge>, val channel: Channel, val front: List<Piece>) {
            private val first = checkNotNull(front.last().foot)
            private val last = checkNotNull(channel.piece.foot)
            private val bridge = segment(first, last)
            private val remaining = route.drop(front.size).dropLast(1)

            private fun crosses(use: Coedge): Boolean {
                val low = use.edge
                val hit = curveSurfaceContact(low.curve, low.start, low.end, tangent, tolerance)
                return !hit.liesOnSurface && hit.parameters.any { bridge.distanceTo(low.curve.point(it)) <= epsilon }
            }

            private fun reach(low: Vertex) = low.position.distanceTo(first.position)

            fun split(label: String): Body? {
                val hits = remaining.indices.filter { crosses(remaining[it]) }
                if (hits.size != 2) return null
                val (i, j) = hits
                val path = remaining.subList(i, j + 1)
                val run = path.mapNotNull { wall(it.edge) }
                val across = x(path.first().startVertex.position) > distance && x(path.last().endVertex.position) > distance
                if (run.size != path.size || !across) return null
                return clipped(run)?.let { middle ->
                    val a = middle.first().foot
                    val two = middle.count { it.foot != null } == 2
                    val b = middle.last().foot?.takeIf { two }
                    if (a != null && b != null && reach(a) + epsilon < reach(b)) {
                        val span = Span(i, j, run, middle, segment(first, a), segment(b, last))
                        connect(label, span)
                    } else {
                        null
                    }
                }
            }

            private fun connect(label: String, span: Span): Body? {
                val pieces = front + span.middle + channel.piece
                val changed = channel.walls + span.walls + channel.end
                val sideWall = wall(edge) ?: return null
                val contact = listOf(span.head, span.tail)
                if (contact.any { base.locate(it.midpoint, tolerance) != Containment.INSIDE }) return null
                return capOf(changed + sideWall)?.let { cap ->
                    val cutEdges = changed.dropLast(1).zip(pieces) { wall, piece ->
                        piece.retained?.let { removed(wall.low, it, checkNotNull(piece.foot)) } ?: wall.low
                    } + contact + edge + segment(channel.extend, last)
                    val cut = base.withLoops(listOf(closedLoop(cutEdges, base.surface, base.forward)))
                    if (clear(changed + sideWall, cap, cut)) {
                        val rails = pieces.mapNotNull(Piece::contact) + contact + sideWall.high
                        val floors = floors(span)
                        val patch = Face(round, false, listOf(closedLoop(rails, round, false)), FaceName(label))
                        val edited = changed.zip(pieces) { former, now -> former.face to listOf(now.face) }.toMap()
                        val made = carriedBody(body, edited + (base to floors) + (side to emptyList()), listOf(patch))
                        made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
                    } else {
                        null
                    }
                }
            }

            private fun floors(span: Span): List<Face> {
                val inner = listOfNotNull(front.last().retained, span.middle.first().retained, span.head)
                val outer = listOfNotNull(span.middle.last().retained, channel.piece.retained, span.tail)
                val island = closedLoop(inner + remaining.take(span.i).map(Coedge::edge), base.surface, base.forward)
                val residual = closedLoop(outer + remaining.drop(span.j + 1).map(Coedge::edge), base.surface, base.forward)
                val small = pieceName(base.name, listOf(channel.walls.last().face.name, span.walls.first().face.name))
                val large = pieceName(base.name, listOf(span.walls.last().face.name, channel.end.face.name))
                val main = base.loops.map { if (it === loop) residual.reversed() else it }
                return listOf(
                    Face(base.surface, base.forward, main, large, base.origins),
                    Face(base.surface, base.forward, listOf(island), small, base.origins),
                )
            }
        }

        private fun external(label: String): Body? {
            val nearby = base.loopTree.where { it.overlaps(edge.box, epsilon) }.map(base.loops::get)
            val loop = nearby.singleOrNull { ring -> ring.coedges.any { it.edge === edge } && BodyCheck.hole(base, ring) } ?: return null
            val at = loop.coedges.indexOfFirst { it.edge === edge }
            val route = loop.coedges.drop(at + 1) + loop.coedges.take(at)
            if (route.size < 2) return null
            val front = channel(route)
            val ordered = if (front != null) route else route.asReversed().map(Coedge::reversed)
            val span = front ?: channel(ordered)
            return if (span != null) {
                open(label, loop, ordered, span)
            } else {
                closes(label, loop, route.first(), route.last())
                    ?: closes(label, loop, route.last().reversed(), route.first().reversed())
            }
        }

        private fun boundary(): List<Wall>? {
            val walls = base.edges.mapNotNull(::wall)
            if (walls.size != base.edges.size) return null
            val cap = capOf(walls) ?: return null
            return walls.takeIf { clear(walls, cap) }
        }

        private fun clipped(walls: List<Wall>): List<Piece>? {
            val posts = walls.flatMap { it.posts.toList() }.toMap()
            val corners = posts.mapNotNull { (v, post) -> cut(v, post)?.let { v to it } }.toMap()
            if (corners.size != posts.size) return null
            return walls.mapNotNull { slice(it, corners) }.takeIf { it.size == walls.size }
        }

        private fun rail(slices: List<Piece>): Edge? {
            val ends = slices.mapNotNull(Piece::foot)
            if (ends.size != 2) return null
            return segment(ends.first(), ends.last()).takeIf { base.locate(it.midpoint, tolerance) == Containment.INSIDE }
        }

        fun formed(label: String): Body? = if (base.loops.size > 1) external(label) else internalPocket(label)

        private fun internalPocket(label: String): Body? {
            val walls = boundary() ?: return null
            val upper = walls.single { it.low === edge }.high
            val rest = walls.filterNot { it.low === edge }
            val slices = clipped(rest) ?: return null
            return rail(slices)?.let { rail ->
                val rim = slices.mapNotNull(Piece::retained) + rail
                val floor = base.withLoops(listOf(closedLoop(rim, base.surface, base.forward)))
                complete(label, rest, slices, Rails(upper, rail, floor))
            }
        }

        private fun complete(label: String, rest: List<Wall>, slices: List<Piece>, ends: Rails): Body? {
            val rails = slices.mapNotNull(Piece::contact) + listOfNotNull(ends.lower, ends.upper)
            val fillet = Face(round, false, listOf(closedLoop(rails, round, false)), FaceName(label))
            val edited = rest.zip(slices) { original, now -> original.face to listOf(now.face) }.toMap()
            val made = carriedBody(body, edited + (base to listOf(ends.floor)) + (side to emptyList()), listOf(fillet))
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }
    }

    fun made(base: Face, side: Face, height: Double, label: String): Body? = outcomeOf { Pocket(base, side, height).formed(label) }.orNull()
}
