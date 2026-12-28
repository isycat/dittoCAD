package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny

/** A [body] whose rims split in patches are whole, the [names] picked in it, and the [patches] the rims were made of. */
internal class SplitRimPatches(val body: Body, val names: Set<FaceName>, val patches: Set<FaceName>)

// A seam through a fillet or its support is not an edge that the sharp corner must stay on.
internal fun Body.joinedRims(names: Set<FaceName>, tolerance: Tolerance): SplitRimPatches? {
    val pieces = rimsAlong(facesCalledAny(names)).toList().takeIf { it.size >= 2 } ?: return null
    val groups = Simplifier(tolerance, across = ::sameRim).mergeFacesPlaced(pieces)
    if (groups.size == pieces.size || groups.any { it.second.size != 1 }) return null
    val byPlace = groups.toMap()
    val replaced = pieces.withIndex().filter { (i, face) -> byPlace[i]?.single() !== face }
        .associate { (i, face) -> face to byPlace[i].orEmpty() }
    val gone = replaced.keys.mapTo(LinkedHashSet()) { it.name }
    val joined = carriedBody(this, replaced, emptyList())
    val picks = names.mapTo(LinkedHashSet()) { name ->
        if (name in gone) joined.facesAnswering(name).singleOrNull()?.name ?: return null else name
    }
    return SplitRimPatches(joined, picks, pieces.mapTo(LinkedHashSet()) { it.name })
}

private fun Body.rimsAlong(picked: Collection<Face>): Set<Face> {
    val rims = (picked + picked.flatMap(::facesBeside)).filterTo(LinkedHashSet()) { it.surface is Torus }
    val visit = ArrayDeque(rims)
    while (visit.isNotEmpty()) {
        val rim = visit.removeFirst()
        RoundWork.rimPatches++
        facesBeside(rim).forEach { next ->
            if (next !in rims && sameRim(rim, next)) {
                rims += next
                visit.addLast(next)
            }
        }
    }
    return rims
}

private fun sameRim(a: Face, b: Face): Boolean {
    val ring = a.surface as? Torus ?: return false
    return ring.coincidesWith(b.surface, Tolerance.DEFAULT, ring.frame.origin)
}
