package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.PI
import kotlin.math.abs

internal class BoreRow(
    val body: Body,
    val size: Double,
    val fit: Tolerance,
    private val nearby: (Aabb, Double) -> List<Edge> = body::edgesMeeting,
) {
    fun crossing(picked: Face): Body? = outcomeOf {
        val torus = picked.surface as? Torus ?: return@outcomeOf null
        if (!picked.forward || torus.minor >= size || picked.edges.any { !it.isClosed }) return@outcomeOf null
        val shelf = body.facesBeside(picked).singleOrNull { it.surface is Plane } ?: missed(picked)
        val bore = body.facesBeside(picked).singleOrNull { it.surface is Cylinder && !it.forward } ?: missed(picked)
        val boundary = BoreBoundary(this, shelf, setOf(picked))
        val made = BoreLip(boundary, picked, bore).around()
        val result = carriedBody(body, boundary.closed() + (picked to made), emptyList())
        result.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }.orNull()

    fun grown(round: Round): Body? {
        if (!round.arc.convex || size <= round.radius || round.chain.size < 2) return null
        val picked = body.faceCalled(round.face) ?: return null
        return if (picked.forward && picked.surface is Torus && abs(round.arc.sweep - PI / 2) <= fit.angular) {
            outcomeOf { made(round, picked) }.orNull()
        } else {
            null
        }
    }

    private fun made(round: Round, picked: Face): Body? {
        val shelf = body.facesBeside(picked).singleOrNull { it.surface is Plane } ?: missed(picked)
        val slots = (round.chain + round.face).map { body.faceCalled(it) ?: missed(picked) }.toSet()
        val boundary = BoreBoundary(this, shelf, slots)
        val lips = slots.map { slot ->
            val bore = body.facesBeside(slot).singleOrNull { it.surface is Cylinder && !it.forward } ?: missed(slot)
            BoreLip(boundary, slot, bore)
        }
        val origin = lips.first().plane
        val step = lips.firstNotNullOfOrNull { (it.plane - origin).takeIf { arm -> arm.length > fit.linear } } ?: missed(picked)
        val axis = step.normalized()
        lips.forEach { lip ->
            if (((lip.plane - origin) cross axis).length > fit.linear) missed(lip.slot)
            if (abs(lip.boreRadius - lips.first().boreRadius) > fit.linear || abs(lip.ring.minor - round.radius) > fit.linear) {
                missed(lip.slot)
            }
        }
        val patches = lips.associate { it.slot to it.rolled() }
        val made = carriedBody(body, boundary.closed() + patches, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    fun contacts(point: Vec3, radius: Double, shelf: Face, gone: Set<Edge>): List<Edge> =
        nearby(Aabb(point, point), radius + fit.linear).filter {
            it !in gone && shelf in body.facesOn(it) && it.distanceTo(point) <= radius + fit.linear
        }

    fun missed(face: Face): Nothing =
        fail(FailureKind.INVALID_INPUT, "the bores do not share one row of round lips", faces = listOf(face.name))

    fun beside(face: Face, edge: Edge): Face = body.facesOn(edge).singleOrNull { it !== face } ?: missed(face)

    fun name(face: Face, index: Int): FaceName {
        val name = if (index == 0) face.name else FaceName("${face.name.value}.piece$index")
        return if (index == 0 || body.faceNamed(name) == null) name else missed(face)
    }
}

internal fun Edge.endsAt(point: Vertex): Boolean = startVertex === point || endVertex === point
