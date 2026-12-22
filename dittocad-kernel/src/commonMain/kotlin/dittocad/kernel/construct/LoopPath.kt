package dittocad.kernel.construct

import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop

// Replace a single connected span, including one that straddles the loop start, without reversing the loop.
internal fun Loop.withPath(gone: Set<Edge>, path: List<Coedge>): Loop? {
    val size = coedges.size
    val first = coedges.indices.singleOrNull { i ->
        coedges[i].edge !in gone && coedges[(i + size - 1) % size].edge in gone
    } ?: return null
    val kept = (coedges.drop(first) + coedges.take(first)).takeWhile { it.edge !in gone }
    if (kept.size + gone.size != size || path.isEmpty()) return null
    val end = kept.last().endVertex
    val added = if (path.first().startVertex === end) path else path.asReversed().map { it.reversed() }
    val whole = kept + added
    return if (whole.indices.all { i -> whole[i].endVertex === whole[(i + 1) % whole.size].startVertex }) Loop(whole) else null
}
