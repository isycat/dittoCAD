package dittocad.model.evaluation

import dittocad.kernel.construct.Prisms
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FrozenLoop
import dittocad.model.document.ProfileDefinition
import kotlin.math.abs

/**
 * Where this outline lies: the frame its loops are drawn in, and the middle of the box round them, which a notch or a
 * hole in it does not pull aside; null where it has no points. Where an extrusion of it is placed, for its handles and
 * for the links holding its sizes alike.
 */
fun ProfileDefinition.Frozen.placement(): Pair<Frame, Vec3>? {
    val (o, x, n) = listOf(origin, this.x, normal).map { Vec3(it[0], it[1], it[2]) }
    val frame = Frame(o, x, n cross x)
    val points = regions.flatten().flatMap { loop ->
        when (loop) {
            is FrozenLoop.Round -> listOf(-1.0, 1.0).flatMap { side ->
                listOf(Vec2(loop.centre[0] + side * loop.radius, loop.centre[1]), Vec2(loop.centre[0], loop.centre[1] + side * loop.radius))
            }
            is FrozenLoop.Path -> (listOf(loop.start) + loop.segments.map { it.to }).map { Vec2(it[0], it[1]) }
        }
    }
    if (points.isEmpty()) return null
    val middle = Vec2((points.minOf { it.x } + points.maxOf { it.x }) * HALF, (points.minOf { it.y } + points.maxOf { it.y }) * HALF)
    return frame to lifted(frame, middle)
}

/** The outline an extrusion of the face [link] finds among [bodies] sweeps, as [faceOutline] finds it; null while it is not there. */
internal fun sweptOutlineOf(link: FaceLink, bodies: Map<BodyId, Body>): ProfileDefinition.Frozen? =
    link.faces(bodies).map { Prisms.outline(it).orNull() ?: return null }.takeIf { it.isNotEmpty() }?.let(::frozen)

/** Whether what is drawn in [a] and in [b] lies in one plane, whichever way each faces. */
fun inOnePlane(a: Frame, b: Frame): Boolean =
    (a.z cross b.z).length <= Tolerance.DEFAULT.angular && abs((b.origin - a.origin) dot a.z) <= Tolerance.DEFAULT.linear

private const val HALF = 0.5
