package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class TrimmedBevels(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)

    fun moved(distance: Double): Body? {
        val surface = face.surface as? Plane ?: return null
        if (!distance.isFinite() || distance >= -fit.linear) return null
        val origin = surface.frame.origin + face.normalAt(surface.frame.origin) * distance
        return face.loops.singleOrNull()?.let { between(it.coedges, Plane(surface.frame.copy(origin = origin))) }
    }

    private fun between(loop: List<Coedge>, landing: Plane): Body? {
        val posts = loop.filter { use ->
            use.edge.curve is Line && beside(face, use.edge)?.let { wall ->
                wall.surface is Cylinder && smoothAlong(use.edge, face, wall, fit)
            } == true
        }
        if (posts.size != 2 || posts[0].edge === posts[1].edge) return null
        val i = loop.indexOf(posts.first())
        val j = loop.indexOf(posts.last())
        val a = loop.subList(i + 1, j)
        val b = loop.drop(j + 1) + loop.take(i)
        if (a.isEmpty() || b.isEmpty()) return null
        return Trim(landing).make(posts, a, b)
    }

    private fun beside(owner: Face, e: Edge) = neighbours(e).singleOrNull { it !== owner }

    private fun Coedge.delta() = endVertex.position - startVertex.position

    private class Panel(val owner: Face, val path: List<Coedge>, val strip: RulingSection, val section: BSplineCurve) {
        val lip get() = path.first()
        val left get() = path[1]
        val back get() = path[2]
        val right get() = path.last()
    }

    private class Support(val panels: List<Panel>, val prior: Panel?, val next: Panel?)

    private class Corner(val rail: Coedge, val at: Double)

    private class Row(val rims: List<Coedge>, val walls: Map<Face, List<Face>>, val left: Coedge, val right: Coedge)

    private class Step(val top: Coedge, val end: Face)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val d = b.position - a.position
        return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
    }

    private fun edge(curve: BSplineCurve, t: Double, u: Double, a: Vertex, b: Vertex): Coedge? {
        if (t == u || curve.point(t).distanceTo(a.position) > fit.linear || curve.point(u).distanceTo(b.position) > fit.linear) return null
        return if (t < u) {
            Coedge(Edge(curve, t, u, a, b), true)
        } else {
            Coedge(Edge(curve, u, t, b, a), false)
        }
    }

    private inner class Trim(val landing: Plane) {
        private fun generator(post: Coedge): Vec3? {
            val side = beside(face, post.edge)?.surface as? Cylinder ?: return null
            val axis = side.frame.z
            val along = if ((post.delta() dot axis) > 0) axis else -axis
            val line = post.edge.curve as Line
            if (abs(along dot landing.frame.z) > fit.angular) return null
            val off = listOf(post.startParameter, post.endParameter).any {
                ((line.point(it) - post.edge.midpoint) cross along).length > fit.linear
            }
            return along.takeUnless { off }
        }

        fun make(posts: List<Coedge>, first: List<Coedge>, second: List<Coedge>): Body? {
            val p = generator(posts[0]) ?: return null
            val q = generator(posts[1]) ?: return null
            return if ((p + q).length <= fit.angular) trimmed(posts, first, second, p) else null
        }

        private fun trimmed(posts: List<Coedge>, first: List<Coedge>, second: List<Coedge>, p: Vec3): Body? {
            val axis = (p cross face.normalAt(landing.frame.origin)).normalized()
            val x = if ((first.first().delta() dot axis) > 0) axis else -axis
            val a = row(first, x, posts[0], posts[1]) ?: return null
            val b = row(second, -x, posts[1], posts[0]) ?: return null
            return if (a.walls.keys.any { it in b.walls }) null else joined(posts, a, b)
        }

        private fun joined(posts: List<Coedge>, a: Row, b: Row): Body? {
            val start = cap(posts[0], b.right, a.left, 0) ?: return null
            val stop = cap(posts[1], a.right, b.left, 1) ?: return null
            val uses = listOf(start.top) + a.rims + stop.top + b.rims
            val trimmed = Face(landing, face.forward, listOf(Loop(uses)), face.name, face.origins)
            val changes = a.walls + b.walls + (face to listOf(trimmed))
            val made = carriedBody(body, changes, listOf(start.end, stop.end))
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun cap(post: Coedge, right: Coedge, left: Coedge, index: Int): Step? {
            val top = line(right.endVertex, left.startVertex)
            if ((top.delta() dot post.delta()) <= 0.0) return null
            val loop = Loop(listOf(post, left.reversed(), top.reversed(), right.reversed()))
            val normal = post.delta() cross landing.frame.z
            val oriented = if ((normal dot (post.delta() cross -left.delta())) > 0) normal else -normal
            val plane = Plane(Frame.fromZ(post.startVertex.position, oriented))
            val name = FaceName("${face.name.value}~step$index")
            if (body.facesCalled(name).isNotEmpty()) return null
            return Step(top, Face(plane, true, listOf(loop), name))
        }

        private fun path(wall: Face, lip: Coedge): List<Coedge>? {
            val sides = wall.loops.singleOrNull()?.coedges?.takeIf { it.size == 4 } ?: return null
            val i = sides.indexOf(lip)
            if (i < 0) return null
            val ordered = sides.drop(i) + sides.take(i)
            return ordered.takeIf { it[1].edge.curve is Line && it.last().edge.curve is Line }
        }

        private fun panel(wall: Face, lip: Coedge): Panel? {
            val surface = wall.surface as? BSplineSurface ?: return null
            val path = path(wall, lip) ?: return null
            return RulingSection.from(surface, lip.endVertex.position, lip.startVertex.position, fit)?.let { strip ->
                val left = strip.back.points.first().distanceTo(path[1].endVertex.position)
                val right = strip.back.points.last().distanceTo(path.last().startVertex.position)
                if (maxOf(left, right) > fit.linear) {
                    null
                } else {
                    strip.section(landing.frame.z, landing::signedDistance)?.let { Panel(wall, path, strip, it) }
                }
            }
        }

        private fun past(support: Panel, left: Boolean): Panel? {
            val across = if (left) support.left else support.right
            val wall = beside(support.owner, across.edge) ?: return null
            val sides = wall.loops.singleOrNull()?.coedges ?: return null
            val i = sides.indexOf(across.reversed())
            val next = if (left) 1 else sides.lastIndex
            return if (i < 0) null else panel(wall, sides[(i + next) % sides.size])
        }

        private fun support(rim: List<Coedge>, x: Vec3): Support? {
            val core = rim.map { use ->
                val owner = beside(face, use.edge) ?: return null
                panel(owner, use.reversed()) ?: return null
            }
            return if (core.zipWithNext().all { (a, b) -> a.right == b.left.reversed() }) extended(core, x) else null
        }

        private fun extended(core: List<Panel>, x: Vec3): Support? {
            val acrossLeft = (core.first().left.delta() dot x) > fit.linear
            val acrossRight = (core.last().right.delta() dot x) > fit.linear
            val first = if (acrossLeft) past(core.first(), true) ?: return null else null
            val last = if (acrossRight) past(core.last(), false) ?: return null else null
            val panels = listOfNotNull(first) + core + listOfNotNull(last)
            return Support(panels, first, last).takeIf { panels.map { it.owner }.distinct().size == panels.size }
        }

        private fun row(rim: List<Coedge>, x: Vec3, origin: Coedge, limit: Coedge): Row? {
            val support = support(rim, x) ?: return null
            return Bevel(support, x).clipped(origin, limit)
        }

        private fun corner(panel: Panel, a: Vertex, s: Double, normal: Vec3): Corner? {
            val x: (Vec3) -> Double = { (it - a.position) dot normal }
            val t = panel.strip.crossing(panel.section, x) ?: return null
            if (!panel.strip.held(t, s, x)) return null
            return panel.strip.section(t, s, normal, x)?.let { curve ->
                val p = Vertex(panel.section.point(t))
                edge(curve, t, s, p, a)?.let { Corner(it, t) }
            }
        }

        private inner class Bevel(val support: Support, val x: Vec3) {
            private val panels = support.panels
            private val joins = panels.drop(1).map { wall ->
                line(Vertex(wall.section.point(wall.section.from)), wall.left.endVertex)
            }

            // The cylinder fixes the direction, but each closing plane must pass through both shared vertices.
            private fun normal(post: Coedge): Vec3 {
                val n = (post.delta() cross landing.frame.z).normalized()
                return if ((n dot x) > 0) n else -n
            }

            fun clipped(origin: Coedge, limit: Coedge): Row? {
                val a = panels.first()
                val b = panels.last()
                val low = if (a === support.prior) a.section.to else a.section.from
                val high = if (b === support.next) b.section.from else b.section.to
                val left = corner(a, origin.endVertex, low, normal(origin)) ?: return null
                val right = corner(b, limit.startVertex, high, normal(limit)) ?: return null
                return assembled(left, right)
            }

            private fun assembled(left: Corner, right: Corner): Row? {
                val edges = panels.indices.map { i -> rim(i, left, right) ?: return null }
                val start = left.rail
                val end = right.rail.reversed()
                val walls = panels.mapIndexed { i, wall ->
                    val loop = trimmedLoop(i, start, end, edges[i])
                    wall.owner to listOf(wall.owner.withLoops(listOf(loop)))
                }.toMap()
                return Row(edges, walls, start, end)
            }

            private fun rim(i: Int, left: Corner, right: Corner): Coedge? {
                val wall = panels[i]
                val u = if (i == 0) left.at else wall.section.from
                val v = if (i == panels.lastIndex) right.at else wall.section.to
                if (u >= v || !wall.strip.held(u, v, landing::signedDistance)) return null
                val from = joins.getOrNull(i - 1)?.startVertex ?: left.rail.startVertex
                val to = joins.getOrNull(i)?.startVertex ?: right.rail.startVertex
                if (((to.position - from.position) dot x) <= fit.linear) return null
                return edge(wall.section, u, v, from, to)
            }

            private fun trimmedLoop(i: Int, start: Coedge, end: Coedge, rim: Coedge): Loop {
                val wall = panels[i]
                val path = buildList {
                    if (wall === support.next) add(wall.lip)
                    if (i == panels.lastIndex) add(end)
                    add(rim.reversed())
                    if (i == 0) add(start)
                    if (wall === support.prior) add(wall.lip)
                    add(joins.getOrNull(i - 1) ?: wall.left)
                    add(wall.back)
                    add(joins.getOrNull(i)?.reversed() ?: wall.right)
                }
                return Loop(path)
            }
        }
    }
}
