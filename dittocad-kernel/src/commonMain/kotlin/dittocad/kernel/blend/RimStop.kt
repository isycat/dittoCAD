package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

// One oblique end of a round, stopped in the normal sections at its two tangencies.
internal class RimStop(private val body: Body, asked: Tolerance, private val incident: (Vertex) -> List<Edge> = body::edgesEnding) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val fit = tolerance.linear

    fun made(edge: Edge, distance: Double, name: String): Body? {
        if (edge.isClosed || distance <= fit) return null
        if (edge.curve !is BSplineCurve && edge.curve !is Ellipse) return null
        val faces = body.facesOn(edge)
        val wall = faces.singleOrNull { it.surface is Cylinder && !it.forward } ?: return null
        val flat = faces.singleOrNull { it.surface is Plane } ?: return null
        val made = outcomeOf { Corner(edge, wall, flat).made(distance, name) }.orNull()
        return made?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private inner class Corner(val edge: Edge, val wall: Face, val flat: Face) {
        private val plane = flat.surface as Plane
        private val cylinder = wall.surface as Cylinder
        private val axis = cylinder.frame.z
        private val alignment = plane.frame.z dot axis

        fun made(distance: Double, name: String): Body? {
            if (!ordered(distance)) return null
            val ellipse = intersection(plane) ?: return null
            val band = along(ellipse, distance, name) ?: return null
            return Cut(band, ellipse).bodyWithCut()
        }

        private fun along(ellipse: Ellipse, distance: Double, name: String): ChamferBand? {
            val use = borders.between(ellipse, edge.startVertex, edge.endVertex) ?: return null
            if (use.edge.distanceTo(edge.midpoint) > fit) return null
            val uses = body.usesOf[edge].orEmpty().map { (face, old) -> face to Coedge(use.edge, old.forward == use.forward) }
            return ChamferBand(use.edge, uses, distance, name, use.edge.start..use.edge.end).takeIf {
                it.convex && body.facesCalled(it.faceName).isEmpty()
            }
        }

        private fun intersection(section: Plane) =
            (intersect(section, cylinder, tolerance) as? SurfaceIntersection.Curves)?.curves?.singleOrNull() as? Ellipse

        // A circumferential shift on the cylinder has sine at most k and derivative at most k / sqrt(1 - k²).
        private fun ordered(distance: Double): Boolean {
            if (abs(alignment) <= tolerance.angular) return false
            val k = distance * (plane.frame.z cross axis).length / (abs(alignment) * cylinder.radius)
            return k * k < 1.0 - k * k
        }

        private fun <T : Any> T?.met(): T = this ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the end of the chamfer does not meet the round",
            faces = listOf(flat.name, wall.name),
        )

        private fun line(a: Vertex, b: Vertex): Edge {
            val step = (b.position - a.position).takeIf { it.length > fit }.met()
            return Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b)
        }

        private fun restored(face: Face, gone: Set<Edge>, fresh: List<Edge>): Face {
            val kept = face.loops.flatMap { it.coedges }.filterNot { it.edge in gone }
            return face.withLoops(chainedLoops(kept, fresh).met())
        }

        private fun reverse(face: Face, edge: Edge) = face.loops.flatMap { it.coedges }.singleOrNull { it.edge === edge }.met().reversed()

        private inner class Cut(val band: ChamferBand, val ellipse: Ellipse) {
            private val path = band.edge
            private val onFlat = contact(flat)
            private val onWall = contact(wall)
            private val start = End(path.startVertex, path.start, onFlat.startVertex, onWall.startVertex)
            private val end = End(path.endVertex, path.end, onFlat.endVertex, onWall.endVertex)

            private fun contact(face: Face): Edge {
                val curve = band.contactOn(face)
                return Edge(curve, path.start, path.end, Vertex(curve.point(path.start)), Vertex(curve.point(path.end)))
            }

            fun bodyWithCut(): Body? {
                if (start.angle >= end.angle || start.across === end.across) return null
                val flatCut = restored(flat, setOf(edge), listOf(onFlat, start.side, end.side))
                val wallCut = restored(wall, setOf(edge, start.seam, end.seam), listOf(onWall) + start.kept + end.kept)
                val loop = chainedLoops(listOf(reverse(flatCut, onFlat)), listOf(onWall, start.join, end.join)).met()
                val bevel = Face(band.surface, band.forward, loop, band.faceName)
                val changes = mapOf(flat to listOf(flatCut), wall to listOf(wallCut)) + start.changes() + end.changes()
                val additions = listOf(bevel, start.lid(bevel, "start"), end.lid(bevel, "end"))
                if (additions.any { body.facesCalled(it.name).isNotEmpty() }) return null
                return carriedBody(body, changes, additions)
            }

            private inner class End(val at: Vertex, t: Double, q: Vertex, p: Vertex) {
                val seam = incident(at).singleOrNull { it !== edge && wall in body.facesOn(it) && it.curve is Line }.met()
                val across = body.facesOn(seam).singleOrNull { it !== wall && it.surface is Plane }?.takeIf {
                    (it.normalAt(at.position) - wall.normalAt(at.position)).length <= smoothWithin(band.distance, tolerance)
                }.met()
                private val split = seam.distanceTo(p.position) <= fit
                val angle = projectedAngle(p).takeIf { split || (it > path.start && it < path.end) }.met()
                private val tangent = ellipse.derivative(t).normalized()
                private val inward = if (at === path.startVertex) tangent else -tangent
                private val stop = Plane(Frame.fromZ(at.position, inward))
                val side = line(at, q)
                val join = line(q, p)
                private val arc = if (split) line(at, p) else trace(at, p)
                private val far = if (at === seam.startVertex) seam.endVertex else seam.startVertex
                val kept = if (split) listOf(line(p, far)) else listOf(seam, arc)

                private fun projectedAngle(point: Vertex): Double {
                    val foot = point.position - axis * (plane.signedDistance(point.position) / alignment)
                    return wrapped(ellipse.parameter(foot), (path.start + path.end) / 2 - PI, 2 * PI)
                }

                private fun trace(a: Vertex, b: Vertex): Edge {
                    val curve = intersection(stop).met()
                    return borders.between(curve, a, b).met().edge
                }

                fun changes() = if (split) mapOf(across to listOf(restored(across, setOf(seam), kept + arc))) else emptyMap()

                fun lid(bevel: Face, suffix: String): Face {
                    val loop = chainedLoops(listOf(reverse(bevel, join)), listOf(side, arc)).met()
                    return Face(stop, true, loop, FaceName("${band.faceName.value}.$suffix"))
                }
            }
        }
    }
}
