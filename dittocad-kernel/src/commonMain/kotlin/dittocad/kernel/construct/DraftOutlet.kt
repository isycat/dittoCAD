package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.quadraticRoots
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.tan

// When a drafted tooth lifts off the cap, the shaft or the adjoining flank continues under its old footprint.
internal class DraftOutlet(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val borders by lazy { RoundBorders(fit) }

    fun drafted(face: Face, angle: Double, neutral: Frame): Body? {
        val cone = face.surface as? Cone ?: return null
        if (!face.forward || face.loops.size != 1 || face.edges.any { it.curve !is Circle }) return null
        if (abs(cone.frame.z dot neutral.z) > fit.angular) return null
        val arc = NeutralArc.of(face, neutral, angle, fit) ?: return null
        return outcomeOf { Tooth(face, cone, arc).made() }.orNull()
    }

    private fun Edge.other(at: Vertex) = if (startVertex === at) endVertex else startVertex

    private fun Edge.from(at: Vertex) = Coedge(this, startVertex === at)

    private fun Edge.touches(at: Vertex) = startVertex === at || endVertex === at

    private class Path(val old: Edge, val start: Vertex, val uses: List<Coedge>) {
        fun along(use: Coedge) = if (use.startVertex === start) uses else uses.asReversed().map(Coedge::reversed)
    }

    private fun changed(owner: Face, paths: List<Path>): Face = owner.withLoops(
        owner.loops.map { loop ->
            Loop(loop.coedges.flatMap { old -> paths.firstOrNull { it.old === old.edge }?.along(old) ?: listOf(old) })
        },
    )

    private class Border(val edge: Edge, val owner: Face, val fixed: Vertex)
    private class Post(val edge: Edge, val mate: Face, val corner: Vertex, val lift: Vertex, val shorter: Edge) {
        val path = Path(edge, corner, listOf(Coedge(shorter, shorter.startVertex === lift)))
    }

    private class Patch(val edges: List<Edge>, val changes: Map<Face, List<Face>>)

    private inner class Tooth(val face: Face, val original: Cone, val arc: NeutralArc) {
        private val axis = if (original.slope > 0) original.frame.z else -original.frame.z
        private val ends = listOf(arc.edge.startVertex, arc.edge.endVertex)

        private fun border(edge: Edge): Border? {
            val owner = adjacent(edge).singleOrNull { it !== face } ?: return null
            val fixed = ends.singleOrNull { edge.touches(it) } ?: return null
            return Border(edge, owner, fixed)
        }

        fun made(): Body? {
            val others = face.edges.filter { it !== arc.edge }
            val level = others.filter { ((it.curve as Circle).frame.z cross axis).length <= fit.angular }
            val side = others.singleOrNull { it !in level } ?: return null
            val wall = adjacent(side).singleOrNull { it !== face && axial(it) } ?: return null
            return formed(side, wall, level)
        }

        private fun formed(side: Edge, wall: Face, level: List<Edge>): Body? {
            val rails = level.map { border(it) ?: return null }
            val bottom = rails.singleOrNull { isRim(it) } ?: return null
            return Flank(bottom, side, wall).join(rails - bottom)
        }

        private fun axial(wall: Face): Boolean {
            val plane = wall.surface as? Plane ?: return false
            return abs(plane.frame.z dot axis) <= fit.angular
        }

        private fun isRim(border: Border): Boolean {
            val circle = border.edge.curve as Circle
            val plane = border.owner.surface as? Plane ?: return false
            return (plane.frame.z cross axis).length <= fit.angular && original.frame.offAxis(circle.frame.origin) <= fit.linear
        }

        private fun carries(shaft: Face, rim: Edge): Boolean {
            val cylinder = shaft.surface as? Cylinder ?: return false
            val circle = rim.curve as Circle
            return shaft.forward && (cylinder.frame.z cross axis).length <= fit.angular &&
                original.frame.offAxis(cylinder.frame.origin) <= fit.linear && abs(cylinder.radius - circle.radius) <= fit.linear
        }

        private fun crossing(surface: Face, a: Vertex, b: Vertex): Edge? =
            borders.crossing(arc.cone, surface.surface, a, b)?.let { borders.between(it, a, b)?.edge }

        private fun upright(at: Vertex, wall: Face) = body.edgesEnding(at).singleOrNull { edge ->
            val line = edge.curve as? Line
            line != null && (line.direction cross axis).length <= fit.angular && wall in adjacent(edge)
        }

        private fun post(border: Border, wall: Face): Post? {
            val at = border.edge.other(border.fixed)
            val edge = upright(at, wall) ?: return null
            val mate = adjacent(edge).singleOrNull { it !== wall } ?: return null
            val far = edge.other(at)
            return station(at.position, axis, (far.position - at.position) dot axis)?.let { lift ->
                borders.between(edge.curve, lift, far)?.let { Post(edge, mate, at, lift, it.edge) }
            }
        }

        // Restrict the cone equation to the old post or to the chord of the cap in the adjoining plane.
        private fun station(from: Vec3, along: Vec3, length: Double): Vertex? {
            val cone = arc.cone
            val offset = from - cone.frame.origin
            val height = offset dot cone.frame.z
            val rise = along dot cone.frame.z
            val radial = offset - cone.frame.z * height
            val across = along - cone.frame.z * rise
            val radius = cone.radius + cone.slope * height
            val rate = cone.slope * rise
            val a = (across dot across) - rate * rate
            val b = 2 * ((radial dot across) - rate * radius)
            val c = (radial dot radial) - radius * radius
            val at = quadraticRoots(a, b, c).filter { it > fit.linear && it < length - fit.linear && radius + it * rate > fit.linear }
            return at.singleOrNull()?.let { Vertex(from + along * it) }
        }

        private fun capPoint(base: Border, post: Post): Vertex? {
            val radial = post.corner.position - (base.edge.curve as Circle).frame.origin
            val normal = (post.mate.surface as Plane).frame.z
            val direction = (normal cross axis).normalized()
            val into = if ((direction dot radial) > 0) -direction else direction
            return station(post.corner.position, into, 2 * (into dot -radial))
        }

        private fun shaft(base: Border, post: Post): Patch? {
            val trim = crossing(post.mate, base.fixed, post.lift) ?: return null
            val boundary = listOf(trim.from(base.fixed), post.shorter.from(post.lift))
            val together = joined(base, post)
            val arc = if (together != null) emptyList() else listOf(base.edge.from(post.corner))
            val upright = Path(post.edge, post.corner, arc + boundary)
            val skin = changed(post.mate, listOfNotNull(together, upright))
            val cap = together?.let {
                val cleared = Path(base.edge, post.corner, emptyList())
                base.owner to listOf(changed(base.owner, listOf(it, cleared)))
            }
            return Patch(listOf(trim), listOfNotNull(post.mate to listOf(skin), cap).toMap())
        }

        // Two consecutive circular trims now bound the same pair of faces. Remove their old junction.
        private fun joined(base: Border, post: Post): Path? {
            val edge = body.edgesEnding(post.corner).singleOrNull { candidate ->
                candidate.curve is Circle && candidate !== base.edge && adjacent(candidate).let { post.mate in it && base.owner in it }
            } ?: return null
            val span = base.edge.end - base.edge.start
            if (edge.end - edge.start + span >= TWO_PI - fit.angular) return null
            val next = if (edge.startVertex === post.corner) {
                Edge(edge.curve, edge.start - span, edge.end, base.fixed, edge.endVertex)
            } else {
                Edge(edge.curve, edge.start, edge.end + span, edge.startVertex, base.fixed)
            }
            return if (next.endGap <= fit.linear) Path(edge, edge.startVertex, listOf(Coedge(next, true))) else null
        }

        private fun valley(base: Border, post: Post): Patch? {
            val heel = capPoint(base, post) ?: return null
            val foot = post.corner
            val move = heel.position - foot.position
            val line = Edge(Line(foot.position, move.normalized()), 0.0, move.length, foot, heel)
            val low = crossing(base.owner, heel, base.fixed) ?: return null
            val wing = crossing(post.mate, heel, post.lift) ?: return null
            val flatPath = Path(base.edge, foot, listOf(line.from(foot), low.from(heel)))
            val flat = changed(base.owner, listOf(flatPath))
            val path = Path(post.edge, foot, listOf(line.from(foot), wing.from(heel), post.shorter.from(post.lift)))
            val other = changed(post.mate, listOf(path))
            return Patch(listOf(low, wing), mapOf(base.owner to listOf(flat), post.mate to listOf(other)))
        }

        private fun bottom(base: Border, post: Post): Patch? = when {
            carries(post.mate, base.edge) -> shaft(base, post)
            axial(post.mate) -> valley(base, post)
            else -> null
        }

        private fun outside(border: Border, post: Post): Patch? {
            if (post.mate !== border.owner || !carries(post.mate, border.edge)) return null
            val outer = crossing(border.owner, border.fixed, post.lift) ?: return null
            val path = Path(border.edge, post.corner, listOf(outer.from(post.lift)))
            val skin = changed(border.owner, listOf(path, post.path))
            return Patch(listOf(outer), mapOf(border.owner to listOf(skin)))
        }

        private inner class Flank(val base: Border, val side: Edge, val wall: Face) {
            fun join(top: List<Border>): Body? {
                val low = post(base, wall) ?: return null
                val lower = bottom(base, low) ?: return null
                if (top.isEmpty()) return patch(low, null, lower)
                return top.singleOrNull()?.let { joinOutside(low, lower, it) }
            }

            private fun joinOutside(low: Post, lower: Patch, rail: Border): Body? {
                val high = post(rail, wall) ?: return null
                val upper = outside(rail, high) ?: return null
                return patch(low, high, Patch(lower.edges + upper.edges, lower.changes + upper.changes))
            }

            private fun patch(low: Post, high: Post?, ends: Patch): Body? {
                val tip = high?.lift ?: arc.edge.other(base.fixed)
                val next = crossing(wall, tip, low.lift) ?: return null
                val loop = closedLoop(listOf(arc.edge, next) + ends.edges, arc.cone, arc.forward)
                val turned = Face(arc.cone, arc.forward, listOf(loop), face.name, face.origins)
                val sidePath = Path(side, low.corner, listOf(next.from(low.lift)))
                val paths = listOfNotNull(low.path, sidePath, high?.path)
                val flank = changed(wall, paths)
                val changes = ends.changes + mapOf(face to listOf(turned), wall to listOf(flank))
                val result = carriedBody(body, changes, emptyList())
                return result.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
            }
        }
    }
}

