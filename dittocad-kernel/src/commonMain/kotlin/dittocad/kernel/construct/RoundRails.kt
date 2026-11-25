package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/** The ends a fillet's face has, across it, between its two sides. */
private const val ENDS = 2

/** The edges of [face]'s one loop between its two [ends], in two runs; null where it has not one loop and two ends on it apart. */
internal fun runsBetween(face: Face, ends: Set<Edge>): List<List<Edge>>? {
    val edges = face.loops.singleOrNull()?.coedges?.map { it.edge } ?: return null
    val at = edges.indices.filter { edges[it] in ends }.takeIf { it.size == ENDS } ?: return null
    val (first, second) = at
    val runs = listOf(edges.subList(first + 1, second), edges.subList(second + 1, edges.size) + edges.subList(0, first))
    return runs.takeIf { it.none(List<Edge>::isEmpty) }
}

/**
 * Whether the straight [edge] lies on [cylinder] within [reach] all along: its distance from the axis is greatest at
 * its ends and least where it passes nearest the axis.
 */
internal fun liesOn(cylinder: Cylinder, edge: Edge, reach: Double): Boolean {
    val (from, to) = edge.startVertex.position to edge.endVertex.position
    val way = to - from
    val axis = cylinder.frame
    val across = { p: Vec3 -> (p - axis.origin).let { it - axis.z * (it dot axis.z) } }
    val (a, b) = across(from) to across(to) - across(from)
    val nearest = if (b.length <= 0.0) 0.0 else (-(a dot b) / (b dot b)).coerceIn(0.0, 1.0)
    return listOf(from, to, from + way * nearest).all { abs(across(it).length - cylinder.radius) <= reach }
}
