package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.canFollow
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.runsOn
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

interface DragRefit {
    fun at(value: Double): Body?

    fun agrees(value: Double, expected: Body): Boolean
}

/** Compare one more full edit with the refit before showing previews. Shared faces cancel. */
internal fun DragRefit.proves(value: Double, expected: Body, patch: Body, tolerance: Tolerance): Boolean = tried {
    val preview = at(value) ?: return@tried false
    if (preview.faces.size != expected.faces.size) return@tried false
    val changed = preview.facesSince(expected)
    MoveWork.surfacesRead += changed.size
    val area = changed.sumOf { face ->
        val other = expected.facesCalled(face.name).singleOrNull() ?: return@tried false
        if (preview.facesCalled(face.name).size != 1 || face.loops.size != other.loops.size) return@tried false
        val measured = face.boundedArea()
        val difference = abs(measured - other.boundedArea())
        if (!(difference <= tolerance.linear * face.bounds.size.length)) return@tried false
        measured
    }
    abs(MassProperties.taken(expected, preview, patch.bounds)) <= tolerance.linear * area
} == true

/** A preview starts its edges at the last full result and takes each new surface from the original part. */
class FaceRefit private constructor(
    private val from: Body,
    private val full: Body,
    private val patch: Patch,
    private val picked: List<Face>,
    private val request: Request,
    private val tolerance: Tolerance,
) : DragRefit {
    private class Patch(val local: Set<Face>, val reversible: Boolean) {
        val body = Body(local.toList())
    }

    override fun at(value: Double): Body? = tried {
        stillWanted()
        if (value == 0.0) return@tried from
        if (value == request.first) return@tried full
        if ((value < 0.0) != (request.first < 0.0)) return@tried null
        if (!patch.reversible && request.returns(value)) return@tried null
        val move = request.at(value, picked, tolerance) ?: return@tried null
        val changes = Resurfacing(patch.body, move, tolerance).remadeFaces()
        val result = carriedBody(full, changes, emptyList())
        result.takeIf {
            matches(it, move) && BodyCheck.newFindings(it, listOf(full), tolerance).isEmpty() &&
                clearForRefit(full, it, request.names, tolerance)
        }
    }

    override fun agrees(value: Double, expected: Body): Boolean =
        value != 0.0 && value != request.first && proves(value, expected, patch.body, tolerance)

    private fun matches(result: Body, move: Following): Boolean {
        val layout = Layout(full, patch.local)
        return patch.local.all { was ->
            val face = result.facesCalled(was.name).singleOrNull() ?: return false
            move.forwardOf(was) == face.forward && layout.keeps(was, face, tolerance)
        } && sharp(result, request.names, tolerance)
    }

    private class Request(val names: Set<FaceName>, val first: Double, val neutral: Frame?, val shift: Vec3? = null) {
        fun returns(value: Double): Boolean = if (first > 0) value < first else value > first

        fun at(value: Double, faces: Collection<Face>, tolerance: Tolerance): Following? {
            if (!value.isFinite() || value == 0.0) return null
            if (shift != null) {
                val face = faces.single()
                val surface = face.surface.transformed(Transform.translation(shift * value))
                return Following(mapOf(face.name to (surface to face.forward)), value - first)
            }
            val change = if (neutral == null) {
                OffsetMove({ value }, tolerance)
            } else {
                if (value < 0.0 || value >= PI / 2) return null
                DraftMove(names, value, neutral, tolerance)
            }
            val targets = faces.associate { face ->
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
        // A cut can place the frame elsewhere on the same oriented plane.
        fun places(original: Face, full: Face, tolerance: Tolerance): Boolean {
            val target = surfaceOf(original)
            val actual = full.surface
            if (target == actual) return forwardOf(original) == full.forward
            if (actual is OffsetSurface && target is OffsetSurface) {
                return actual.distance == target.distance && actual.base.runsOn(target.base) && forwardOf(original) == full.forward
            }
            return sameSide(Face(target, forwardOf(original), full.loops, full.name), full, tolerance)
        }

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

        /** A flat face moved by its location keeps the translated plane frame of [Shells.shiftFace]. */
        fun shift(from: Body, made: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): FaceRefit? {
            val picked = from.facesCalled(face).singleOrNull() ?: return null
            val plane = picked.surface as? Plane ?: return null
            val normal = picked.normalAt(plane.frame.origin)
            return prepare(from, made, Request(setOf(face), distance, null, normal), tolerance)
        }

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
            if (request.names.isEmpty()) return@tried null
            val tolerance = asked.over(from)
            val picked = request.names.map { from.facesCalled(it).singleOrNull() ?: return@tried null }
            if (!picked.all { request.direct(it, tolerance) }) return@tried null
            val move = request.at(request.first, picked, tolerance) ?: return@tried null
            val placed = picked.map { original ->
                val now = made.facesCalled(original.name).singleOrNull() ?: return@tried null
                if (now.surface == original.surface || !move.places(original, now, tolerance)) return@tried null
                now
            }
            if (!sharp(made, request.names, tolerance)) return@tried null
            val local = incident(made, placed) ?: return@tried null
            val changed = made.facesSince(from)
            MoveWork.surfacesRead += changed.size
            if (request.neutral != null && changed.any { it.name !in request.names && !from.keepsSurface(it) }) return@tried null
            val reversible = made.faces.size == from.faces.size && changed.all {
                from.facesCalled(it.name).size == made.facesCalled(it.name).size
            }
            FaceRefit(from, made, Patch(local, reversible), picked, request, tolerance)
        }

        private fun Body.keepsSurface(face: Face): Boolean = face.origins.any { name ->
            facesAnswering(name).any { it.surface == face.surface && it.forward == face.forward }
        }

        private fun sameSide(was: Face, now: Face, tolerance: Tolerance): Boolean {
            if (was.surface == now.surface) return was.forward == now.forward
            if (!coincident(was, now, tolerance)) return false
            val point = now.edges.firstOrNull()?.startVertex?.position ?: return false
            return (was.normalAt(point) dot now.normalAt(point)) > 0.0
        }

        private fun incident(body: Body, picked: List<Face>): Set<Face>? {
            val corners = picked.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            val local = corners.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }
            if (!local.containsAll(picked)) return null
            // Proving a curved support with more loops than moved corners integrates unrelated boundaries.
            return local.takeUnless { faces -> faces.any { it.surface !is Plane && it.loops.size > corners.size } }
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
internal class Layout(private val body: Body, private val local: Set<Face>) {
    private val edges = Matching<Edge>()
    private val corners = Matching<Vertex>()

    fun keeps(was: Face, now: Face, tolerance: Tolerance): Boolean {
        if (was.origins != now.origins || was.loops.size != now.loops.size) return false
        if (now.surface is Plane && now.boundedArea() <= tolerance.linear * now.bounds.size.length) return false
        return was.loops.indices.all { i ->
            val before = was.loops[i].coedges
            val after = now.loops[i].coedges
            before.size == after.size && before.indices.all { j ->
                joins(before[j], after[j]) && (before[j].edge === after[j].edge || now.canFollow(after[j]))
            }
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
