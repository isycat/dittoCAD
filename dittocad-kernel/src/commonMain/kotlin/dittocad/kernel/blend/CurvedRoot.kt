package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.quadraticRoots
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

internal class CurvedRoot(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val epsilon = tolerance.linear
    private val from = edge.startVertex
    private val ends = listOf(from, edge.endVertex)
    private val origin = from.position

    private class EndCut(val parameter: Double, val foot: Vertex, val plane: Plane)

    private class Cap(val face: Face, val arc: Edge, val leg: Edge)

    private class Front(val rim: Edge, val posts: List<Edge>, val face: Face)

    private class Tip(val faces: List<Face>, val arc: Edge, val legs: List<Edge>)

    private class End(val post: Edge, val high: Vertex, val wall: Face, val out: Vec3)

    private fun end(wall: Face, v: Vertex): End? {
        val post = wall.edges.singleOrNull { it.curve is Line && (it.startVertex === v || it.endVertex === v) } ?: return null
        val top = if (post.startVertex === v) post.endVertex else post.startVertex
        val side = body.facesOn(post).singleOrNull { it !== wall } ?: return null
        val direction = if (v === from) -edge.curve.derivative(edge.start) else edge.curve.derivative(edge.end)
        return End(post, top, side, direction.normalized())
    }

    private fun revised(face: Face, old: Edge, path: List<Coedge>): Face {
        val other = path.asReversed().map { Coedge(it.edge, !it.forward) }
        val uses = face.loops.map { loop ->
            if (loop.coedges.none { it.edge === old }) {
                loop
            } else {
                val changed = loop.coedges.flatMap { use ->
                    when {
                        use.edge !== old -> listOf(use)
                        use.startVertex === path.first().startVertex -> path
                        else -> other
                    }
                }
                Loop(changed)
            }
        }
        return face.withLoops(uses)
    }

    private inner class Band(val base: Face, val side: Face, val pair: List<End>, val crown: Edge, val top: Face) {
        private val normal = base.normalAt(origin)
        private val direction = if (((pair.first().high.position - origin) dot normal) > 0) 1.0 else -1.0
        private val up = normal * direction
        private val height = (pair.first().high.position - origin) dot up
        private val reach = sqrt(height * (2 * radius - height))
        private val across = normal cross edge.curve.derivative(edge.start)
        private val orientation = if ((side.normalAt(origin) dot across) > 0) 1.0 else -1.0

        private fun transverse(curve: BSplineCurve): Boolean {
            val shape = side.surface as BSplineSurface
            if (shape.weights != null) return false
            val alongU = shape.degreeU == curve.degree && shape.degreeV == 1
            val alongV = shape.degreeV == curve.degree && shape.degreeU == 1
            if (!alongU && !alongV) return false
            val knots = if (alongU) shape.knotsU else shape.knotsV
            val rows = if (alongU) shape.net else shape.net.first().indices.map { j -> shape.net.map { it[j] } }
            return matches(curve, rows, knots) || matches(curve, rows.asReversed(), knots.asReversed())
        }

        private fun matches(curve: BSplineCurve, rows: List<List<Vec3>>, knots: List<Double>): Boolean {
            if (curve.knots.size != knots.size || curve.points.size != rows.size) return false
            val normalized = curve.knots.zip(knots).all { (u, t) ->
                val along = (u - curve.from) / (curve.to - curve.from)
                val across = (t - knots.first()) / (knots.last() - knots.first())
                abs(along - across) <= tolerance.angular
            }
            return normalized && curve.points.zip(rows).all { (p, row) ->
                val low = minOf((row.first() - p) dot up, (row.last() - p) dot up)
                val high = maxOf((row.first() - p) dot up, (row.last() - p) dot up)
                low <= epsilon && high >= height - epsilon && row.all { ((it - p) cross up).length <= epsilon }
            }
        }

        private fun valid(): Boolean {
            val sweep = (side.surface as BSplineSurface).sweepWay(tolerance) ?: return false
            val square = (sweep cross up).length < tolerance.angular && pair.zip(ends).all { (q, v) ->
                q.high.position.distanceTo(v.position + up * height) <= epsilon
            }
            return square && height > epsilon && height < radius - epsilon && top.normalAt(origin).distanceTo(normal) <= tolerance.angular
        }

        private fun beyondEnd(face: Face, i: Int): Boolean {
            val end = pair[i]
            val v = ends[i].position
            val sheet = face.surface as? BSplineSurface
            if (sheet != null) return sheet.net.all { row -> row.all { ((it - v) dot end.out) >= -epsilon } }
            val range = face.spanAlong(end.out) ?: return false
            return range.start >= (v dot end.out) - epsilon
        }

        private fun insideHole(torus: Torus, points: List<Vec3>): Boolean {
            val radial = maxOf(0.0, torus.major - points.maxOf { torus.frame.offAxis(it) })
            val z = points.map { (it - torus.frame.origin) dot torus.frame.z }
            val along = maxOf(0.0, z.min(), -z.max())
            return sqrt(radial * radial + along * along) > torus.minor + epsilon
        }

        private fun outside(face: Face, points: List<Vec3>, axes: List<Vec3>): Boolean {
            val net = (face.surface as? BSplineSurface)?.net?.flatten()
            return axes.any { d ->
                val span = face.spanAlong(d)
                val from = span?.start ?: -face.extent.reachAlong(Vec3.ZERO, -d)
                val to = span?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, d)
                val low = net?.minOf { it dot d }?.let { maxOf(from, it) } ?: from
                val high = net?.maxOf { it dot d }?.let { minOf(to, it) } ?: to
                points.all { (it dot d) < low - epsilon } || points.all { (it dot d) > high + epsilon }
            }
        }

        private fun spare(face: Face, points: List<Vec3>, axes: List<Vec3>): Boolean {
            val neighbor = pair.indices.firstOrNull { pair[it].wall === face }
            if (neighbor != null) return beyondEnd(face, neighbor)
            val clear = when (val shape = face.surface) {
                is Torus -> insideHole(shape, points)
                is Plane -> (shape.frame.z cross up).length <= tolerance.angular &&
                    abs(shape.signedDistance(origin + up * height)) <= epsilon
                else -> false
            }
            return clear || outside(face, points, axes)
        }

        private fun touchesBase(face: Face): Boolean {
            val vertical = when (val shape = face.surface) {
                is Plane -> abs(shape.frame.z dot up) <= tolerance.angular
                is BSplineSurface -> shape.sweepWay(tolerance)?.let { (it cross up).length <= tolerance.angular } == true
                else -> false
            }
            return vertical && face.edges.any { base in body.facesOn(it) }
        }

        private fun fit(sheet: BSplineSurface, width: Double): List<Face>? {
            val net = sheet.net.flatten()
            val points = net + net.map { it + up * ((origin - it) dot up) }
            val chord = (edge.endVertex.position - origin).normalized()
            val axes = listOf(chord, up, up cross chord) + pair.flatMap { listOf(it.out, up cross it.out) }
            val supported = pair.indices.all { i -> points.all { p -> ((p - ends[i].position) dot pair[i].out) <= epsilon } }
            if (!supported) return null
            val supports = listOf(side, top, base)
            val feet = if (width < reach) emptyList() else listOf(sheet.net.first().first(), sheet.net.last().first())
            val extra = feet.mapIndexedNotNull { i, p ->
                val far = continuation(i, p) ?: return@mapIndexedNotNull null
                val j = feet.lastIndex - i
                if (((far - ends[j].position) dot pair[j].out) >= -epsilon) return null
                far
            }
            val scope = points + extra
            val hits = meeting(Aabb.of(scope), epsilon).filterNot { it in supports || spare(it, scope, axes) }
            return hits.takeIf { hits.all(::touchesBase) && (it.isNotEmpty() || (extra.isEmpty() && width == reach)) }
        }

        private fun cap(i: Int, foot: Vertex, label: String, post: Edge): Cap {
            val end = pair[i]
            val direct = post === end.post
            val v = if (direct) ends[i] else post.startVertex
            val high = if (direct) end.high else post.endVertex
            val n = (foot.position - v.position).normalized()
            val circle = Circle(Frame(foot.position + up * radius, -up, -n), radius)
            val arc = Edge(circle, 0.0, asin(reach / radius), foot, high)
            val leg = segment(v, foot)
            val normal = if (direct) end.out * direction else end.out
            val plane = Plane(Frame.fromZ(v.position, normal))
            val loop = closedLoop(listOf(post, leg, arc), plane, true)
            return Cap(Face(plane, true, listOf(loop), FaceName("$label.end$i")), arc, leg)
        }

        // Projecting a terminal circle along its tangent to a transverse plane produces an ellipse.
        private fun continuation(i: Int, foot: Vec3): Vec3? {
            val end = pair[i]
            val plane = end.wall.surface as? Plane ?: return null
            val v = ends[i].position
            val axis = end.wall.normalAt(v)
            val along = -(axis dot end.out)
            if (direction > 0.0 || along <= tolerance.angular || abs(plane.frame.z dot up) > tolerance.angular) return null
            val travel = ((foot - v) dot axis) / along
            return (foot + end.out * travel).takeIf { travel > epsilon }
        }

        // A plane on a polynomial quadratic span is scalar quadratic in its parameter.
        private fun intersections(rim: Edge, plane: Plane): List<Vec3> {
            val curve = rim.curve
            if (curve !is BSplineCurve || curve.degree != 2 || curve.weights != null) {
                val roots = curveSurfaceContact(curve, rim.start, rim.end, plane, tolerance)
                return roots.parameters.map { curve.point(it) }
            }
            return curve.knots.zipWithNext().flatMap { (u, v) ->
                val a = maxOf(u, rim.start)
                val b = minOf(v, rim.end)
                if (b <= a) return@flatMap emptyList()
                val low = plane.signedDistance(curve.point(a))
                val high = plane.signedDistance(curve.point(b))
                val mid = plane.signedDistance(curve.point((a + b) / 2.0))
                val quadratic = 2.0 * (low + high - 2.0 * mid)
                val linear = high - low - quadratic
                quadraticRoots(quadratic, linear, low).filter { it in 0.0..1.0 }.map { curve.point(a + (b - a) * it) }
            }
        }

        private fun edgeOfPlane(i: Int, far: Vec3, plane: Plane): Double? {
            val p = ends[i].position
            val span = far - p
            val wall = pair[i].wall
            fun position(q: Vec3): Double? {
                val at = ((q - p) dot span) / (span dot span)
                val error = q.distanceTo(p + span * at)
                return at.takeIf { error <= epsilon && at * reach > epsilon && (1.0 - at) * reach > epsilon }
            }
            return meeting(Aabb.of(listOf(p, far)), epsilon).filter { it !== side && it !== wall && it !== base }.flatMap { face ->
                face.edges.filter { base in body.facesOn(it) }.flatMap { rim ->
                    val pins = listOf(rim.startVertex.position, rim.endVertex.position)
                    (pins + intersections(rim, plane)).mapNotNull(::position)
                }
            }.minOrNull()
        }

        private fun projected(i: Int, post: Edge, foot: Vertex, label: String): Tip {
            val cap = cap(i, foot, label, post)
            val point = continuation(i, foot.position) ?: return Tip(listOf(cap.face), cap.arc, listOf(cap.leg))
            val v = post.startVertex
            val span = point - v.position
            val flat = pair[i].wall.surface as Plane
            val stop = edgeOfPlane(i, point, flat) ?: return Tip(listOf(cap.face), cap.arc, listOf(cap.leg))
            val mid = Vertex(v.position + span * stop)
            val tail = reach * (1.0 - stop)
            val seam = Vertex(mid.position + up * (radius - sqrt(radius * radius - tail * tail)))
            val centre = point + up * radius
            val ellipse = Ellipse(Frame(centre, -span.normalized(), -up), radius * span.length / reach, radius)
            val theta = PI / 2.0 - asin(tail / radius)
            val corner = Edge(ellipse, PI / 2.0 - asin(reach / radius), theta, post.endVertex, seam)
            val line = foot.position - mid.position
            val tip = Ellipse(Frame(foot.position + up * radius, -line.normalized(), -up), radius * line.length / tail, radius)
            val curve = Edge(tip, theta, PI / 2.0, seam, foot)
            val leg = segment(v, mid)
            val straight = segment(mid, foot)
            val split = segment(mid, seam)
            val plane = Plane(Frame.fromZ(v.position, -pair[i].wall.normalAt(v.position)))
            val loop = closedLoop(listOf(post, leg, split, corner), plane, true)
            val close = Face(plane, true, listOf(loop), FaceName("$label.end$i"))
            val out = pair[i].out
            val axis = out - line * ((line dot out) / (line dot line))
            val back = Plane(Frame.fromZ(foot.position, axis.normalized()))
            val shape = closedLoop(listOf(straight, split, curve), back, true)
            val taper = Face(back, true, listOf(shape), FaceName("$label.tip$i"))
            val cylinder = Cylinder(Frame.fromZ(foot.position + up * radius, pair[i].out, -up), radius)
            val path = closedLoop(listOf(cap.arc, curve, corner), cylinder, false)
            val roll = Face(cylinder, false, listOf(path), FaceName("$label.past$i"))
            return Tip(listOf(close, taper, roll), cap.arc, listOf(leg, straight))
        }

        private fun rail(sheet: BSplineSurface, at: Int, start: Vertex, end: Vertex): Edge {
            val points = sheet.net.map { it[at] }
            val weights = checkNotNull(sheet.weights).map { it[at] }
            val curve = BSplineCurve(sheet.degreeU, sheet.knotsU, points, weights)
            return Edge(curve, curve.from, curve.to, start, end)
        }

        private fun shortFront(sheet: BSplineSurface, feet: List<Vertex>, rim: Edge, label: String): Front {
            val knots = listOf(0.0, 0.0, 1.0, 1.0)
            val net = sheet.net.map { row -> listOf(row.first() + up * ((origin - row.first()) dot up), row.first()) }
            val weights = checkNotNull(sheet.weights).map { listOf(it.first(), it.first()) }
            val end = BSplineSurface(sheet.degreeU, 1, sheet.knotsU, knots, net, weights)
            val pins = listOf(Vertex(net.first().first()), Vertex(net.last().first()))
            val front = rail(end, 0, pins.first(), pins.last())
            val posts = pins.zip(feet, ::segment)
            val forward = orientation < 0
            val loop = closedLoop(listOf(front, rim) + posts, end, forward)
            return Front(front, posts, Face(end, forward, listOf(loop), FaceName("$label.front")))
        }

        private fun truncated(i: Int, stop: Edge, post: Edge, label: String, width: Double): Tip {
            val v = post.startVertex
            val pin = stop.startVertex
            val n = (pin.position - v.position).normalized()
            val circle = Circle(Frame(v.position + n * reach + up * radius, -up, -n), radius)
            val arc = Edge(circle, asin((reach - width) / radius), asin(reach / radius), stop.endVertex, post.endVertex)
            val leg = segment(v, pin)
            val plane = Plane(Frame.fromZ(v.position, pair[i].out))
            val loop = closedLoop(listOf(post, leg, stop, arc), plane, true)
            val face = Face(plane, true, listOf(loop), FaceName("$label.end$i"))
            return Tip(listOf(face), arc, listOf(leg))
        }

        // A shorter section must clear both ends and stop before either the fold or an unresolved front edge.
        private fun width(piece: BSplineCurve, limit: Double): Double? {
            if (limit > reach) return reach
            val required = listOf(piece.from, piece.to).mapIndexed { i, t ->
                val normal = (up cross piece.derivative(t)).normalized() * orientation
                val p = ends[i].position
                val plane = Plane(Frame.fromZ(p, pair[i].out))
                val at = edgeOfPlane(i, p + normal * reach, plane) ?: return null
                at * reach
            }.max()
            val bound = minOf(limit - epsilon, reach - sqrt(epsilon * (2 * radius - epsilon)))
            return ((required + bound) / 2.0).takeIf { it > required + epsilon && it < bound }
        }

        private fun continuationOf(wall: Face, foot: Vec3, origin: Vec3, normal: Vec3): Boolean {
            val span = foot - origin
            fun inside(pin: Vertex): Boolean {
                val gap = pin.position - origin
                val k = (gap dot span) / (span dot span)
                return k > 0.0 && k < 1.0 && (gap - span * k).length <= epsilon
            }
            return meeting(Aabb.of(listOf(origin, foot)), epsilon).any { face ->
                val flat = face.surface as? Plane ?: return@any false
                val same = abs(flat.signedDistance(origin)) <= epsilon && face.normalAt(origin).distanceTo(normal) <= tolerance.angular
                face !== wall && same && face.edges.any { e ->
                    base in body.facesOn(e) && (inside(e.startVertex) || inside(e.endVertex))
                }
            }
        }

        // Every parallel advances in the projected chord direction until the first fold.
        private fun oppositePlane(i: Int, rim: Edge, piece: BSplineCurve): EndCut? {
            val end = pair[i]
            if (direction > 0.0 || end.wall.surface !is Plane) return null
            val v = ends[i].position
            val normal = end.wall.normalAt(v)
            val axis = if (i == 0) normal else -normal
            val vertical = abs(up dot normal) < tolerance.angular && (end.out dot normal) < -tolerance.angular
            val near = if (i == 0) rim.startVertex else rim.endVertex
            val distant = if (i == 0) rim.endVertex else rim.startVertex
            val across = ((near.position - v) dot normal) < -epsilon && ((distant.position - v) dot normal) > epsilon
            if (!vertical || !across || piece.points.zipWithNext().any { (x, y) -> ((y - x) dot axis) <= epsilon }) return null
            val plane = Plane(Frame.fromZ(v, -normal))
            val at = monotoneRoot({ t -> plane.signedDistance(rim.curve.point(t)) }, rim.start, rim.end)
            val foot = Vertex(rim.curve.point(at))
            return EndCut(at, foot, plane).takeIf { continuationOf(end.wall, foot.position, v, normal) }
        }

        private fun joined(i: Int, end: EndCut, post: Edge, sheet: BSplineSurface, label: String): Tip {
            val at = if (i == 0) sheet.knotsU.first() else sheet.knotsU.last()
            val u = (at + end.parameter) / 2.0
            val origin = sheet.point(Vec2(u, 1.0)) - up * height
            val normal = (sheet.point(Vec2(u, 0.0)) - origin).normalized()
            val width = -end.plane.signedDistance(origin) / (normal dot end.plane.frame.z)
            val tail = reach - width
            val probe = origin + normal * width + up * (radius - sqrt(radius * radius - tail * tail))
            val through = listOf(end.foot.position, probe, post.endVertex.position)
            val section = sectionNear(sheet, end.plane, probe, radius, tolerance, through, followed = true)
            val arc = along(section, end.foot, post.endVertex, probe)
            val leg = segment(post.startVertex, end.foot)
            val path = closedLoop(listOf(post, leg, arc), end.plane, true)
            return Tip(listOf(Face(end.plane, true, listOf(path), FaceName("$label.end$i"))), arc, listOf(leg))
        }

        private fun tool(sheet: BSplineSurface, piece: BSplineCurve, label: String, width: Double): Body {
            val bottom = ends.map { Vertex(it.position) }
            val upper = pair.map { Vertex(it.high.position) }
            val feet = listOf(Vertex(sheet.net.first().first()), Vertex(sheet.net.last().first()))
            val raw = rail(sheet, 0, feet.first(), feet.last())
            val cuts = ends.indices.map { if (width == reach) oppositePlane(it, raw, piece) else null }
            val a = cuts.first()
            val b = cuts.last()
            val rim = if (a == null && b == null) {
                raw
            } else {
                val first = a?.foot ?: raw.startVertex
                val last = b?.foot ?: raw.endVertex
                Edge(raw.curve, a?.parameter ?: raw.start, b?.parameter ?: raw.end, first, last)
            }
            val high = rail(sheet, sheet.degreeV, upper.first(), upper.last())
            val low = Edge(piece, piece.from, piece.to, bottom.first(), bottom.last())
            val post = bottom.zip(upper, ::segment)
            val front = if (width < reach) shortFront(sheet, feet, rim, label) else null
            val caps = feet.mapIndexed { i, point ->
                val cut = cuts[i]
                when {
                    cut != null -> joined(i, cut, post[i], sheet, label)
                    front == null -> projected(i, post[i], point, label)
                    else -> truncated(i, front.posts[i], post[i], label, width)
                }
            }
            val back = if (direction > 0) !side.forward else side.forward
            val start = closedLoop(listOf(low, high) + post, side.surface, back)
            val wall = Face(side.surface, back, listOf(start), FaceName("$label.back"))
            val floor = Plane(Frame.fromZ(origin, -up))
            val around = closedLoop(listOf(low, front?.rim ?: rim) + caps.flatMap(Tip::legs), floor, true)
            val land = Face(floor, true, listOf(around), FaceName("$label.land"))
            val surface = closedLoop(listOf(rim, high) + caps.map(Tip::arc), sheet, orientation < 0)
            val patch = Face(sheet, orientation < 0, listOf(surface), FaceName(label))
            return Body(caps.flatMap(Tip::faces) + listOfNotNull(wall, land, patch, front?.face))
        }

        private fun trim(sheet: BSplineSurface, piece: BSplineCurve, label: String, width: Double): Body? {
            val tool = tool(sheet, piece, label, width)
            if (BodyCheck.findings(tool, tolerance).isNotEmpty()) return null
            val cut = if (direction > 0) Booleans.union(body, tool, tolerance) else Booleans.subtract(body, tool, tolerance)
            val checkTolerance = if (direction > 0) tolerance.meeting(body, tool) else tolerance
            return cut.orNull()?.takeIf {
                it.facesAnswering(FaceName(label)).size == 1 && it.facesAnswering(FaceName("$label.front")).isEmpty() &&
                    covered(tool, it, label) &&
                    BodyCheck.findingsSince(it, listOf(body), checkTolerance).isEmpty()
            }
        }

        // The extra plane only closes the tool behind its stop and must disappear completely.
        private fun covered(tool: Body, cut: Body, label: String): Boolean = ends.indices.all { i ->
            val past = FaceName("$label.past$i")
            cut.facesAnswering(FaceName("$label.tip$i")).isEmpty() && cut.facesAnswering(past).size == tool.facesAnswering(past).size
        }

        private fun fill(sheet: BSplineSurface, label: String): Body? {
            val feet = listOf(Vertex(sheet.net.first().first()), Vertex(sheet.net.last().first()))
            val rim = rail(sheet, 0, feet.first(), feet.last())
            if (base.locate(rim.midpoint, tolerance) != Containment.INSIDE) return null
            val high = rail(sheet, sheet.degreeV, pair.first().high, pair.last().high)
            val caps = feet.mapIndexed { i, point -> cap(i, point, label, pair[i].post) }
            val path = listOf(Coedge(caps.first().leg, true), Coedge(rim, true), Coedge(caps.last().leg, false))
            val flat = revised(base, edge, path)
            val crest = revised(top, crown, listOf(Coedge(high, true)))
            val loop = closedLoop(listOf(rim, high) + caps.map(Cap::arc), sheet, orientation * direction < 0.0)
            val patch = Face(sheet, orientation * direction < 0.0, listOf(loop), FaceName(label))
            val changes = mapOf(base to listOf(flat), top to listOf(crest), side to emptyList())
            val result = carriedBody(body, changes, listOf(patch) + caps.map(Cap::face))
            val issues = BodyCheck.findingsSince(result, listOf(body), tolerance)
            return result.takeIf { issues.isEmpty() }
        }

        private fun lowRail(): BSplineCurve? {
            val low = if (direction > 0.0) edge else crown
            val shape = low.curve as? BSplineCurve ?: return null
            if (shape.degree != 2 || shape.weights != null) return null
            val piece = shape.between(low.start, low.end)
            val same = low === edge || low.startVertex === pair.first().high
            val pts = if (same) piece.points else piece.points.asReversed()
            val knots = if (same) piece.knots else piece.knots.asReversed().map { piece.from + piece.to - it }
            val net = pts.map { it + up * ((origin - it) dot up) }
            return BSplineCurve(piece.degree, knots, net)
        }

        fun built(name: String, checkRims: Boolean): Body? {
            if (!valid()) return null
            val piece = lowRail()?.takeIf(::transverse) ?: return null
            val roll = QuadraticRound(up, radius, height, orientation, tolerance)
            val label = listOf(side, base).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
            val width = width(piece, roll.limit(piece)) ?: return null
            val sheet = roll.surface(piece, width) ?: return null
            return fit(sheet, width)?.let { hits ->
                val adjusted = if (checkRims) SupportedRims(body, base, origin, up, tolerance).on(hits) else null
                when {
                    adjusted != null -> CurvedRoot(adjusted, edge, radius, tolerance).attempt(name, checkRims = false)
                    hits.isEmpty() -> fill(sheet, label)
                    else -> trim(sheet, piece, label, width)
                }
            }
        }
    }

    fun made(name: String): Body? = attempt(name, checkRims = true)

    private fun attempt(name: String, checkRims: Boolean): Body? = outcomeOf {
        if (edge.curve !is BSplineCurve || edge.isClosed) return@outcomeOf null
        val faces = body.facesOn(edge)
        val base = faces.singleOrNull { it.surface is Plane } ?: return@outcomeOf null
        val wall = faces.singleOrNull { it.surface is BSplineSurface && it.edges.size == ends.size * 2 } ?: return@outcomeOf null
        val pair = ends.map { end(wall, it) ?: return@outcomeOf null }
        val high = wall.edges.singleOrNull { it !== edge && pair.none { p -> p.post === it } } ?: return@outcomeOf null
        val top = body.facesOn(high).singleOrNull { it !== wall && it.surface is Plane } ?: return@outcomeOf null
        Band(base, wall, pair, high, top).built(name, checkRims)
    }.orNull()
}
