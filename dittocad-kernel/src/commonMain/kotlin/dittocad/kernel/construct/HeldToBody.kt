package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile

/**
 * [made], [face] of [body] carried [by] with the fillets beside it taken off, it moved sharp, and they put back round
 * it, held to what such a move can make where the face is flat and goes along its normal: such a move only takes away
 * where it goes in, or only adds where it comes out. Carried sharp, the face may pass through faces the fillets put back
 * keep it clear of, as a tick mark's flank pushed in past the next mark takes its sharp corner through the chamfer the
 * marks run out on; what is put back there then lies past the body, and is cut back to it, or filled from it. Where
 * nothing put back lies on the wrong side of the body, [made] is as it was, with no Boolean. Fillets put back are made
 * anew, as much as tens of microns off a file's own fit of them, and so may lie a hair past the body with nothing the
 * move did: where the cut or fill cannot be made, [made] stands where it is sound, and is null where it is not. [made]
 * as it was where the face is not flat, or not moved along its normal.
 */
internal fun heldToBody(made: Body, body: Body, face: FaceName, by: Vec3, tolerance: Tolerance): Body? {
    val moving = body.faceCalled(face)?.takeIf { it.surface is Plane } ?: return made
    val normal = moving.normalAt(moving.edges.first().midpoint)
    if ((normal cross by).length > tolerance.linear) return made
    val inward = (by dot normal) < 0.0
    if (!pastBody(made, body, inward, tolerance)) return made
    val held = if (inward) Booleans.intersect(made, body, tolerance) else Booleans.union(made, body, tolerance)
    return held.orNull()?.let { wholeAgain(it, body) } ?: made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}

/**
 * Whether a face of [made] on a surface [body] has under no name of its own lies on the side of [body] a move [inward]
 * or out cannot reach: outside it where the move went in, inside it where it came out.
 */
private fun pastBody(made: Body, body: Body, inward: Boolean, tolerance: Tolerance): Boolean {
    val wrong = if (inward) Containment.OUTSIDE else Containment.INSIDE
    return made.facesSince(body).asSequence().filter { face ->
        HeldToBodyWork.facesChecked++
        anew(face, body)
    }.any { face ->
        face.interior.any { point -> body.locate(point, tolerance) == wrong }
    }
}

private fun anew(face: Face, body: Body): Boolean = (face.origins + face.name).none { name ->
    body.facesCalled(name).any { it.surface == face.surface }
}

/**
 * [made] with each face of [body] that it holds in one piece under that face's own name: a fillet put back in pieces,
 * all but one of which were cut back away, is that fillet again, not the piece it was numbered.
 */
private fun wholeAgain(made: Body, body: Body): Body {
    val split = made.facesSince(body).filter { PIECE in it.name.value }
    if (split.isEmpty()) return made
    val counts = split.groupingBy { FaceName(it.name.value.substringBeforeLast(PIECE)) }.eachCount()
    val replaced = LinkedHashMap<Face, List<Face>>()
    for (face in split) {
        val whole = FaceName(face.name.value.substringBeforeLast(PIECE))
        if (counts.getValue(whole) == 1 && body.faceCalled(whole) != null && made.facesCalled(whole).isEmpty()) {
            replaced[face] = listOf(Face(face.surface, face.forward, face.loops, whole, face.origins + whole))
        }
    }
    return if (replaced.isEmpty()) made else carriedBody(made, replaced, emptyList())
}

// What a Boolean numbers the pieces of one face after ([disambiguated]).
private const val PIECE = '#'

internal object HeldToBodyWork {
    @Volatile
    var facesChecked = 0L
}
