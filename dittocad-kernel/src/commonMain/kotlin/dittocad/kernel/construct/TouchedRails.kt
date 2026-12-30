package dittocad.kernel.construct

import dittocad.kernel.boolean.separatePinchedVertices
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.withLoops

/**
 * This body with the rails of the fillets [closing] parted from any edge that only touches them at a point: a rail that
 * runs by a rim of the wall it lies on, as a port's fillet up to the edge of the bore it opens in, shares one vertex
 * with it there, and the wall's outline runs in along the rim and on along the rail. The wall carries on through that
 * point on neither side, so its outline is as well the rim whole and the rail whole, each with a vertex of its own: with
 * the fillet off, nothing meets the rim there. This very body where no rail is touched so.
 */
internal fun Body.withTouchedRailsParted(closing: Set<FaceName>): Body {
    val touched = LinkedHashSet<Vertex>()
    val current = partedWalls(closing, touched)
    if (touched.isEmpty()) return this
    // Every edge whose end is in [touched] belongs only to faces in facesAt[touched], so local separation is exact.
    val local = LinkedHashSet<Face>().apply {
        addAll(current.keys)
        touched.forEach { addAll(facesAt[it].orEmpty()) }
    }.toList()
    val separated = separatePinchedVertices(local.map { current[it] ?: it }, touched::contains)
    val changes = local.indices.mapNotNull { i ->
        if (separated[i] !== local[i]) local[i] to listOf(separated[i]) else null
    }.toMap()
    return if (motion == null) {
        carriedBody(this, changes, emptyList())
    } else {
        Body(faces.map { changes[it]?.single() ?: it }, motion)
    }
}

private fun Body.partedWalls(closing: Set<FaceName>, touched: MutableSet<Vertex>): Map<Face, Face> {
    val current = LinkedHashMap<Face, Face>()
    for (round in facesCalledAny(closing)) {
        for (touch in touches(round)) {
            var partedAny = false
            for (original in facesCalled(touch.wall)) {
                val parted = (current[original] ?: original).partedAt(touch) ?: continue
                current[original] = parted
                partedAny = true
            }
            if (partedAny) touched += touch.at
        }
    }
    return current
}

/** The wall called [wall]'s uses of two pieces of a rail, [into] the vertex [at] and [out] of it, with others between them. */
private class TouchedRail(val wall: FaceName, val at: Vertex, val into: Coedge, val out: Coedge)

/** Where two edges of [round] that follow each other lie on one wall, and more edges than they meet at their vertex. */
private fun Body.touches(round: Face): List<TouchedRail> = round.loops.flatMap { loop ->
    loop.coedges.indices.mapNotNull { index ->
        val (first, second) = loop.coedges[index] to loop.coedges[(index + 1) % loop.coedges.size]
        val at = first.endVertex
        if (edgesEnding(at).size <= 2 && first.edge !== second.edge) return@mapNotNull null
        val wall = facesOn(first.edge).singleOrNull { it !== round } ?: return@mapNotNull null
        if (wall !== facesOn(second.edge).singleOrNull { it !== round }) return@mapNotNull null
        TouchedRail(wall.name, at, second.reversed(), first.reversed())
    }
}

/** This wall with the outline that runs by [touch] made two, the rail's and the rest; null where no one outline does. */
private fun Face.partedAt(touch: TouchedRail): Face? {
    val loop = loops.singleOrNull { touch.into in it.coedges && touch.out in it.coedges } ?: return null
    val from = loop.coedges.indexOf(touch.out)
    val round = loop.coedges.drop(from) + loop.coedges.take(from)
    val rail = round.take(round.indexOf(touch.into) + 1)
    val rest = round.drop(rail.size)
    // An edge run out along and back from the rail is a crack in the wall there, no outline of its own.
    if (rest.isEmpty() || rest.first().edge === rest.last().edge) return null
    return withLoops(loops.flatMap { if (it === loop) listOf(Loop(rail), Loop(rest)) else listOf(it) })
}