// A supplied circular trim in the neutral plane fixes the drafted cone even if the old axis leans.
private class NeutralArc private constructor(val edge: Edge, val cone: Cone, val forward: Boolean) {
    companion object {
        fun of(face: Face, neutral: Frame, angle: Double, fit: Tolerance): NeutralArc? {
            val edge = face.edges.singleOrNull { inPlane(it, neutral, fit) } ?: return null
            val circle = edge.curve as Circle
            val centre = circle.frame.origin - neutral.z * ((circle.frame.origin - neutral.origin) dot neutral.z)
            val axis = Frame.fromZ(centre, neutral.z, circle.frame.x)
            val away = face.normalAt(edge.midpoint) dot (edge.midpoint - centre)
            if (abs(away) <= fit.angular * circle.radius) return null
            val cone = Cone(axis, circle.radius, if (away > 0) -tan(angle) else tan(angle))
            return NeutralArc(edge, cone, away > 0)
        }

        private fun inPlane(edge: Edge, neutral: Frame, fit: Tolerance): Boolean {
            val circle = edge.curve as? Circle ?: return false
            val height = abs((circle.frame.origin - neutral.origin) dot neutral.z)
            val tilt = (circle.frame.z cross neutral.z).length
            return tilt <= fit.angular && height + circle.radius * tilt <= fit.linear
        }
    }
}
