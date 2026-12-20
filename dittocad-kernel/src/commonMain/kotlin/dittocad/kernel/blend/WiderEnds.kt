package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.hypot

// A spline at the end of a chamfer can stop short of the contact circles.
internal class WiderEnds(private val body: Body, asked: Tolerance, private val incident: (Vertex) -> List<Edge> = body::edgesEnding) {
    private val tolerance = asked.over(body)

    fun made(edge: Edge, distance: Double, build: (Body) -> Body): Body? = outcomeOf {
        supports(edge, distance)?.let { wider -> local(wider, build(wider)) }
    }.orNull()

    fun valley(edge: Edge, distance: Double, build: (Body) -> Body): Body? = outcomeOf {
        valleySupports(edge, distance)?.let { wider -> local(wider, build(wider)) }
    }.orNull()

    fun valleySupports(edge: Edge, distance: Double): Body? {
        val rim = edge.curve
        if (rim !is Circle || edge.isClosed || distance <= tolerance.linear) return null
        val faces = body.facesOn(edge)
        val cones = faces.size == 2 && faces.all { it.surface is Cone && it.forward }
        if (!cones || !aligned(rim, faces.first().surface as Cone, faces.last())) return null
        val (wall, base) = faces
        return Corner(edge, rim, wall, base, distance).wider()
    }

    private fun local(wider: Body, result: Body): Body? {
        val change = result.descent?.takeIf { it.from === wider.answers } ?: return null
        val added = change.added ?: return null
        val sides = wider.descent?.added ?: return null
        val updates = replacements(change.gone, added) ?: return null
        val bevel = (added - updates.values.toSet()).singleOrNull() ?: return null
        return carried(wider, updates, sides, bevel)
    }

    private fun replacements(gone: Set<Face>, added: Set<Face>): Map<Face, Face>? {
        val fresh = added.associateBy { it.name }
        if (fresh.size != added.size || gone.distinctBy { it.name }.size != gone.size) return null
        return gone.associateWith { fresh[it.name] ?: return null }
    }

