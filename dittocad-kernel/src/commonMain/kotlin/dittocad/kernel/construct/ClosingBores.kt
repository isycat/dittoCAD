package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.windings
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class ClosingBores(
    private val body: Body,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    fun moved(name: FaceName, distance: Double): Body? {
        val bore = body.faceCalled(name) ?: return null
        val cylinder = bore.surface as? Cylinder ?: return null
        val closes = !bore.forward && distance > 0.0 && cylinder.radius - distance <= tolerance.linear
        return if (closes && bore.loops.size == 2) outcomeOf { filled(bore, cylinder) }.orNull() else null
    }

    private fun filled(bore: Face, cylinder: Cylinder): Body? {
        val turns = bore.loops.map { it.parameterPolyline(cylinder, bore.forward).windings(cylinder.periodU) }
        if (turns.toSet() != setOf(-1, 1)) return null
        val mouths = bore.loops.map { mouth(bore, it) ?: return null }
        val walls = mouths.groupBy({ it.first }, { it.second }).mapValues { (face, rims) ->
            listOf(face.withLoops(face.loops - rims.toSet()))
        }
        val made = carriedBody(body, walls + (bore to emptyList()), emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance.over(body)) }
    }

    private fun mouth(bore: Face, end: Loop): Pair<Face, Loop>? {
        val edges = end.coedges.map { it.edge }.toSet()
        val wall = edges.map { edge -> neighbours(edge).singleOrNull { it !== bore } }.distinct().singleOrNull() ?: return null
        val rim = wall.loops.singleOrNull { loop ->
            loop.coedges.size == edges.size && loop.coedges.all { it.edge in edges }
        } ?: return null
        return if (wall.loops.size > 1 && opening(wall, rim)) wall to rim else null
    }

    private fun opening(wall: Face, rim: Loop): Boolean {
        // On a surface closed both ways a loop on its own can bound the complement of the opening.
        val period = wall.surface.periodV ?: return BodyCheck.hole(wall, rim)
        val drawn = rim.parameterPolyline(wall.surface, wall.forward)
        val first = drawn.first().y
        var last = first
        for (i in 1 until drawn.size) last = wrapped(drawn[i].y, last - period / 2, period)
        return drawn.windings(wall.surface.periodU) == 0 && abs(last - first) < period / 2 &&
            wall.withLoops(wall.loops - rim).area() > wall.area()
    }
}
