package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * The faces [shifted] carried by [by], their surfaces moved whole and unturned, every other face keeping its surface
 * and meeting them anew: a hole moved across the plate it goes through, or a flat face pulled with the rounds that run
 * into it. A shift made in steps is [onItsWay] at all but the last: a hole on its way across another crosses its rim,
 * and only where it comes to rest is asked for.
 */
internal class ShiftMove(
    private val shifted: Set<FaceName>,
    private val by: Vec3,
    private val tolerance: Tolerance,
    override val onItsWay: Boolean = false,
) : SurfaceMove {
    private val shift = Transform.translation(by)

    private fun carries(face: Face) = face.name in shifted

    // How far the face goes along its own normal at its middle, where the search for its corners starts.
    override fun distanceOf(face: Face): Double = if (carries(face)) face.normalAt(face.edges.first().midpoint) dot by else 0.0

    override fun surfaceOf(face: Face): Surface = if (carries(face)) face.surface.transformed(shift) else face.surface

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = (p + by).takeIf { faces.any(::carries) }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = edge.curve.transformed(shift).takeIf { carries(a) && carries(b) }

    /**
     * A smooth edge between faces the shift leaves as they were stays. One between a carried face and a face that runs
     * on along the shift, as a round and the wall it runs into, is carried: the two still touch along it there.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        val staying = listOf(a, b).filterNot(::carries)
        if (staying.size == 2) return edge.curve
        if (staying.all { it.surface.runsAlong(by, tolerance, edge.midpoint) }) return edge.curve.transformed(shift)
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "moving a face that meets another smoothly is not built yet", listOf(edge.midpoint))
    }
}

/**
 * The faces of [body] a move of [face] by [by] carries whole: the face, and the faces round it that run smoothly into
 * it or into one another and would not lie where they lay once carried too, as the round of a hole in a flat face
 * pulled, and the ball where two such rounds meet at a corner. A face that runs on along the move, as the hole's wall
 * does, stays, and the round still runs smoothly into it. A round that runs on into a face the move would part it
 * from, as one between the face and a slanted wall, would have to be made anew: not built yet.
 */
internal fun carriedWith(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Set<Face> {
    val facesOf = facesOfEdges(body)
    val corners = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
    val around = body.faces.filter { other -> other.edges.any { it.startVertex in corners || it.endVertex in corners } }.toSet()
    // Judged over the body's whole size, so that the same faces are carried however short the move.
    val along = by.normalized() * body.bounds.size.length
    val beside = { carried: Face -> carried.edges.flatMap { edge -> facesOf.getValue(edge).filter { it !== carried }.map { edge to it } } }
    val parted = { edge: Edge, other: Face -> !other.surface.runsAlong(along, tolerance, edge.midpoint) }
    val joins = { carried: Face, edge: Edge, other: Face ->
        other in around && smoothAlong(edge, carried, other, tolerance) && parted(edge, other)
    }
    val carried = generateSequence(setOf(face) to setOf(face)) { (known, fresh) ->
        val joined = fresh.flatMap { from -> beside(from).filter { (edge, other) -> joins(from, edge, other) } }.map { it.second }.toSet()
        (joined - known).takeIf { it.isNotEmpty() }?.let { (known + it) to it }
    }.last().first
    val left = { round: Face -> beside(round).firstOrNull { (edge, other) -> other !in carried && parted(edge, other) } }
    (carried - face).firstNotNullOfOrNull(left)?.let { (edge, other) ->
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a face that runs smoothly into the one moved runs on into one the move would part it from: making it anew is not built yet",
            listOf(edge.midpoint),
            facesOf.getValue(edge).filter { it in carried }.map { it.name } + other.name,
        )
    }
    return carried
}
