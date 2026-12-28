package dittocad.kernel.construct

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Corners of a resize ([ShiftMove.runningOut]) where a round made anew runs out over an edge that stays, as a fillet runs
 * out over a slanted wall's foot. Its rail on the wall it still touches crosses that edge at an angle, though the faces
 * beyond the edge may run smoothly into each other or all but touch the round, so that steps towards where all of them
 * meet may find no way.
 */
internal class RunOutCorners(
    private val move: SurfaceMove,
    private val tolerance: Tolerance,
    private val surfaces: Map<Face, Surface>,
    private val stays: (Face) -> Boolean,
    private val facesOf: Map<Edge, List<Face>>,
    private val edgesAt: Map<Vertex, List<Edge>>,
) {
    /**
     * Where [vertex], a corner of [faces], goes: where steps meet ([met]), if they do, or where a round's rail crosses an
     * edge ([onRail]), the one that lies nearer to all the faces. Steps towards where faces that all but touch meet may
     * settle beside it, within the tolerance of each and a long way along them; a rail made on a file's loosely fitted
     * face may miss the others.
     */
    fun nearest(vertex: Vertex, faces: List<Face>, met: () -> Vec3): Vec3? =
        listOfNotNull(tried(met), onRail(vertex, faces)).minByOrNull { at -> faces.maxOf { abs(surfaces.getValue(it).signedDistance(at)) } }

    /** Where the rail of a round at [vertex] crosses an edge that stays, on all of [faces]; null where none does, or at a corner of three. */
    private fun onRail(vertex: Vertex, faces: List<Face>): Vec3? {
        val shift = (move as? ShiftMove)?.takeIf { it.resizing && faces.size > TouchingCorners.CORNER } ?: return null
        val p = vertex.position
        val incident = edgesAt.getValue(vertex).map { it to facesOf.getValue(it) }
            .filter { (_, pair) -> pair.size == 2 && pair[0] !== pair[1] }
        val kept = incident.filter { (_, pair) -> pair.all(stays) }.ifEmpty { return null }
        val smoothRails = incident.filter { (edge, pair) ->
            val wall = pair.singleOrNull(stays) ?: return@filter false
            val round = pair.single { it !== wall }
            shift.madeOf(round) != null && kept.any { (_, sides) -> wall in sides } && smoothAlong(edge, wall, round, tolerance)
        }
        if (smoothRails.isEmpty() || !shift.runningOut) {
            if (smoothRails.isNotEmpty()) shift.couldRunOut = true
            return null
        }
        return smoothRails.firstNotNullOfOrNull { (edge, pair) ->
            val wall = pair.single(stays)
            val round = pair.single { it !== wall }
            val rail = tried { move.smooth(edge, wall, round, p, p) } ?: return@firstNotNullOfOrNull null
            kept.filter { (_, sides) -> wall in sides }.firstNotNullOfOrNull { (over, sides) ->
                val beyond = surfaces.getValue(sides.single { it !== wall })
                crossingOn(rail, beyond, p, TouchingCorners.STEPS)?.takeIf { at ->
                    surfaces.hold(faces, at, tolerance) && crossingOf(rail, over.curve, at, tolerance) != null
                }
            }
        }
    }
}

/** Whether [at] lies on each of [faces], as these surfaces place them, within [tolerance]. */
internal fun Map<Face, Surface>.hold(faces: List<Face>, at: Vec3, tolerance: Tolerance): Boolean =
    faces.all { abs(getValue(it).signedDistance(at)) <= tolerance.linear }
