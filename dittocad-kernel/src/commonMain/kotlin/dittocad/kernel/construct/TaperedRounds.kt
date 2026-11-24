package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * A round that tapers to nothing: a cone between two flat faces, running smoothly into each along a line of it, as a
 * file rounds an edge between two faces whose round grows from a point. Both flat faces hold the line the two meet
 * on, so the cone slid along that line still runs smoothly into both: moved, it is the cone slid so far that its middle
 * lies where the move takes its middle, as a fillet moved is the fillet whose middle lies there.
 */
internal object TaperedRounds {
    /** The least share of the cone's middle normal along the line it slides on: a cone that slides square to its middle hardly moves it. */
    private const val LEAST_SLIDE = 1e-3

    /** [face] of [body] moved [distance] as a tapered round, or null where it is none or the move fails so. */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val slide = slideOf(body, face, tolerance) ?: return null
        val move = ShiftMove(setOf(face), slide * distance, tolerance, body.bounds.size.length)
        return outcomeOf { Resurfacing(body, move, tolerance).result() }.orNull()
    }

    /** How far, and which way, [face] slides along the line its two flat sides meet on for each unit its middle moves out. */
    private fun slideOf(body: Body, face: FaceName, tolerance: Tolerance): Vec3? {
        val round = body.faces.firstOrNull { it.name == face }?.takeIf { it.surface is Cone } ?: return null
        val facesOf = facesOfEdges(body)
        val rails = round.edges.mapNotNull { edge ->
            facesOf[edge].orEmpty().firstOrNull { it !== round && it.surface is Plane && smoothAlong(edge, round, it, tolerance) }
                ?.let { edge to it }
        }
        val sides = rails.map { it.second.normalAt(it.first.midpoint) }.fold(emptyList<Vec3>()) { found, normal ->
            if (found.any { it.distanceTo(normal) <= SIDE }) found else found + normal
        }
        if (sides.size != 2) return null
        val line = (sides[0] cross sides[1]).takeIf { it.length > LEAST_SLIDE }?.normalized() ?: return null
        val (first, second) = sides.map { normal ->
            rails.first { (edge, side) -> side.normalAt(edge.midpoint).distanceTo(normal) <= SIDE }.first
        }
        val surface = round.surface
        val middle = surface.point(surface.parameters((first.midpoint + second.midpoint) / 2.0))
        val share = line dot round.normalAt(middle)
        return if (abs(share) < LEAST_SLIDE) null else line / share
    }

    /** How near two normals lie for the rails along them to run into one side. */
    private const val SIDE = 1e-6
}
