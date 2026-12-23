package dittocad.kernel.construct

import dittocad.kernel.boolean.UnionFind
import dittocad.kernel.diagnostics.wantedStill
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

internal data class SharedWall(val regions: List<Int>, val faces: List<Face>)

internal fun sharedWalls(regions: List<List<Face>>): List<SharedWall> {
    val components = UnionFind(regions.size)
    val first = mutableMapOf<Face, Int>()
    regions.forEachIndexed { index, region ->
        whileWanted(::wantedStill)
        region.forEach { face ->
            if (face.surface is Plane) components.union(index, first.getOrPut(face) { index })
        }
    }
    val groups = regions.indices.groupBy(components::find)
    return groups.values.filter { it.size > 1 }.mapNotNull { indices ->
        joinWalls(indices.map(regions::get))?.let { SharedWall(indices, it) }
    }
}

private fun joinWalls(regions: List<List<Face>>): List<Face>? {
    val largest = mutableMapOf<Vertex, Int>()
    regions.forEach { region ->
        faceCounts(region).forEach { (v, count) -> largest[v] = maxOf(count, largest[v] ?: 0) }
    }
    // Every corner of the joined wall must already belong to one smooth region in full.
    return regions.flatten().distinct().takeIf { faceCounts(it) == largest }
}

private fun faceCounts(faces: List<Face>): Map<Vertex, Int> =
    faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct() }.groupingBy { it }.eachCount()
