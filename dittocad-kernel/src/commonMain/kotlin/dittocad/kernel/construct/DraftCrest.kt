package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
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
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// When a drafted tip passes a whole flank, its plane cuts the next wall beneath the old cap.
internal class DraftCrest(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val borders by lazy { RoundBorders(fit) }

    fun drafted(strip: Face, angle: Double, neutral: Frame): Body? {
        val surface = strip.surface as? Cylinder ?: return null
        if (!strip.forward) return null
        val edges = strip.loops.singleOrNull()?.coedges?.map { it.edge } ?: return null
        val posts = edges.filter { it.curve is Line }
        val rims = edges.filter { it.curve is Circle }
        if (posts.size != 2 || rims.size != 2 || posts.size + rims.size != edges.size) return null
        return outcomeOf {
            val move = DraftMove(setOf(strip.name), angle, neutral, fit)
            val target = move.surfaceOf(strip) as? Plane ?: return@outcomeOf null
            Tooth(strip, surface, target).drafted(posts, rims, neutral)
        }.orNull()
    }

    private fun Edge.touches(v: Vertex) = startVertex === v || endVertex === v

    private fun Edge.other(v: Vertex) = if (v === startVertex) endVertex else startVertex

    private fun Edge.from(v: Vertex) = Coedge(this, v === startVertex)

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private fun Face.replacing(edge: Edge, start: Vertex, path: List<Coedge>) = withLoops(
        loops.map { loop ->
            Loop(
                loop.coedges.flatMap { old ->
                    when {
                        old.edge !== edge -> listOf(old)
                        old.startVertex === start -> path
                        else -> path.asReversed().map(Coedge::reversed)
                    }
                },
            )
        },
    )

    private class Flank(val edge: Edge, val owner: Face)
    private class End(
        val corner: Vertex,
        val low: Vertex,
        val step: Edge,
        val floor: Edge,
        val trim: Edge,
        val changes: Map<Face, List<Face>>,
    )

    private inner class Tooth(val strip: Face, val surface: Cylinder, val target: Plane) {
        private val axis = surface.frame.z

        private fun axial(face: Face) = (face.surface as? Plane)?.let { abs(it.frame.z dot axis) <= fit.angular } == true

        private fun post(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

        fun drafted(posts: List<Edge>, rims: List<Edge>, neutral: Frame): Body? {
            val sides = posts.map { edge ->
                val owner = adjacent(edge).singleOrNull { it !== strip && axial(it) } ?: return null
                Flank(edge, owner)
            }
            val hinge = sides.singleOrNull { it.owner.surface.coincidesWith(Plane(neutral), fit, it.edge.midpoint) } ?: return null
            val side = sides.single { it !== hinge }
            return if (abs(target.signedDistance(hinge.edge.midpoint)) <= fit.linear) draft(side, hinge, rims) else null
        }

        private fun draft(side: Flank, hinge: Flank, rims: List<Edge>): Body? {
            val edges = side.owner.loops.singleOrNull()?.coedges ?: return null
            val corner = edges.singleOrNull { it.edge !== side.edge && post(it.edge) }?.edge ?: return null
            val next = adjacent(corner).singleOrNull { it !== side.owner && axial(it) } ?: return null
            val only = edges.size == rims.size + 2
            val outside = target.signedDistance(side.edge.midpoint) > fit.linear && target.signedDistance(corner.midpoint) > fit.linear
            return if (only && outside) Extension(side, Flank(corner, next)).joined(hinge, rims) else null
        }

        private inner class Extension(val side: Flank, val next: Flank) {
            fun joined(hinge: Flank, rims: List<Edge>): Body? {
                val ends = rims.map { rim -> end(rim, hinge.edge) ?: return null }
                val a = ends.first()
                val b = ends.last()
                val back = line(a.low, b.low)
                val path = listOf(a.step.from(a.corner), back.from(a.low), b.step.from(b.low))
                val flank = next.owner.replacing(next.edge, a.corner, path)
                val boundary = listOf(hinge.edge, back, a.trim, b.trim, a.floor, b.floor)
                val outline = closedLoop(boundary, target, true)
                val turned = Face(target, true, listOf(outline), strip.name, strip.origins)
                val change = mapOf(side.owner to emptyList(), strip to listOf(turned), next.owner to listOf(flank))
                val made = carriedBody(body, change + a.changes + b.changes, emptyList())
                return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
            }

            private fun end(rim: Edge, hinge: Edge): End? {
                val fixed = listOf(rim.startVertex, rim.endVertex).singleOrNull { hinge.touches(it) } ?: return null
                val bevel = adjacent(rim).singleOrNull { it !== strip && it.forward && it.surface is Cone } ?: return null
                val seam = bevel.edges.singleOrNull { it !== rim && it.touches(rim.other(fixed)) } ?: return null
                val corner = seam.other(rim.other(fixed))
                val cap = bevel.edges.singleOrNull { it !== seam && it.touches(corner) } ?: return null
                if (!next.edge.touches(corner) || side.owner !in adjacent(seam)) return null
                return Bevel(bevel, cap, fixed, corner).trim(rim, seam)
            }

            private inner class Bevel(val owner: Face, val arc: Edge, val fixed: Vertex, val corner: Vertex) {
                fun trim(rim: Edge, seam: Edge): End? {
                    val circle = arc.curve as? Circle ?: return null
                    val cap = adjacent(arc).singleOrNull { it !== owner && it.surface is Plane } ?: return null
                    val cone = owner.surface as Cone
                    if (!aligned(cone, circle, cap) || arc.end - arc.start >= PI) return null
                    val low = lowered(circle.frame.origin) ?: return null
                    return meet(circle, low)?.let { changed(rim, seam, cap, low, it) }
                }

                private fun aligned(cone: Cone, circle: Circle, cap: Face): Boolean {
                    val normal = (cap.surface as Plane).frame.z
                    val coaxial = (axis cross cone.frame.z).length <= fit.angular && cone.frame.offAxis(circle.frame.origin) <= fit.linear
                    val base = (axis cross normal).length <= fit.angular && surface.frame.offAxis(circle.frame.origin) <= fit.linear
                    return coaxial && base && owner.loops.size == 1
                }

                private fun lowered(origin: Vec3): Vertex? {
                    val normal = (next.owner.surface as Plane).frame.z
                    val direction = (axis cross normal).normalized()
                    val rate = direction dot target.frame.z
                    if (abs(rate) <= fit.angular) return null
                    val dest = corner.position - direction * (target.signedDistance(corner.position) / rate)
                    return if (dest.distanceTo(origin) < corner.position.distanceTo(origin) - fit.linear) Vertex(dest) else null
                }

                private fun meet(circle: Circle, low: Vertex): Vertex? {
                    val origin = circle.frame.origin
                    val horizontal = fixed.position - low.position
                    val run = horizontal - axis * (axis dot horizontal)
                    val direction = run.normalized()
                    val start = low.position - origin
                    val delta = (circle.radius - start.length) * (circle.radius + start.length)
                    val along = start dot direction
                    if (delta <= 0.0 || along <= fit.linear) return null
                    val travel = delta / (along + sqrt(along * along + delta))
                    val heel = Vertex(low.position + direction * travel)
                    return heel.takeIf { travel < run.length - fit.linear && arc.distanceTo(it.position) <= fit.linear }
                }

                private fun intersection(heel: Vertex): Edge? {
                    val curve = borders.crossing(target, owner.surface, fixed, heel) ?: return null
                    return borders.between(curve, fixed, heel)?.edge
                }

                private fun changed(rim: Edge, seam: Edge, cap: Face, low: Vertex, heel: Vertex): End? {
                    val kept = borders.between(arc.curve, heel, arc.other(corner))?.edge ?: return null
                    val trim = intersection(heel) ?: return null
                    return owner.edges.singleOrNull { it !== arc && it !== rim && it !== seam }?.let { edge ->
                        val outline = closedLoop(listOf(kept, trim, edge), owner.surface, owner.forward)
                        val cone = owner.withLoops(listOf(outline))
                        val step = line(corner, low)
                        val floor = line(low, heel)
                        val flat = cap.replacing(arc, corner, listOf(step.from(corner), floor.from(low), kept.from(heel)))
                        End(corner, low, step, floor, trim, mapOf(cap to listOf(flat), owner to listOf(cone)))
                    }
                }
            }
        }
    }
}
