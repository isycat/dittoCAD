package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAll

/** Refusal message when a draft is asked on a fillet's own face. */
internal const val DRAFT_FILLET_FACE = "drafting a fillet's own face is not built yet"

/**
 * What [made] makes of a draft of [body]'s [faces]. Where it is refused as geometry a draft does not take yet, and the
 * face refused, or every face drafted, is a fillet's own face, the refusal says so and names that face: a fillet is
 * drafted by drafting the faces it joins, which it follows keeping its size.
 */
internal inline fun <T> sayingFillets(body: Body, faces: Set<FaceName>, tolerance: Tolerance, made: () -> T): T = try {
    made()
} catch (refused: FailureException) {
    if (refused.failure.kind != FailureKind.UNSUPPORTED_GEOMETRY) throw refused
    val rounds = body.filletsAmong(faces, tolerance)
    val round = rounds.firstOrNull { it in refused.failure.faces }
        ?: rounds.firstOrNull().takeIf { rounds.size == faces.size }
        ?: throw refused
    fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        DRAFT_FILLET_FACE,
        at = refused.failure.at,
        faces = listOf(round),
        remedy = "draft the faces the fillet joins, which it follows",
    )
}

/**
 * Those of [faces] that are a fillet's own face in this body: a curved face running smoothly into two other faces or
 * more, each along an edge that runs the round's length, as a round does into the two faces it joins. A cylinder's
 * length runs along its axis and a torus's about it, so a boss's wall between the rounds at its ends is no fillet.
 */
internal fun Body.filletsAmong(faces: Set<FaceName>, tolerance: Tolerance): List<FaceName> {
    val joins = { round: Face ->
        round.edges.filter { lengthwise(round, it, tolerance) }.flatMap { edge ->
            val others = facesOn(edge).filter { it !== round && it.name != round.name }
            if (others.isEmpty()) {
                emptyList()
            } else {
                val mid = edge.midpoint
                val a = round.surface.gradient(mid).normalized()
                others.filter { other -> (a cross other.surface.gradient(mid).normalized()).length <= tolerance.angular }
            }
        }.distinct()
    }
    return facesCalledAll(faces).filter { it.surface !is Plane && joins(it).size >= 2 }.map { it.name }.distinct()
}

/** Whether [edge] runs the length of the round [face] may be: every edge of a face that is neither cylinder nor torus may. */
private fun lengthwise(face: Face, edge: Edge, tolerance: Tolerance): Boolean = when (val surface = face.surface) {
    is Cylinder -> ((edge.curve as? Line)?.direction?.cross(surface.frame.z)?.length ?: 1.0) <= tolerance.angular
    is Torus -> ((edge.curve as? Circle)?.frame?.z?.cross(surface.frame.z)?.length ?: 1.0) <= tolerance.angular
    else -> true
}
