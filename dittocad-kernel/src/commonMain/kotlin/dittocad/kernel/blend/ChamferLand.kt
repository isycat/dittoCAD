package dittocad.kernel.blend

import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.InterruptedRim
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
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
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.sqrt

// When both setback points pass their faces, the chamfer can end on the two walls past them.
internal class ChamferLand(private val body: Body, asked: Tolerance, private val incident: (Edge) -> List<Face> = body::facesOn) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val fit = tolerance.linear

    fun made(edge: Edge, distance: Double, name: String): Body? {
        val line = edge.curve as? Line ?: return null
        val faces = incident(edge)
        val label = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))
        if (body.facesCalled(label).isNotEmpty()) return null
        val made = outcomeOf { valley(faces, edge, line)?.made(distance, label) }.orNull()
        return made?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun valley(faces: List<Face>, edge: Edge, line: Line): Valley? {
        val wall = faces.singleOrNull { it.surface is Plane && strip(it) } ?: return null
        val land = faces.singleOrNull { it.surface is Cylinder && it.forward && strip(it) } ?: return null
        val cylinder = land.surface as Cylinder
        if ((line.direction cross cylinder.frame.z).length > tolerance.angular) return null
        return Valley(edge, wall, land, cylinder)
    }

    private fun strip(face: Face): Boolean {
        val rails = 2
        return face.loops.size == 1 && face.edges.size == rails * 2 && face.edges.count { it.curve is Line } == rails
    }

    private inner class Valley(val ridge: Edge, val wall: Face, val land: Face, val cylinder: Cylinder) {
        val axis = cylinder.frame.z
        val origin = cylinder.frame.origin
        val crest = other(wall, ridge)
        val root = other(land, ridge)
        val back = across(crest, wall)
        val front = across(root, land)
        val c = radial(ridge.midpoint)
        val a = radial(crest.midpoint)
        val d = radial(root.midpoint)

        fun made(distance: Double, label: FaceName): Body? {
            if (distance <= fit || distance >= cylinder.radius * 2) return null
            if (!spanned(distance)) return null
            val x = radial(other(back, crest).midpoint)
            val f = radial(other(front, root).midpoint)
            return carrier(distance).bounded(x, f)?.finish(label)
        }

        private fun spanned(distance: Double): Boolean {
            if (!listOf(back, front).all { it.surface is Plane && strip(it) }) return false
            if (((d - c) dot wall.normalAt(ridge.midpoint)) <= fit || ((a - c) dot c) <= 0.0) return false
            return maxOf((a - c).length, (d - c).length) < distance - fit
        }

        // Every point added stays between the old walls in angle and between the two setbacks along the cut.
        private inner class Chord(val p: Vec3, val q: Vec3) {
            private val normal = (axis cross (p - q)).normalized()
            private val outward = if (((p - c) dot normal) > 0.0) normal else -normal
            private val plane = Plane(Frame.fromZ(origin + p, outward))

            fun bounded(x: Vec3, f: Vec3): Bridge? {
                val u = cross(plane, x, a)?.takeIf { it > 1.0 }?.let { x + (a - x) * it } ?: return null
                val v = cross(plane, d, f)?.takeIf { it > 0.0 && it < 1.0 }?.let { d + (f - d) * it } ?: return null
                if (!boundedByWalls(x, u, v, f)) return null
                val lower = End(ridge.startVertex, u, v, plane)
                val upper = End(ridge.endVertex, u, v, plane)
                return Bridge(plane, lower, upper)
            }

            private fun boundedByWalls(x: Vec3, u: Vec3, v: Vec3, f: Vec3): Boolean {
                if (!between(u) || !between(v) || !ordered(x, u, v, f)) return false
                return ((u - v) dot v) > 0.0 && ((u - x) dot x) > 0.0 && ((f - v) dot v) > 0.0
            }

            private fun between(at: Vec3) = ((p - at) dot (q - at)) < 0.0
        }

        private fun radial(p: Vec3): Vec3 {
            val delta = p - origin
            return delta - axis * (delta dot axis)
        }

        private fun other(face: Face, edge: Edge): Edge = face.edges.singleOrNull { it !== edge && it.curve is Line }?.takeIf {
            ((it.curve as Line).direction cross axis).length <= tolerance.angular
        }.met()

        private fun ordered(x: Vec3, u: Vec3, v: Vec3, f: Vec3): Boolean {
            val turn = (x cross f) dot axis
            return listOf(x, u, v, f).zipWithNext().all { (p, q) ->
                (p dot q) > 0.0 && ((p cross q) dot axis) * turn > 0.0
            }
        }

        private fun carrier(distance: Double): Chord {
            // The specified distance on the cylinder is the chord length.
            val tangent = (axis cross c).normalized()
            val toward = if ((d dot tangent) > 0.0) tangent else -tangent
            val sag = distance * distance / (2 * cylinder.radius)
            val q = c - c.normalized() * sag + toward * sqrt(distance * distance - sag * sag)
            val p = c + (a - c).normalized() * distance
            return Chord(p, q)
        }

        private fun cross(plane: Plane, start: Vec3, end: Vec3): Double? {
            val den = (end - start) dot plane.frame.z
            if (abs(den) <= fit) return null
            return -plane.signedDistance(origin + start) / den
        }

        private fun across(edge: Edge, face: Face) = incident(edge).singleOrNull { it !== face }.met()

        private fun at(face: Face, v: Vertex) = face.edges.singleOrNull {
            it.curve !is Line && (it.startVertex === v || it.endVertex === v)
        }.met()

        private fun opposite(edge: Edge, v: Vertex) = listOf(edge.startVertex, edge.endVertex).singleOrNull { it !== v }.met()

        private fun <T : Any> T?.met(): T = this ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the chamfer does not meet the two walls beyond the corner",
            faces = listOf(wall.name, land.name),
        )

        private inner class End(start: Vertex, u: Vec3, v: Vec3, plane: Plane) {
            private val gap = at(land, start)
            private val side = opposite(gap, start)
            val flat = across(gap, land)
            val cap = across(at(wall, start), wall)
            private val far = at(front, side)
            val other = across(far, front)
            private val cone = (cap.surface as? Cone)?.takeIf { aligned(it) && sameCap() }.met()
            private val left = arc(cap)
            private val right = arc(other)
            private val x = opposite(left, start)
            private val w = opposite(right, side)
            private val f = opposite(far, side)
            val inner = borders.between((gap.curve as? Circle).met(), x, w).met().edge.takeIf {
                it.distanceTo(gap.midpoint) <= fit && it.distanceTo(left.midpoint) <= fit && it.distanceTo(right.midpoint) <= fit
            }.met()
            val tip = onCone(u)
            val heel = onCone(v)
            val extended = trace(back, x, tip)
            val shortened = trace(front, heel, f)
            val cut = borders.between(borders.crossing(plane, cone, tip, heel).met(), tip, heel).met().edge
            val gone = cap.edges + far + right

            private fun aligned(cone: Cone) = cone.frame.offAxis(origin) <= fit &&
                (cone.frame.z cross axis).length <= tolerance.angular && abs(cone.slope) > tolerance.angular

            private fun sameCap() = flat.surface is Plane && cap.forward == other.forward && coincident(cap, other, tolerance)

            private fun arc(face: Face) = face.edges.singleOrNull { it.curve is Circle && flat in incident(it) }.met()

            private fun onCone(point: Vec3): Vertex {
                val rise = (point.length - cone.radius) / cone.slope
                return Vertex(cone.frame.origin + cone.frame.z * rise + point)
            }

            private fun trace(face: Face, p: Vertex, q: Vertex) =
                borders.between(borders.crossing(face.surface, cone, p, q).met(), p, q).met().edge
        }

        private inner class Bridge(val plane: Plane, val low: End, val high: End) {
            val gone = (wall.edges + land.edges + low.gone + high.gone).toSet()
            val first = rail(low.tip, high.tip)
            val second = rail(low.heel, high.heel)

            fun finish(label: FaceName): Body {
                val side = restored(listOf(back), listOf(low.extended, high.extended, first))
                val seed = side.loops.flatMap { it.coedges }.singleOrNull { it.edge === first }.met().reversed()
                val loops = chainedLoops(listOf(seed), listOf(low.cut, high.cut, second)).met()
                val bevel = Face(plane, true, loops, label)
                val changes = mapOf(
                    wall to emptyList(),
                    land to emptyList(),
                    back to listOf(side),
                    front to listOf(restored(listOf(front), listOf(low.shortened, high.shortened, second))),
                    low.flat to listOf(restored(listOf(low.flat), listOf(low.inner))),
                    high.flat to listOf(restored(listOf(high.flat), listOf(high.inner))),
                    low.cap to listOf(merged(low)),
                    high.cap to listOf(merged(high)),
                    low.other to emptyList(),
                    high.other to emptyList(),
                )
                return carriedBody(body, changes, listOf(bevel))
            }

            private fun rail(p: Vertex, q: Vertex): Edge {
                val span = q.position - p.position
                val direction = ridge.endVertex.position - ridge.startVertex.position
                val inside = ((p.position - ridge.startVertex.position) dot direction) > 0.0 &&
                    ((ridge.endVertex.position - q.position) dot direction) > 0.0
                val line = span.takeIf { inside && (it dot direction) > 0.0 && it.length > fit }.met()
                return Edge(Line(p.position, line.normalized()), 0.0, span.length, p, q)
            }

            private fun merged(end: End) = restored(
                listOf(end.cap, end.other),
                listOf(end.extended, end.cut, end.shortened, end.inner),
            )

            private fun restored(faces: List<Face>, added: List<Edge>): Face {
                val main = faces.first()
                val kept = faces.flatMap { it.loops }.flatMap { it.coedges }.filterNot { it.edge in gone }
                val loops = chainedLoops(kept, added).met()
                return Face(main.surface, main.forward, loops, main.name, faces.flatMapTo(linkedSetOf()) { it.origins })
            }
        }
    }
}

/** The chamfer of [picked] over a narrow land, floor or flute beside it that its width runs past; null where none of them is there. */
internal fun acrossLand(body: Body, picked: List<Edge>, section: Section.Flat, name: String, tolerance: Tolerance): Body? {
    if (!section.even) return null
    val edge = picked.singleOrNull() ?: return InterruptedRim.trim(body, picked, section, name, tolerance)
    return ReachedFloor(body, tolerance).made(edge, section.size, name)
        ?: FluteBevel(body, tolerance).cut(edge, section.size, name)
        ?: ChamferLand(body, tolerance).made(edge, section.size, name)
}
