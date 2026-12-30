package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.locate
import kotlin.math.sqrt

internal class CarriedRevolvedRing(private val ball: RollingBall, private val blendName: FaceName, private val tolerance: Tolerance) {
    private val edge = ball.edge
    private val path = ball.path
    private val convex = ball.convex
    private val quarter = 0.25
    private val half = 0.5
    private val two = 2.0
    private val circleCheckSamples = 8

    /** Direct topology replacement for a closed coaxial circular edge where both contacts lie inside the adjacent faces. */
    fun build(on: Body): Body? {
        if (!edge.isClosed || path !is Circle) return null
        val cFirst = circleOf(ball.firstContact) ?: return null
        val cSecond = circleOf(ball.secondContact) ?: return null
        val faceA = on.faceCalled(ball.first.name) ?: return null
        val faceB = on.faceCalled(ball.second.name) ?: return null
        val onFirst = closedEdge(cFirst)
        val onSecond = closedEdge(cSecond)
        val inA = faceA.locate(onFirst.midpoint, tolerance) == Containment.INSIDE
        val inB = faceB.locate(onSecond.midpoint, tolerance) == Containment.INSIDE
        return when {
            inA && inB -> revolvedBothInside(on, faceA, faceB, onFirst, onSecond)
            inA -> revolvedOverNarrow(on, faceA, onFirst, faceB, onSecond)
            inB -> revolvedOverNarrow(on, faceB, onSecond, faceA, onFirst)
            else -> null
        }
    }

