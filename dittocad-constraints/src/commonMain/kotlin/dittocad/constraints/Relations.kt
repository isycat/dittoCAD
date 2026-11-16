package dittocad.constraints

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.numbers.Notation
import kotlin.jvm.JvmInline

/** A part that can be placed: a body with a rigid placement of its own. */
@JvmInline
value class PartId(val value: String) {
    override fun toString(): String = value
}

/** Geometry on a part, in the part's own coordinates, that relations act on. */
sealed interface Reference {
    val part: PartId

    data class Point(override val part: PartId, val position: Vec3) : Reference {
        fun placed(placement: Transform) = copy(position = placement.point(position))
    }

    /** A line: a cylinder's axis, a straight edge. */
    data class Axis(override val part: PartId, val origin: Vec3, val direction: Vec3) : Reference {
        fun placed(placement: Transform) = copy(origin = placement.point(origin), direction = placement.direction(direction))
    }

    /** A planar face, its normal pointing out of the part. */
    data class PlaneFace(override val part: PartId, val origin: Vec3, val normal: Vec3) : Reference {
        fun placed(placement: Transform) = copy(origin = placement.point(origin), normal = placement.direction(normal))
    }

    companion object {
        /**
         * The reference a selected face offers: a planar face its plane, a cylindrical face its axis, a spherical face its
         * centre; a pipe, swept round a curved path, a chamfer on a curved edge and a set-back corner offer none.
         */
        fun of(part: PartId, face: Face): Reference? {
            val sample = face.edges.first().midpoint
            return when (val surface = face.surface) {
                is Plane -> PlaneFace(part, surface.frame.origin, face.normalAt(sample))
                is Cylinder -> Axis(part, surface.frame.origin, surface.frame.z)
                is Sphere -> Point(part, surface.frame.origin)
                is Torus -> Axis(part, surface.frame.origin, surface.frame.z)
                is Cone -> Axis(part, surface.frame.origin, surface.frame.z)
                is Pipe, is Ruled, is SetbackPatch, is BSplineSurface, is OffsetSurface -> null
            }
        }
    }
}

/** A relationship between parts. Each removes degrees of freedom by a known count when independent of the others. */
sealed interface Relation {
    val label: String
    val references: List<Reference>

    /** Two planar faces against each other, normals opposed, [offset] apart. */
    data class Mate(val a: Reference.PlaneFace, val b: Reference.PlaneFace, val offset: Double = 0.0) : Relation {
        override val label get() = "mate ${a.part} to ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** Two axes on one line. */
    data class Concentric(val a: Reference.Axis, val b: Reference.Axis) : Relation {
        override val label get() = "concentric ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    data class Parallel(val a: Reference.Axis, val b: Reference.Axis) : Relation {
        override val label get() = "parallel ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** Two points held at one place, free to turn about it: a ball in its socket. */
    data class Coincident(val a: Reference.Point, val b: Reference.Point) : Relation {
        override val label get() = "coincident ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    data class Distance(val a: Reference.Point, val b: Reference.Point, val distance: Double) : Relation {
        override val label get() = "distance ${Notation.DEFAULT.length(distance)} between ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** The round face about axis [b], of [radius], resting on flat face [a]: its axis along the face, [radius] out from it. */
    data class Tangent(val a: Reference.PlaneFace, val b: Reference.Axis, val radius: Double) : Relation {
        override val label get() = "tangent ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** Two parts held as one, part [b] where [relative] puts it from part [a]'s own coordinates. */
    data class Fixed(val a: Reference.Point, val b: Reference.Point, val relative: Transform) : Relation {
        override val label get() = "fixed ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** Point [b] at [distance] from the plane of [a], along its normal: a slider held at a stop. */
    data class Offset(val a: Reference.PlaneFace, val b: Reference.Point, val distance: Double) : Relation {
        override val label get() = "offset ${Notation.DEFAULT.length(distance)} between ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }

    /** The angle between two axes, in radians. */
    data class Angle(val a: Reference.Axis, val b: Reference.Axis, val angle: Double) : Relation {
        override val label get() = "angle between ${a.part} and ${b.part}"
        override val references get() = listOf(a, b)
    }
}

/** A limit on how far point [b] lies from the plane of [a], along its normal, while parts move, as a slider's stops. */
data class LinearLimit(val a: Reference.PlaneFace, val b: Reference.Point, val minimum: Double, val maximum: Double)

/** A limit on the angle between two axes while parts move, as a hinge's stops. */
data class AngleLimit(val a: Reference.Axis, val b: Reference.Axis, val minimum: Double, val maximum: Double, val about: Vec3)
