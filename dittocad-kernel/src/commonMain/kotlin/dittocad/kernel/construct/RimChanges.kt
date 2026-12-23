package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over

// An empty path means that the old edge contracted to a vertex. Missing entries have no unique continuation.
fun changedRims(before: Body, after: Body, removed: Face, tolerance: Tolerance): Map<FaceName, List<FaceName>> =
    RimChanges(before, after, removed, tolerance.over(before, after)).paths()

// The two edges bounding a vanished one keep their order and the faces on their other sides.
internal class RimChanges(
    private val before: Body,
    private val after: Body,
    private val removed: Face,
    private val tolerance: Tolerance,
    private val uses: (Body, Edge) -> List<Face> = Body::facesOn,
) {
    private val neighbours = before.facesBeside(removed)
    private val supports = neighbours.mapTo(mutableSetOf()) { it.name }

    fun paths(): Map<FaceName, List<FaceName>> = neighbours.mapNotNull { wall -> change(wall)?.let { wall.name to it } }.toMap()

    private fun change(wall: Face): List<FaceName>? {
        val now = surviving(wall)?.takeUnless { it === wall } ?: return null
        val was = sides(before, wall)
        val afterLoops = sides(after, now)
        val old = was.flatten().filterNotNull().flatMapTo(LinkedHashSet()) { it.origins }
        val slot = boundary(was)
        val path = if (slot != null) {
            between(afterLoops, slot.first, slot.second)
        } else {
            closedLoopPath(wall, now, was, afterLoops, old)
        } ?: return null
        return continuing(path).map { it.name }
            .takeIf { names -> names.isNotEmpty() == path.isNotEmpty() && names.all(supports::contains) }
            ?.takeIf { path.none { face -> face.origins.any(old::contains) } }
    }

    /** [path] without the walls a move left at its ends, where a face beside the one closed up stayed: they are the edge's ends. */
    private fun continuing(path: List<Face>): List<Face> {
        val made = { face: Face -> face.origins.none { before.facesAnswering(it).isNotEmpty() } }
        return path.dropWhile(made).dropLastWhile(made)
    }

    private fun closedLoopPath(
        wall: Face,
        now: Face,
        was: List<List<Face?>>,
        afterLoops: List<List<Face?>>,
        old: Set<FaceName>,
    ): List<Face>? {
        if (was.none { chain -> chain.isNotEmpty() && chain.all { it === removed } }) return null
        val replacements = afterLoops.filter { chain ->
            chain.isNotEmpty() && chain.all { face -> face != null && face.name in supports && face.origins.none(old::contains) }
        }
        if (replacements.size == 1) return replacements.single().filterNotNull().distinctBy { it.name }
        val mergedWithSupport = now.origins.any { it in supports && it != wall.name }
        return if (replacements.isEmpty() && (afterLoops.size < was.size || mergedWithSupport)) emptyList() else null
    }

    private fun boundary(loops: List<List<Face?>>): Pair<Face, Face>? {
        val slot = loops.flatMap { chain ->
            chain.indices.filter { chain[it] === removed }.map { chain to it }
        }.singleOrNull() ?: return null
        val (chain, i) = slot
        val left = chain[(i + chain.size - 1) % chain.size] ?: return null
        val right = chain[(i + 1) % chain.size] ?: return null
        val occurrences = loops.sumOf { it.count { face -> face === left || face === right } }
        return if (chain.size <= 2 || left === right || occurrences != 2) {
            null
        } else {
            surviving(left)?.let { from -> surviving(right)?.let { end -> from to end } }
        }
    }

    private fun surviving(face: Face): Face? {
        val next = after.facesAnswering(face.name).singleOrNull() ?: return null
        return next.takeIf {
            it.forward == face.forward && it.surface.coincidesWith(face.surface, tolerance, face.edges.first().midpoint)
        }
    }

    private fun sides(body: Body, face: Face): List<List<Face?>> = face.loops.map { loop ->
        loop.coedges.map { use -> uses(body, use.edge).singleOrNull { it !== face } }
    }

    private fun between(loops: List<List<Face?>>, from: Face, to: Face): List<Face>? {
        if (from === to || loops.sumOf { chain -> chain.count { it === from || it === to } } != 2) return null
        val loop = loops.singleOrNull { from in it && to in it } ?: return null
        val start = loop.indexOf(from)
        val end = (loop.indexOf(to) - start).mod(loop.size)
        return (1 until end).map { loop[(start + it) % loop.size] ?: return null }
    }
}
