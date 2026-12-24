package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/** An edge of a face a move carried out on a step: [foot] where it lay, and [top], its copy round the face moved. */
data class MovedEdge(val foot: Edge, val top: Edge)

// A step keeps the picked edge at its foot and carries its other copy to the moved face.
internal class MovedEdges(
    private val before: Body,
    private val after: Body,
    private val neighbours: (Body, Edge) -> List<Face> = Body::facesOn,
) {
    fun paths(source: Face, moved: Face): Map<FaceName, List<MovedEdge>> {
        val rim = source.edges.mapNotNull { edge ->
            neighbours(before, edge).singleOrNull { it !== source }?.let { edge to it.name }
        }.toMap()
        val rimWalls = rim.values.toSet()
        val walls = moved.edges.mapNotNull { edge ->
            neighbours(after, edge).singleOrNull { it !== moved }?.let { edge to it }
        }
        val direct = walls.flatMapTo(LinkedHashSet()) { it.second.origins }
        val directLinks = walls.mapNotNull { (top, panel) ->
            foot(panel, top, rim)?.let { base -> rim.getValue(base) to MovedEdge(base, top) }
        }
        val slabCandidates = walls.mapNotNull { (top, panel) ->
            if (foot(panel, top, rim) != null) return@mapNotNull null
            slabFootCandidates(panel, top, rimWalls).takeIf { it.isNotEmpty() }?.let { panel to it }
        }
        val singleCandidates = slabCandidates.mapNotNull { (_, cands) ->
            cands.map { it.first }.distinct().singleOrNull()
        }
        val claimed = (directLinks.map { it.first } + singleCandidates).toSet()
        val slabLinks = slabCandidates.mapNotNull { (panel, cands) ->
            val unique = cands.map { it.first }.distinct()
            val chosen = unique.singleOrNull()
                ?: unique.filterNot { it in claimed }.singleOrNull()
                ?: unique.firstOrNull { w -> panel.origins.any { it == w } }
                ?: return@mapNotNull null
            cands.first { it.first == chosen }
        }
        val links = (directLinks + slabLinks)
            .filter { it.first !in direct }
            .groupBy({ it.first }, { it.second })
        val counts = rim.values.groupingBy { it }.eachCount()
        return links.mapNotNull { (wall, pairs) ->
            val allDirect = pairs.all { it.foot in rim }
            val complete = if (allDirect) {
                pairs.size == counts[wall] && pairs.distinctBy { it.foot }.size == pairs.size
            } else {
                pairs.isNotEmpty()
            }
            if (complete) wall to pairs.distinctBy { it.top } else null
        }.toMap()
    }

    private fun foot(panel: Face, top: Edge, rim: Map<Edge, FaceName>): Edge? {
        if (before.faceCalled(panel.name) != null) return null
        val edge = panel.edges.singleOrNull { it in rim } ?: return null
        val wall = rim.getValue(edge)
        val opposite = listOf(edge.startVertex, edge.endVertex).none { it === top.startVertex || it === top.endVertex }
        return edge.takeIf { opposite && neighbours(after, edge).any { wall in it.origins } }
    }

    private fun slabFootCandidates(panel: Face, top: Edge, rimWalls: Set<FaceName>): List<Pair<FaceName, MovedEdge>> {
        if (before.faceCalled(panel.name) != null) return emptyList()
        return panel.edges.mapNotNull { edge ->
            if (edge === top) return@mapNotNull null
            val opposite = edge.isClosed ||
                listOf(edge.startVertex, edge.endVertex).none { it === top.startVertex || it === top.endVertex }
            if (!opposite) return@mapNotNull null
            val other = neighbours(after, edge).singleOrNull { it !== panel } ?: return@mapNotNull null
            val wall = other.origins.firstOrNull { it in rimWalls } ?: other.name.takeIf { it in rimWalls } ?: return@mapNotNull null
            wall to MovedEdge(edge, top)
        }
    }
}

fun movedRims(before: Body, after: Body, source: Face, moved: Face) = MovedEdges(before, after).paths(source, moved)

/**
 * The edges [source] shared with a wall it no longer meets once [moved], though the wall stands: where one face lay past
 * both ends of such an edge, as the ball a neck's rounding runs into, that face came through between the two ([EdgeMerges]),
 * and the edge it meets [moved] on took the old one's place.
 */
fun rimsPast(before: Body, after: Body, source: Face, moved: Face): Map<FaceName, List<MovedEdge>> {
    val now = moved.edges.groupBy { edge -> after.facesOn(edge).singleOrNull { it !== moved } }
    val met = now.keys.filterNotNull().flatMapTo(LinkedHashSet()) { it.origins }
    return source.edges.mapNotNull { edge ->
        val wall = before.facesOn(edge).singleOrNull { it !== source } ?: return@mapNotNull null
        if (edge.isClosed || wall.origins.any { it in met } || after.facesAnswering(wall.name).isEmpty()) return@mapNotNull null
        val past = listOf(edge.startVertex, edge.endVertex).map { end ->
            before.facesAt[end].orEmpty().singleOrNull { it !== source && it !== wall }
        }
        val through = past.first()?.takeIf { it === past.last() } ?: return@mapNotNull null
        val edges = now.filterKeys { face -> face != null && through.origins.any { it in face.origins } }.values.flatten()
        edges.minByOrNull { it.distanceTo(edge.midpoint) }?.let { wall.name to MovedEdge(edge, it) }
    }.groupBy({ it.first }, { it.second })
}
