package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.tan

/** What a blend sweeps along each edge: a rolling ball's arc, or a flat cut a distance along both faces. */
internal sealed interface Section {
    /** The length every setback and corner point of the blend is proportional to. */
    val size: Double

    /** What the size is called in a message. */
    val noun: String

    /** A ball of [radius] at an edge's start, growing or shrinking linearly to [endRadius] at its end. */
    data class Round(val radius: Double, val endRadius: Double, val corner: BlendCorner?) : Section {
        constructor(radius: Double, endRadius: Double = radius) : this(radius, endRadius, null)

        override val size get() = maxOf(radius, endRadius)

        /** Whether the radius changes along the edge. */
        val varies: Boolean get() = endRadius != radius
        override val noun get() = "radius"
    }

    /**
     * A cut [distance] back along the faces named [along] and [second] back along the other face at an edge; where an
     * edge lies between no face named, along the one whose name sorts first. Which face takes which never follows the order they were picked.
     */
    data class Flat(
        val distance: Double,
        val second: Double = distance,
        val along: Set<FaceName> = emptySet(),
        val corner: BlendCorner = BlendCorner.TOOL_ACCURATE,
    ) : Section {
        override val size get() = maxOf(distance, second)
        override val noun get() = "distance"

        /** Whether both faces are cut back by the same distance. */
        val even: Boolean get() = distance == second

        /** How far back along [face] the cut runs, [other] being the face on the far side of the edge. */
        fun on(face: Face, other: Face): Double = if (takesFirst(face.name, other.name)) distance else second

        /** Whether [face] takes the first distance, where [other] is the face across the edge: the named one, else the one whose name sorts first. */
        fun takesFirst(face: FaceName, other: FaceName): Boolean = when {
            face == other || face in along -> true
            other in along -> false
            else -> face < other
        }

        /** This chamfer with [face] named as the one that takes its first distance, as it does beside [other]: so whatever the blend runs on beside [face]. */
        fun facing(face: Face, other: Face): Flat = Flat(on(face, other), on(other, face), setOf(face.name), corner)
    }
}

/** A blended straight edge between planar faces: the wedge the blend lies in, its contact lines and the surface it sweeps. */
internal class Sweep(val edge: Edge, val forward: Face, val backward: Face, val section: Section, tolerance: Tolerance) {
    val direction: Vec3 = (edge.curve as Line).direction
    private val start = edge.startVertex.position
    private val intoForward = outwardNormal(forward) cross direction
    private val intoBackward = direction cross outwardNormal(backward)

    /** The angle of the wedge the blend lies in. */
    private val wedge = acos((intoForward dot intoBackward).coerceIn(-1.0, 1.0))

    val convex: Boolean = (intoForward dot outwardNormal(backward)) < 0.0

    init {
        if (sin(wedge) <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "the faces at this edge meet flat or fold onto each other, so there is no corner to blend",
                listOf(edge.midpoint),
                listOf(forward.name, backward.name),
            )
        }
    }

    /** How far each contact line lies from the edge, across its face. */
    val setback: Double = when (section) {
        is Section.Round -> section.radius / tan(wedge / 2)
        is Section.Flat -> section.size
    }

    /** How far the contact line with [face] lies from the edge, across that face. */
    fun setbackOn(face: Face): Double = when (section) {
        is Section.Round -> setback
        is Section.Flat -> section.on(face, other(face))
    }

    private val bisector = (intoForward + intoBackward).normalized()

    /** A fillet's cylinder about its ball centre's path, its arc at u = π, or a chamfer's plane through both contact lines. */
    val surface: Surface = when (section) {
        is Section.Round -> Cylinder(Frame.fromZ(start + bisector * (section.radius / sin(wedge / 2)), direction, bisector), section.radius)
        is Section.Flat -> chamferPlane()
    }

    /** The path of a fillet's rolling ball centre. */
    val axis: Line? = (surface as? Cylinder)?.let { Line(it.frame.origin, direction) }

    /** Whether the blend face's outward normal is its surface's natural one: away from the axis of a convex fillet. */
    val surfaceForward: Boolean = section is Section.Flat || convex

    fun into(face: Face): Vec3 = if (face === forward) intoForward else intoBackward

    /** Where the blend touches [face]: the edge moved across the face by the setback. */
    fun contact(face: Face): Line = Line(start + into(face) * setbackOn(face), direction)

    /** Where [p], on the blend's surface, lies across its section: 0 on the contact line with [forward], 1 on the one with [backward]. */
    fun across(p: Vec3): Double = when (val shape = surface) {
        is Cylinder -> {
            val flat = { v: Vec3 -> (v - shape.frame.origin).let { it - direction * (it dot direction) } }
            val from = flat(contact(forward).origin)
            val turn = (from cross flat(contact(backward).origin)).normalized()
            val angle = { v: Vec3 -> flat(v).let { atan2((from cross it) dot turn, from dot it) } }
            angle(p) / angle(contact(backward).origin)
        }
        else -> {
            val from = contact(forward).origin
            val span = contact(backward).origin - from
            ((p - from) dot span) / (span dot span)
        }
    }

    /** The face across the edge from [face]. */
    fun other(face: Face): Face = if (face === forward) backward else forward

    /** The direction along the edge that leads to [end], one of its vertices. */
    fun towards(end: Vertex): Vec3 = if (end === edge.endVertex) direction else -direction

    /** The chamfer's plane, its natural normal outward: towards the removed edge when convex, away from the added one when not. */
    private fun chamferPlane(): Plane {
        val onForward = start + intoForward * setbackOn(forward)
        val across = start + intoBackward * setbackOn(backward) - onForward
        val normal = (direction cross across).normalized()
        val towardsEdge = ((start - onForward) dot normal) > 0.0
        return Plane(Frame.fromZ(onForward, if (towardsEdge == convex) normal else -normal, direction))
    }
}

/** A planar face's outward normal. */
internal fun outwardNormal(face: Face): Vec3 {
    val normal = (face.surface as Plane).frame.z
    return if (face.forward) normal else -normal
}
