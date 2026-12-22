package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.abs

// Every lost rail must be replaced by a single open run against the original opposite rounds.
internal class JoinedRims(private val old: Body, private val made: Body, private val fit: Tolerance) {
    private fun kept(face: Face): Face? = made.faceCalled(face.name)

    fun follows(round: Round, by: Double): Boolean {
        val lost = listOf(round.sides.first, round.sides.second).singleOrNull { side ->
            side.none { made.faceCalled(it) != null || made.faceNamed(it) != null }
        }?.singleOrNull()?.let(old::faceCalled) ?: return false
        if (!round.arc.convex || by >= 0.0 || !middle(round, by)) return false
        return Strip(round, round.radiusMovedBy(by)).follows(lost)
    }

    private fun middle(round: Round, by: Double): Boolean {
        val face = old.faceCalled(round.face) ?: return false
        val now = kept(face) ?: return false
        return face.forward && resized(face, now, round.radiusMovedBy(by)) && movedMiddle(face, now, round, by)
    }

    private fun resized(face: Face, now: Face, size: Double): Boolean {
        val grown = radius(now.surface) ?: return false
        if (abs(grown - size) > fit.linear) return false
        return face.forward == now.forward
    }

    private fun movedMiddle(face: Face, now: Face, round: Round, by: Double): Boolean {
        val rails = round.rails.toList().takeIf { it.size == 2 } ?: return false
        val foot = rails.first().midpoint
        val station = opposite(face.surface, rails.last(), foot) ?: return false
        val a = face.normalAt(foot)
        val b = face.normalAt(station)
        val centre = foot - a * round.radius
        val bisector = a + b
        return when {
            centre.distanceTo(station - b * round.radius) > fit.linear -> false
            bisector.length > fit.angular -> {
                val normal = bisector.normalized()
                val p = centre + normal * round.radius
                face.locate(p, fit) == Containment.INSIDE && inside(now, p + normal * by, normal)
            }
            else -> false
        }
    }

    private fun opposite(surface: Surface, edge: Edge, foot: Vec3): Vec3? {
        val curve = edge.curve
        val along = when (surface) {
            is Cylinder -> curve is Line
            is Torus -> curve is Circle
            else -> false
        }
        return if (along) curve.point(curve.parameter(foot)).takeUnless { edge.distanceTo(it) > fit.linear } else null
    }

    private fun inside(face: Face, point: Vec3, normal: Vec3): Boolean =
        abs(face.surface.signedDistance(point)) <= fit.linear && face.normalAt(point).distanceTo(normal) <= fit.angular &&
            face.locate(point, fit) == Containment.INSIDE

    private fun radius(surface: Surface): Double? = when (surface) {
        is Cylinder -> surface.radius
        is Torus -> surface.minor
        else -> null
    }

    private inner class Strip(private val picked: Round, private val size: Double) {
        private val pending = ArrayDeque<Face>()
        private val caps = ArrayList<Face>()
        private val rolling = LinkedHashSet<Face>()
        private val fixed = LinkedHashSet<Face>()

        fun follows(start: Face): Boolean {
            val seen = LinkedHashSet<Face>()
            pending.add(start)
            while (pending.isNotEmpty()) {
                val face = pending.removeFirst()
                if (seen.add(face) && !surrounded(face)) return false
            }
            if (caps.size != 2 || caps.first() !== caps.last()) return false
            return rolling.isNotEmpty() && fixed.isNotEmpty() && continuous(rolling, fixed, caps.first())
        }

        private fun surrounded(face: Face): Boolean = face.loops.singleOrNull()?.coedges?.all { follow(face, it.edge) } == true

        private fun follow(face: Face, edge: Edge): Boolean {
            val across = old.facesOn(edge).singleOrNull { it !== face } ?: return false
            val remade = kept(across) ?: return pending.add(across)
            return if (smoothAlong(edge, face, across, fit)) {
                rail(across, remade)
            } else {
                across.surface is Cylinder && remade.surface == across.surface && caps.add(remade)
            }
        }

        private fun rail(across: Face, remade: Face): Boolean {
            if (radius(across.surface) == null) return false
            val side = when {
                across.name == picked.face || across.name in picked.chain -> rolling.takeIf { resized(across, remade, size) }
                remade.surface == across.surface && remade.forward == across.forward -> fixed
                else -> null
            } ?: return false
            side.add(remade)
            return true
        }
    }

    private fun continuous(rolling: Set<Face>, fixed: Set<Face>, stop: Face): Boolean {
        val pairs = rolling.flatMap { face ->
            face.edges.mapNotNull { edge ->
                made.facesOn(edge).singleOrNull { it in fixed }?.let { edge to it }
            }
        }
        val seams = pairs.map { it.first }.toSet()
        return pairs.map { it.second }.toSet() == fixed && rolling.all { face -> face.edges.any { it in seams } } &&
            singleRun(seams, stop)
    }

    private fun singleRun(seams: Set<Edge>, stop: Face): Boolean {
        val incident = seams.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
        val ends = incident.filterValues { it.size == 1 }.keys
        if (incident.values.any { it.size > 2 } || ends.size != 2 || ends.any { stop !in made.facesAt.getValue(it) }) return false
        val left = seams.toMutableSet()
        var at = ends.first()
        while (at !== ends.last()) {
            val next = incident.getValue(at).singleOrNull { it in left } ?: return false
            left.remove(next)
            at = if (next.startVertex === at) next.endVertex else next.startVertex
        }
        return left.isEmpty()
    }
}
