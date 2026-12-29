package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

/** A preview starts its edges at the last full result and takes each new surface from the original part. */
class FaceRefit private constructor(
    private val from: Body,
    private val patch: Body,
    private val originals: Map<Face, Face>,
    private val request: Request,
    private val tolerance: Tolerance,
) {
    fun at(value: Double): Body? = tried {
        stillWanted()
        if (value == 0.0) return@tried from
        val move = request.at(value, originals.values, tolerance) ?: return@tried null
        val changes = Resurfacing(patch, move, tolerance).remadeFaces()
        val replaced = originals.entries.associate { (seed, was) -> was to (changes[seed] ?: listOf(seed)) }
            .filter { (was, now) -> now.single() !== was }
        val result = carriedBody(from, replaced, emptyList())
        result.takeIf {
            matches(it, move) && BodyCheck.wholeSince(it, listOf(from), tolerance) && clearForRefit(from, it, tolerance)
        }
    }

    private fun matches(result: Body, move: Following): Boolean {
        val layout = Layout(from, originals.values.toSet())
        return originals.values.all { was ->
            val face = result.facesCalled(was.name).singleOrNull() ?: return false
            move.surfaceOf(was) == face.surface && move.forwardOf(was) == face.forward &&
                layout.keeps(was, face, tolerance)
        } && sharp(result, request.names, tolerance)
    }

    private class Request(val names: Set<FaceName>, val first: Double, val neutral: Frame?) {
        fun at(value: Double, faces: Collection<Face>, tolerance: Tolerance): Following? {
            if (!value.isFinite() || value == 0.0) return null
            val change = if (neutral == null) {
                OffsetMove({ value }, tolerance)
            } else {
                if (value < 0.0 || value >= PI / 2) return null
                DraftMove(names, value, neutral, tolerance)
            }
            val targets = faces.filter { it.name in names }.associate { face ->
                face.name to (change.surfaceOf(face) to change.forwardOf(face))
            }
            return Following(targets, if (neutral == null) value - first else 0.0)
        }

        // A ruled draft needs a new search for the intersection with its neutral plane.
        fun direct(face: Face, tolerance: Tolerance): Boolean {
            val pull = neutral?.z ?: return true
            return when (val surface = face.surface) {
                is Plane, is Sphere -> true
                is Cylinder -> (surface.frame.z cross pull).length <= tolerance.angular ||
                    abs(surface.frame.z dot pull) <= tolerance.angular
                is Cone -> (surface.frame.z cross pull).length <= tolerance.angular
                is Torus -> (surface.frame.z cross pull).length <= tolerance.angular
                else -> false
            }
        }
    }

    private class Following(private val targets: Map<FaceName, Pair<Surface, Boolean>>, private val by: Double) : SurfaceMove {
        override val followOnly: Boolean get() = true

        override fun surfaceOf(face: Face): Surface = targets[face.name]?.first ?: face.surface

        override fun forwardOf(face: Face): Boolean = targets[face.name]?.second ?: face.forward

        override fun distanceOf(face: Face): Double = if (face.name in targets) by else 0.0

        override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
            edge.curve.takeUnless { a.name in targets || b.name in targets }
    }

    companion object {
        fun move(from: Body, made: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): FaceRefit? =
            prepare(from, made, Request(setOf(face), distance, null), tolerance)

        fun draft(
            from: Body,
            made: Body,
            faces: Set<FaceName>,
            angle: Double,
            neutral: Frame,
            tolerance: Tolerance = Tolerance.DEFAULT,
        ): FaceRefit? = prepare(from, made, Request(faces.toSet(), angle, neutral), tolerance)

        private fun prepare(from: Body, made: Body, request: Request, asked: Tolerance): FaceRefit? = tried {
            stillWanted()
            val change = made.descent?.takeIf { it.from === from.answers } ?: return@tried null
            val added = change.added ?: return@tried null
            if (added.size != change.gone.size || request.names.isEmpty()) return@tried null
            val tolerance = asked.over(from)
            val picked = request.names.map { made.facesCalled(it).singleOrNull() ?: return@tried null }
            val local = incident(made, picked)
            if (!local.containsAll(added) || !local.containsAll(picked)) return@tried null
            val originals = local.associateWith { from.facesCalled(it.name).singleOrNull() ?: return@tried null }
            if (!originals.values.toSet().containsAll(change.gone)) return@tried null
            if (!eligible(originals, request, tolerance) || !sharp(from, request.names, tolerance)) return@tried null
            val move = request.at(request.first, originals.values, tolerance) ?: return@tried null
            FaceRefit(from, Body(local.toList()), originals, request, tolerance).takeIf { it.matches(made, move) }
        }

        private fun incident(body: Body, picked: List<Face>): Set<Face> {
            val corners = picked.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            return corners.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }
        }

        private fun eligible(originals: Map<Face, Face>, request: Request, tolerance: Tolerance): Boolean = originals.all { (seed, was) ->
            seed.name !in request.names || (was.surface != seed.surface && request.direct(was, tolerance))
        }

        private fun sharp(body: Body, names: Set<FaceName>, tolerance: Tolerance): Boolean = names.all { name ->
            body.facesCalled(name).single().edges.all { edge ->
                val pair = body.facesOn(edge)
                pair.size == 2 && !smoothAlong(edge, pair.first(), pair.last(), tolerance)
            }
        }
    }
}

// A moved edge must have both of its faces in the patch. Its two uses must still agree on the edge and its corners.
private class Layout(private val body: Body, private val local: Set<Face>) {
    private val edges = Matching<Edge>()
    private val corners = Matching<Vertex>()

    fun keeps(was: Face, now: Face, tolerance: Tolerance): Boolean {
        if (was.origins != now.origins || was.loops.size != now.loops.size) return false
        if (now.surface is Plane && now.boundedArea() <= tolerance.linear * now.bounds.size.length) return false
        return was.loops.indices.all { i ->
            val before = was.loops[i].coedges
            val after = now.loops[i].coedges
            before.size == after.size && before.indices.all { joins(before[it], after[it]) }
        }
    }

    private fun joins(was: Coedge, now: Coedge): Boolean {
        if (was.edge !== now.edge && !local.containsAll(body.facesOn(was.edge))) return false
        if (was.startVertex !== now.startVertex && !local.containsAll(body.facesAt.getValue(was.startVertex))) return false
        return !turnedBack(was, now) && edges.match(was.edge, now.edge) &&
            corners.match(was.startVertex, now.startVertex) && corners.match(was.endVertex, now.endVertex)
    }

    private fun turnedBack(was: Coedge, now: Coedge): Boolean =
        was.edge.curve is Line && now.edge.curve is Line && (direction(was) dot direction(now)) <= 0.0

    private fun direction(use: Coedge): Vec3 = use.endVertex.position - use.startVertex.position

    private class Matching<T : Any> {
        private val before = LinkedHashMap<T, T>()
        private val after = LinkedHashMap<T, T>()

        fun match(was: T, now: T): Boolean = before.getOrPut(now) { was } === was && after.getOrPut(was) { now } === now
    }
}
