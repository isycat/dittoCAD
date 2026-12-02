package dittocad.kernel.boolean

import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * Which faces of one solid come within [within] of which faces of another, as something cheaper than their surfaces'
 * meetings shows, as two display meshes do: every pair of faces, by name, one of the target's and one of the tool's,
 * that may come so near, in [pairs]. A face of a name not [seen] on its side may come near any face. An intersection
 * asked with it ([Booleans.intersect]) meets no two faces this says are further apart: their surfaces cannot cross
 * on them. Each face of the RC buggy's parts met the other part's faces its box met, nearly all of them far off it,
 * a B-spline face's meeting with a cone it came nowhere near taking as much as fifteen megabytes.
 */
class FacesNear(
    val within: Double,
    private val pairs: Set<Pair<FaceName, FaceName>>,
    private val seenTarget: Set<FaceName>,
    private val seenTool: Set<FaceName>,
) {
    /** Whether [face] of the target and [other] of the tool may come within [within] of each other. */
    fun mayMeet(face: Face, other: Face): Boolean =
        face.name !in seenTarget || other.name !in seenTool || (face.name to other.name) in pairs
}