    private fun closedEdge(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private fun circleOf(curve: Curve): Circle? {
        if (curve is Circle) return curve
        val period = curve.period ?: return null
        val p0 = curve.point(0.0)
        val a = curve.point(period * quarter) - p0
        val b = curve.point(period * half) - p0
        val n = a cross b
        val n2 = n dot n
        if (n2 <= tolerance.linear * tolerance.linear) return null
        val center = p0 + ((b * (a dot a) - a * (b dot b)) cross n) / (two * n2)
        val rVec = p0 - center
        val radius = rVec.length
        if (radius <= tolerance.linear) return null
        val circle = Circle(Frame.fromZ(center, n.normalized(), rVec), radius)
        val ok = (0 until circleCheckSamples).all { i ->
            val p = curve.point(period * i / circleCheckSamples.toDouble())
            circle.point(circle.parameter(p)).distanceTo(p) <= tolerance.linear
        }
        return circle.takeIf { ok }
    }

    private fun orientClosedLoop(face: Face, oldEdge: Edge, newEdge: Edge): Loop? {
        val oldLoop = face.loops.firstOrNull { loop -> loop.coedges.singleOrNull()?.edge === oldEdge } ?: return null
        val oldUse = oldLoop.coedges.single()
        val oldDir = oldEdge.curve.derivative(oldEdge.start) * (if (oldUse.forward) 1.0 else -1.0)
        val newAt = newEdge.curve.parameter(oldEdge.curve.point(oldEdge.start))
        val newDir = newEdge.curve.derivative(newAt)
        return Loop(listOf(Coedge(newEdge, (oldDir dot newDir) >= 0.0)))
    }

    private fun replaceClosedLoop(face: Face, oldEdge: Edge, newLoop: Loop): Face = Face(
        face.surface,
        face.forward,
        face.loops.map { if (it.coedges.singleOrNull()?.edge === oldEdge) newLoop else it },
        face.name,
        face.origins,
    )

    private fun revolvedBand(surface: Surface, rimA: Edge, rimB: Edge): Face {
        val across = { one: Edge, other: Edge -> other.curve.point(other.curve.parameter(one.midpoint)) - one.midpoint }
        val loops = listOf(rimA to rimB, rimB to rimA).map { (rim, opposite) ->
            orientedLoop(listOf(rim), surface, convex, rim, across(rim, opposite))
        }
        return Face(surface, convex, loops, blendName)
    }

    private fun revolvedBothInside(on: Body, faceA: Face, faceB: Face, onFirst: Edge, onSecond: Edge): Body? {
        val loopA = orientClosedLoop(faceA, edge, onFirst) ?: return null
        val loopB = orientClosedLoop(faceB, edge, onSecond) ?: return null
        val newFaceA = replaceClosedLoop(faceA, edge, loopA)
        val newFaceB = replaceClosedLoop(faceB, edge, loopB)
        val blend = revolvedBand(ball.surface, onFirst, onSecond)
        val rebuilt = carriedBody(on, mapOf(faceA to listOf(newFaceA), faceB to listOf(newFaceB)), listOf(blend))
        return rebuilt.takeIf { BodyCheck.wholeSince(it, listOf(on), tolerance) }
    }

    private fun revolvedOverNarrow(on: Body, keptFace: Face, keptContact: Edge, narrowFace: Face, missedContact: Edge): Body? {
        val torus = ball.surface as? Torus ?: return null
        if (narrowFace.loops.size != 2 || narrowFace.loops.any { it.coedges.size != 1 }) return null
        val farEdge = narrowFace.loops.map { it.coedges.single().edge }.singleOrNull { it !== edge } ?: return null
        val capFace = on.facesOn(farEdge).singleOrNull { it !== narrowFace } ?: return null
        val meetEdge = revolvedCapCircle(torus, capFace, farEdge, missedContact)?.let(::closedEdge) ?: return null
        val keptLoop = orientClosedLoop(keptFace, edge, keptContact) ?: return null
        val capLoop = orientClosedLoop(capFace, farEdge, meetEdge) ?: return null
        val newKept = replaceClosedLoop(keptFace, edge, keptLoop)
        val newCap = replaceClosedLoop(capFace, farEdge, capLoop)
        val blend = revolvedBand(torus, keptContact, meetEdge)
        val replaced = mapOf(narrowFace to emptyList(), keptFace to listOf(newKept), capFace to listOf(newCap))
        val rebuilt = carriedBody(on, replaced, listOf(blend))
        return rebuilt.takeIf { BodyCheck.wholeSince(it, listOf(on), tolerance) }
    }

    private fun revolvedCapCircle(torus: Torus, capFace: Face, farEdge: Edge, missedContact: Edge): Circle? =
        when (val capSurf = capFace.surface) {
            is Plane -> planeCapCircle(torus, capSurf, missedContact)
            is Cylinder -> cylinderCapCircle(torus, capFace, capSurf, farEdge, missedContact)
            else -> null
        }

    private fun planeCapCircle(torus: Torus, capSurf: Plane, missedContact: Edge): Circle? {
        val axis = torus.frame.z
        val dz = (capSurf.frame.origin - torus.frame.origin) dot axis
        val radSq = torus.minor * torus.minor - dz * dz
        if ((capSurf.frame.z cross axis).length > tolerance.angular || radSq <= tolerance.linear * tolerance.linear) return null
        val dr = sqrt(radSq)
        val missOffset = missedContact.midpoint - torus.frame.origin
        val rMiss = (missOffset - axis * (missOffset dot axis)).length
        val rMeet = if (rMiss >= torus.major) torus.major + dr else torus.major - dr
        return rMeet.takeIf { it > tolerance.linear }?.let {
            Circle(Frame(torus.frame.origin + axis * dz, torus.frame.x, torus.frame.y), it)
        }
    }

    private fun cylinderCapCircle(torus: Torus, capFace: Face, capSurf: Cylinder, farEdge: Edge, missedContact: Edge): Circle? {
        val axis = torus.frame.z
        val dr = capSurf.radius - torus.major
        val dzSq = torus.minor * torus.minor - dr * dr
        val coaxial = (capSurf.frame.z cross axis).length <= tolerance.angular &&
            capSurf.frame.offAxis(torus.frame.origin) <= tolerance.linear
        if (!coaxial || dzSq <= tolerance.linear * tolerance.linear) return null
        val dz = sqrt(dzSq)
        val zMeet = if (((missedContact.midpoint - torus.frame.origin) dot axis) >= 0.0) dz else -dz
        val farZ = (farEdge.midpoint - torus.frame.origin) dot axis
        val clearsOther = capFace.edges.filter { it !== farEdge }.all { other ->
            val oz = (other.midpoint - torus.frame.origin) dot axis
            (oz - zMeet) * (oz - farZ) > tolerance.linear * tolerance.linear
        }
        return clearsOther.takeIf { it }?.let {
            Circle(Frame(torus.frame.origin + axis * zMeet, torus.frame.x, torus.frame.y), capSurf.radius)
        }
    }
}

internal fun orientedLoop(edges: List<Edge>, surface: Surface, forward: Boolean, test: Edge, inward: Vec3): Loop {
    val loop = Loop(walk(edges.first().startVertex, edges))
    val at = test.midpoint
    val normal = surface.normal(surface.parameters(at)) * (if (forward) 1.0 else -1.0)
    val runs = test.curve.derivative((test.start + test.end) / 2.0)
    val wanted = ((normal cross runs) dot inward) > 0.0
    return if (loop.coedges.first { it.edge === test }.forward == wanted) loop else loop.reversed()
}

/** [this] with each key of [replaced] given over for its faces and [appended] added after, carrying lookups where unmoved. */
internal fun Body.replacingFaces(replaced: Map<Face, List<Face>>, appended: List<Face> = emptyList()): Body =
    if (motion == null) carriedBody(this, replaced, appended) else Body(faces.flatMap { replaced[it] ?: listOf(it) } + appended, motion)
