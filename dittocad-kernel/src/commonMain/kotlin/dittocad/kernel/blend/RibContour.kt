package dittocad.kernel.blend

import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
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
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// Where the swept arc crosses another rim of the same rib, its boundary follows the entire connected strip.
internal class RibContour(
    private val body: Body,
    private val picked: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face>,
) {
    private val origin = picked.startVertex.position
    private val axis = (picked.endVertex.position - origin).normalized()

    private class Cut(val up: Vec3, val into: Vec3, val height: Double, val depth: Double) {
        fun along(at: Vertex, point: Vec3) = (at.position - point) dot into
    }

    private class Post(val tip: Vertex, val rail: Edge?)

    private fun post(wall: Face, rim: Edge, vertex: Vertex, cut: Cut): Post? {
        val upright = wall.edges.singleOrNull { it !== rim && (it.startVertex === vertex || it.endVertex === vertex) } ?: return null
        val foot = if (upright.startVertex === vertex) upright.endVertex else upright.startVertex
        if ((vertex.position - cut.up * cut.height).distanceTo(foot.position) > tolerance.linear) return null
        val x = cut.along(vertex, origin)
        return when {
            x >= cut.depth -> Post(vertex, upright)
            x <= tolerance.linear -> Post(foot, null)
            else -> {
                val u = cut.depth - x
                val drop = u * u / (radius + sqrt(radius * radius - u * u))
                val tip = Vertex(vertex.position - cut.up * drop)
                Post(tip, segment(tip, foot))
            }
        }
    }

    private class Wall(val face: Face, val foot: Edge, val base: Face)

    private fun wall(top: Face, use: Coedge, cut: Cut): Wall? {
        val face = body.facesOn(use.edge).singleOrNull { it !== top }?.takeIf { it.surface is Plane } ?: return null
        val sides = face.edges.takeIf { it.size == 4 && it.all { edge -> edge.curve is Line } }
        val foot = sides?.singleOrNull { edge ->
            val start = edge.startVertex
            val end = edge.endVertex
            start !== use.startVertex && start !== use.endVertex && end !== use.startVertex && end !== use.endVertex
        } ?: return null
        val base = body.facesOn(foot).singleOrNull { it !== face }
        val parallel = base?.surface is Plane && base.normalAt(origin).distanceTo(cut.up) <= tolerance.angular
        return if (base != null && parallel) Wall(face, foot, base) else null
    }

    private class Run(
        val span: RibSections.Section,
        val walls: List<Wall>,
        val posts: List<Post>,
        val corners: List<Vertex>,
        val first: Edge,
        val last: Edge,
    )

    private fun run(top: Face, span: RibSections.Section, cut: Cut): Run? {
        val walls = span.across.map { wall(top, it, cut) ?: return null }
        val corners = span.across.map(Coedge::startVertex) + span.across.last().endVertex
        val posts = corners.mapIndexed { i, vertex ->
            val at = minOf(i, walls.lastIndex)
            post(walls[at].face, span.across[at].edge, vertex, cut) ?: return null
        }
        val first = segment(corners.first(), span.a)
        val last = segment(span.b, corners.last())
        return Run(span, walls, posts, corners, first, last)
    }

    private fun upright(top: Face, use: Coedge, base: Face, cut: Cut): Face? {
        val wall = wall(top, use, cut)?.takeIf { it.base === base } ?: return null
        val feet = listOf(wall.foot.startVertex, wall.foot.endVertex)
        return wall.face.takeIf {
            listOf(use.startVertex, use.endVertex).all { tip ->
                feet.any { (tip.position - cut.up * cut.height).distanceTo(it.position) <= tolerance.linear }
            }
        }
    }

    private fun clear(top: Face, runs: List<Run>, cut: Cut): Boolean {
        val base = runs.flatMap { it.walls }.map(Wall::base).distinct().singleOrNull() ?: return false
        val topEnds = runs.flatMap { it.corners.drop(1).dropLast(1) + it.span.a + it.span.b }
        val hull = topEnds.flatMap { listOf(it.position, it.position - cut.up * cut.height) }
        val own = top.loops.single().coedges.mapNotNull { upright(top, it, base, cut) } + top + base
        val limits = listOf(
            origin to cut.up,
            origin - cut.up * cut.height to -cut.up,
            origin to -cut.into,
            origin + cut.into * cut.depth to cut.into,
        )
        return RibClearance(hull, tolerance, limits).clear(own, meeting)
    }

    private fun boundary(cylinder: Cylinder, wall: Wall, from: Vertex, to: Vertex): Coedge {
        val path = when {
            from === wall.foot.startVertex && to === wall.foot.endVertex -> wall.foot
            from === wall.foot.endVertex && to === wall.foot.startVertex -> wall.foot
            abs((from.position - to.position) dot cylinder.frame.x) <= tolerance.linear &&
                abs((from.position - to.position) dot cylinder.frame.y) <= tolerance.linear -> segment(from, to)
            else -> {
                val middle = (from.position + to.position) / 2.0
                val curve = sectionNear(cylinder, wall.face.surface, middle, radius, tolerance, listOf(from.position, to.position))
                along(curve, from, to, middle)
            }
        }
        return Coedge(path, path.startVertex === from)
    }

    private fun walls(run: Run, path: List<Coedge>): Map<Face, List<Face>> = run.walls.mapIndexed { i, wall ->
        val arc = path[i].edge
        val raised = if (arc === wall.foot) {
            emptyList()
        } else {
            val first = run.first.takeIf { i == 0 }
            val last = run.last.takeIf { i == run.walls.lastIndex }
            val boundary = listOfNotNull(arc, first, last, run.posts[i].rail, run.posts[i + 1].rail, wall.foot)
            val loop = closedLoop(boundary, wall.face.surface, wall.face.forward)
            listOf(wall.face.withLoops(listOf(loop)))
        }
        wall.face to raised
    }.toMap()

    private class Part(val path: List<Coedge>, val upper: Face, val changes: Map<Face, List<Face>>)

    private fun part(top: Face, run: Run, next: Run, cylinder: Cylinder): Part {
        val tips = listOf(run.span.a) + run.posts.drop(1).dropLast(1).map(Post::tip) + run.span.b
        val path = run.walls.mapIndexed { i, wall -> boundary(cylinder, wall, tips[i], tips[i + 1]) }
        val rail = segment(run.span.b, next.span.a)
        val cap = Loop(listOf(Coedge(run.last, true)) + run.span.past + Coedge(next.first, true) + Coedge(rail, false))
        val bounds = listOf(run.walls.last().face.name, next.walls.first().face.name)
        val label = if (run === next) top.name else pieceName(top.name, bounds)
        val left = Face(top.surface, top.forward, listOf(cap), label, top.origins)
        return Part(path + Coedge(rail, true), left, walls(run, path))
    }

    private fun round(top: Face, runs: List<Run>, cut: Cut, label: FaceName): Body? {
        val centre = runs.first().span.a.position - cut.up * radius
        val cylinder = Cylinder(Frame.fromZ(centre, axis, cut.up), radius)
        val parts = runs.mapIndexed { i, run -> part(top, run, runs[(i + 1) % runs.size], cylinder) }
        val patch = Face(cylinder, true, listOf(Loop(parts.flatMap(Part::path))), label)
        val changes = parts.flatMap { it.changes.entries }.associate { it.key to it.value } + (top to parts.map(Part::upper))
        val made = carriedBody(body, changes, listOf(patch))
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    fun made(top: Face, side: Face, height: Double, depth: Double, name: String): Body? {
        val cut = Cut(top.normalAt(origin), -side.normalAt(origin), height, depth)
        val spans = RibSections(picked, cut.into, depth, tolerance).sections(top) ?: return null
        val runs = spans.map { run(top, it, cut) ?: return null }
        val label = listOf(top, side).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        return if (clear(top, runs, cut)) round(top, runs, cut, FaceName(label)) else null
    }
}
