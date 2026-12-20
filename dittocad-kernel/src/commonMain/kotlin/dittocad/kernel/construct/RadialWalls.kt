package dittocad.kernel.construct

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

internal class RadialWalls(
    private val body: Body,
    private val seed: Face,
    private val walls: Map<Edge, Face>,
    private val tolerance: Tolerance,
) {
    private val affected = walls.values.toSet()
    private val changed = mutableMapOf<Face, List<Face>>()

    fun join(cap: Face, panels: List<Face>, paths: Map<Edge, List<Coedge>>): Body? {
        if (panels.any { body.facesCalled(it.name).isNotEmpty() }) return null
        for ((edge, path) in paths) {
            val wall = walls.getValue(edge)
            if (wall in changed || !replace(wall, edge, path)) return null
        }
        val made = carriedBody(body, changed + (seed to listOf(cap)), panels)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun replace(wall: Face, edge: Edge, path: List<Coedge>): Boolean {
        val rim = wall.loops.map { loop -> Loop(loop.coedges.flatMap { if (it.edge === edge) path else listOf(it) }) }
        val rail = path[path.size / 2].edge
        val old = across(wall, rail)
        return if (old == null) {
            changed[wall] = listOf(wall.withLoops(rim))
            true
        } else {
            transfer(wall, rim, old, rail)
        }
    }

    private fun across(wall: Face, rail: Edge): Edge? {
        if (rail.curve !is Line) return null
        val a = rail.startVertex.position
        val b = rail.endVertex.position
        return wall.edgeTree.where { it.overlaps(rail.bounds, tolerance.linear) }.map { wall.edges[it] }.singleOrNull {
            it.curve is Line && it.distanceTo(a) <= tolerance.linear && it.distanceTo(b) <= tolerance.linear
        }
    }

    // The new rail occupies part of an old edge. Its middle belongs to the cylinder and the wall beyond.
    private fun transfer(wall: Face, rim: List<Loop>, old: Edge, rail: Edge): Boolean {
        val other = body.facesOn(old).singleOrNull { it !== wall } ?: return false
        if (other === seed || other in affected) return false
        val split = Split(old, rail)
        if (!split.inside(tolerance)) return false
        val neighbour = changed[other]?.single() ?: other
        changed[other] = listOf(neighbour.withLoops(neighbour.loops.map { loop -> Loop(loop.coedges.flatMap(split::beyond)) }))
        val uses = rim.flatMap { it.coedges }.flatMap(split::beside)
        val loops = RegionTracer(wall.surface, wall.forward, tolerance).trace(uses, emptyList())
        val name = if (loops.size == 1) wall.name else pieceName(wall.name, listOf(seed.name))
        changed[wall] = disambiguated(loops.map { Face(wall.surface, wall.forward, it, name, wall.origins + wall.name) })
        return loops.isNotEmpty()
    }

    private class Split(private val old: Edge, private val rail: Edge) {
        private val line = old.curve as Line
        private val ends = listOf(rail.startVertex, rail.endVertex).sortedBy { line.parameter(it.position) }
        private val from = line.parameter(ends.first().position)
        private val to = line.parameter(ends.last().position)
        private val low by lazy { Coedge(Edge(line, old.start, from, old.startVertex, ends.first()), true) }
        private val high by lazy { Coedge(Edge(line, to, old.end, ends.last(), old.endVertex), true) }

        fun inside(tolerance: Tolerance): Boolean = from > old.start + tolerance.linear && to < old.end - tolerance.linear

        fun beyond(use: Coedge): List<Coedge> =
            if (use.edge === old) oriented(use, listOf(low, Coedge(rail, ends.first() === rail.startVertex), high)) else listOf(use)

        fun beside(use: Coedge): List<Coedge> = when (use.edge) {
            rail -> emptyList()
            old -> oriented(use, listOf(low, high))
            else -> listOf(use)
        }

        private fun oriented(use: Coedge, parts: List<Coedge>) = if (use.forward) parts else parts.asReversed().map { it.reversed() }
    }
}
