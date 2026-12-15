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
import dittocad.kernel.topology.locate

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
    val was = body.faces.groupBy { it.name }
    val wrong = if (inward) Containment.OUTSIDE else Containment.INSIDE
    return made.faces.asSequence().filter { anew(it, was) }.any { face ->
        face.interior.any { point -> body.locate(point, tolerance) == wrong }
    }
}

private fun anew(face: Face, was: Map<FaceName, List<Face>>): Boolean = face.origins.plus(face.name).none { name ->
    was[name].orEmpty().any { it.surface == face.surface }
}

/**
 * [made] with each face of [body] that it holds in one piece under that face's own name: a fillet put back in pieces,
 * all but one of which were cut back away, is that fillet again, not the piece it was numbered.
 */
private fun wholeAgain(made: Body, body: Body): Body {
    val names = body.faces.mapTo(LinkedHashSet()) { it.name }
    val pieces = made.faces.groupBy { face -> FaceName(face.name.value.substringBeforeLast(PIECE)) }
    return Body(
        made.faces.map { face ->
            val whole = FaceName(face.name.value.substringBeforeLast(PIECE))
            val alone = whole != face.name && whole in names && pieces.getValue(whole).size == 1
            if (alone) Face(face.surface, face.forward, face.loops, whole, face.origins + whole) else face
        },
    )
}

// What a Boolean numbers the pieces of one face after ([disambiguated]).
private const val PIECE = '#'