    private fun carried(wider: Body, updates: Map<Face, Face>, sides: Set<Face>, bevel: Face): Body? {
        if (body.facesCalled(bevel.name).isNotEmpty()) return null
        val changed = updates.filter { (face, replacement) -> different(face, replacement) }
        if (!changed.keys.containsAll(sides)) return null
        val made = carriedBody(wider, changed.mapValues { listOf(it.value) }, listOf(bevel), passing = true)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun different(face: Face, made: Face): Boolean =
        face.surface !== made.surface || face.forward != made.forward || face.origins != made.origins || face.loops != made.loops

    fun supports(edge: Edge, distance: Double): Body? {
        val rim = edge.curve as? Circle ?: return null
        if (edge.isClosed || distance <= tolerance.linear) return null
        val wall = body.facesOn(edge).singleOrNull { it.surface is Cone } ?: return null
        val base = body.facesOn(edge).singleOrNull { it.surface is Plane || it.surface is Cylinder } ?: return null
        if (!aligned(rim, wall.surface as Cone, base)) return null
        return Corner(edge, rim, wall, base, distance).wider()
    }

    private fun aligned(rim: Circle, wall: Cone, base: Face): Boolean {
        val axis = rim.frame.z
        fun parallel(direction: Vec3) = (axis cross direction).length <= tolerance.angular
        if (!parallel(wall.frame.z) || wall.frame.offAxis(rim.frame.origin) > tolerance.linear) return false
        return when (val surface = base.surface) {
            is Plane -> parallel(surface.frame.z)
            is Cylinder -> parallel(surface.frame.z) && surface.frame.offAxis(rim.frame.origin) <= tolerance.linear
            is Cone -> parallel(surface.frame.z) && surface.frame.offAxis(rim.frame.origin) <= tolerance.linear
            else -> false
        }
    }

    private inner class Corner(val edge: Edge, val rim: Circle, val wall: Face, val base: Face, val distance: Double) {
        private val incidentAt = listOf(edge.startVertex, edge.endVertex).associateWith(incident)

        fun wider(): Body? {
            if (base.surface is Cone && !cutsValley()) return null
            val a = expanded(edge.startVertex) ?: return null
            val b = expanded(edge.endVertex) ?: return null
            return if (a.first === b.first) null else carriedBody(body, mapOf(a, b), emptyList())
        }

        // The chamfer shortens one boundary and extends the other at both ends.
        private fun cutsValley(): Boolean {
            val along = incidentAt.keys.map { at -> continuation(at) ?: return false }
            if (along.first() !== along.last()) return false
            return listOf(wall to base, base to wall).all { (face, other) ->
                val normal = face.normalAt(edge.midpoint)
                val across = other.normalAt(edge.midpoint)
                val direction = normal * (normal dot across) - across
                direction.length > tolerance.angular &&
                    face.locate(edge.midpoint + direction.normalized() * distance, tolerance) == Containment.INSIDE
            }
        }

        private fun continuation(at: Vertex): Face? {
            val arms = incidentAt.getValue(at).filter { it !== edge }
            if (arms.size != 2) return null
            val extended = listOf(wall to base, base to wall).filter { (face, other) ->
                val arm = arms.singleOrNull { face in body.facesOn(it) } ?: return null
                val away = if (arm.startVertex === at) arm.curve.derivative(arm.start) else -arm.curve.derivative(arm.end)
                (away dot other.normalAt(at.position)) > tolerance.angular * away.length
            }
            return extended.singleOrNull()?.first
        }

        private fun flank(arms: List<Edge>): Face? {
            val side = arms.singleOrNull { it !== edge && wall in body.facesOn(it) } ?: return null
            val rest = arms.singleOrNull { it !== edge && base in body.facesOn(it) } ?: return null
            val flank = body.facesOn(side).singleOrNull { it.surface is BSplineSurface } ?: return null
            return if (base.surface is Cone) {
                flank.takeIf { it in body.facesOn(rest) }
            } else {
                val link = arms.singleOrNull { it !== edge && it !== side && it !== rest } ?: return null
                val back = body.facesOn(rest).singleOrNull { it !== base } ?: return null
                flank.takeIf { it !== back && body.facesOn(link).toSet() == setOf(it, back) }
            }
        }

        private fun expanded(at: Vertex): Pair<Face, List<Face>>? {
            val flank = flank(incidentAt.getValue(at)) ?: return null
            val patch = flank.surface as BSplineSurface
            if (patch.weights != null || patch.periodU != null || patch.periodV != null) return null
            val larger = extended(patch, at.position) ?: return null
            return flank to listOf(Face(larger, flank.forward, flank.loops, flank.name, flank.origins))
        }

        private fun extended(patch: BSplineSurface, at: Vec3): BSplineSurface? {
            val uv = patch.parameters(at)
            val (du, dv) = patch.derivatives(uv)
            val across = (at - rim.frame.origin).normalized()
            val axis = rim.frame.z
            val ru = across dot du
            val rv = across dot dv
            val hu = axis dot du
            val hv = axis dot dv
            val det = abs(ru * hv - rv * hu)
            if (det <= tolerance.angular * du.length * dv.length) return null
            // The row lengths of the inverse radial and axial derivative give the reaches of the setback in u and v.
            val r = distance * hypot(rv, hv) / det
            val h = distance * hypot(ru, hu) / det
            if (!r.isFinite() || !h.isFinite()) return null
            val pastU = maxOf(patch.spanU.start - uv.x + r, uv.x + r - patch.spanU.endInclusive) * du.length
            val pastV = maxOf(patch.spanV.start - uv.y + h, uv.y + h - patch.spanV.endInclusive) * dv.length
            return if (maxOf(pastU, pastV) <= tolerance.linear) null else chart(patch, uv.x - r..uv.x + r, uv.y - h..uv.y + h)
        }

        private fun chart(patch: BSplineSurface, u: ClosedFloatingPointRange<Double>, v: ClosedFloatingPointRange<Double>): BSplineSurface {
            val rows = patch.net.map { row ->
                BSplineCurve(patch.degreeV, patch.knotsV, row).extendedTo(v.start).extendedTo(v.endInclusive)
            }
            val cols = rows.first().points.indices.map { j ->
                val col = rows.map { it.points[j] }
                BSplineCurve(patch.degreeU, patch.knotsU, col).extendedTo(u.start).extendedTo(u.endInclusive)
            }
            val net = cols.first().points.indices.map { i -> cols.map { it.points[i] } }
            return BSplineSurface(patch.degreeU, patch.degreeV, cols.first().knots, rows.first().knots, net)
        }
    }
}
