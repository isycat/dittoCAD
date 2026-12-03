package dittocad.model.evaluation

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import kotlin.math.abs

/**
 * What two parts on one axis are free to do, inferred from how else they touch: a flat face of one lying against a
 * flat face of the other, facing it, square to the axis (a pin's head on a plate) keeps them from sliding, so they
 * turn as a hinge; one along the axis (a key in its slot, a flat on a shaft) keeps them from turning, so they slide.
 */
object AxisInference {
    /**
     * How parts [a] and [b] of [document], placed as it says, their bodies as [bodiesOf] gives them, held on one axis
     * running [axis] in the document, are held: [JointKind.HINGE] where they touch only across the axis,
     * [JointKind.SLIDER] where only along it, else [JointKind.CONCENTRIC], free both ways or held fast by both.
     */
    fun heldOn(document: Document, bodiesOf: (PartId) -> Collection<Volume>, a: PartId, b: PartId, axis: Vec3): JointKind {
        val way = axis.normalized()
        val ones = flatFaces(bodiesOf(a), Joining.placementOf(document, a))
        val others = flatFaces(bodiesOf(b), Joining.placementOf(document, b))
        val touching = ones.flatMap { one -> others.filter { touch(one, it) }.map { one.normal } }
        val across = touching.any { abs(it dot way) >= ALIGNED }
        val along = touching.any { abs(it dot way) <= 1.0 - ALIGNED }
        return when {
            across && !along -> JointKind.HINGE
            along && !across -> JointKind.SLIDER
            else -> JointKind.CONCENTRIC
        }
    }

    /** A flat face placed: a point of its plane, its outward normal, its middle and how far it reaches from it. */
    private class Flat(val origin: Vec3, val normal: Vec3, val middle: Vec3, val extent: Double)

    @OptIn(RawPlacing::class)
    private fun flatFaces(volumes: Collection<Volume>, placed: Transform): List<Flat> = volumes.flatMap { volume ->
        val at = volume.own?.let(placed::after) ?: placed
        volume.solid.faces.mapNotNull { face ->
            val plane = face.surface as? Plane ?: return@mapNotNull null
            val points = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.ifEmpty { return@mapNotNull null }
            val middle = points.reduce { all, next -> all + next } * (1.0 / points.size)
            val normal = at.direction(plane.frame.z * (if (face.forward) 1.0 else -1.0)).normalized()
            Flat(at.point(plane.frame.origin), normal, at.point(middle), points.maxOf { it.distanceTo(middle) })
        }
    }

    /** Whether [one] and [other] lie against each other: facing, in one plane, and overlapping as far as their sizes say. */
    private fun touch(one: Flat, other: Flat): Boolean {
        if ((one.normal dot other.normal) > -ALIGNED) return false
        if (abs((other.middle - one.origin) dot one.normal) > CONTACT) return false
        val apart = other.middle - one.middle
        return (apart - one.normal * (apart dot one.normal)).length < one.extent + other.extent
    }

    // Directions within about a degree of each other are one; faces this near, in millimetres, touch.
    private const val ALIGNED = 0.9998
    private const val CONTACT = 1e-5
}
