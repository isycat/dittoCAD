package dittocad.kernel.construct

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate

/**
 * A flat face moved along its normal, or a cylinder's face moved out or in, by arranging its neighbours afresh where it lands, with no corner solved: the landing
 * is split by every face it may meet ([MoveSupports], [SupportOutlines]); of the landing, the pieces over the face
 * carried along are kept, each closed by the faces it meets; of each wall, the piece that keeps its unchanged edges; then
 * the pieces are joined into the body ([CrossingWalls]).
 */
internal object Arranged {
    /** [body] with [name] moved [distance] along its outward normal; null where the face is of another kind or the pieces do not join. */
    fun movedOrNull(body: Body, name: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val face = body.faceCalled(name)?.takeIf { (it.surface is Plane || it.surface is Cylinder) && it.edges.isNotEmpty() } ?: return null
        val supports = MoveSupports(body, face, distance, tolerance)
        // A neighbour running smoothly into the face leaves a step, which the walls the step meets are not yet cut for.
        if (supports.swept.isNotEmpty() || supports.leavesOpenRim()) return null
        val continued = supports.sharp.mapNotNull { wall -> supports.continued[wall]?.let { wall to it } }.toMap()
        val cuts = SupportOutlines.of(supports.patch, supports.sharp, continued, tolerance).orFail()
        // A piece of the landing is the face's where the face, taken back, holds the piece's inside point.
        val caps = cuts.regions.getValue(supports.patch).filter { region ->
            face.locate(supports.back(region.inside), tolerance) ==
                Containment.INSIDE
        }
        if (caps.isEmpty()) fail(FailureKind.UNSUPPORTED_GEOMETRY, "no piece of the landing lies over the face", faces = listOf(name))
        if (caps.any { cap -> cap.face.edges.any { it !in cuts.crossings } }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "a wall beside the face ends before the face lands", faces = listOf(name))
        }
        val kept = supports.sharp.associateWith { wall ->
            val rims = cuts.rims.getValue(wall)
            rebuilt(wall, kept(wall, cuts.regions.getValue(wall), rims, face, supports), rims, tolerance)
        }
        val named = caps.map { Face(it.face.surface, it.face.forward, it.face.loops, name, face.origins) }
        return CrossingWalls(body, face, tolerance).join(named, emptyList(), kept, distance > 0.0)
    }

    /**
     * What is left of [wall] once the face has moved: its own pieces outside the band the face passes through, and, where
     * the face is pulled out past where the wall ends, the strips of its surface run on that join it to where the face lands.
     */
    private fun kept(
        wall: Face,
        regions: List<SupportOutlines.Region>,
        rims: Map<Edge, Edge>,
        face: Face,
        supports: MoveSupports,
    ): List<SupportOutlines.Region> {
        val faceEdges = face.edges.toSet()
        return regions.filter { region ->
            val band = supports.passed(region.face, region.inside)
            if (region.inWall) !band else band && region.face.edges.any { rims[it] in faceEdges }
        }.also { chosen ->
            // A piece reaching the rim of the surface run on has nothing there to close it: the wall's support is missing.
            val artificial = supports.continued[wall]?.edges.orEmpty().toSet()
            if (chosen.any { piece -> piece.face.edges.any { rims[it] in artificial } }) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a wall beside the face has no surface where the face lands",
                    faces = listOf(wall.name),
                )
            }
        }.ifEmpty { fail(FailureKind.UNSUPPORTED_GEOMETRY, "nothing is left of a wall beside the face", faces = listOf(wall.name)) }
    }

    /** [wall] made again of [pieces] of its surface: each edge two of them share, run both ways, is no longer a boundary. */
    private fun rebuilt(wall: Face, pieces: List<SupportOutlines.Region>, rims: Map<Edge, Edge>, tolerance: Tolerance): Face {
        val surface = pieces.firstOrNull { !it.inWall }?.face?.surface ?: wall.surface
        val loops = if (pieces.size == 1) {
            pieces.single().face.loops
        } else {
            val uses = pieces.flatMap { piece -> piece.face.loops.flatMap { it.coedges } }
            val shared = uses.groupBy { it.edge }.filterValues { both -> both.size == 2 && both[0].forward != both[1].forward }.keys
            RegionTracer(surface, wall.forward, tolerance).trace(uses.filterNot { it.edge in shared }, emptyList())
                .singleOrNull()
                ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a wall beside the face is not left in one piece", faces = listOf(wall.name))
        }
        return Face(surface, wall.forward, loops.map { restored(wall, it, rims) }, wall.name, wall.origins)
    }

    /** [loop] with each edge of [wall] that it holds every piece of given back as that same edge, so the faces beyond it still meet the wall there. */
    private fun restored(wall: Face, loop: Loop, rims: Map<Edge, Edge>): Loop {
        val own = wall.loops.flatMap { it.coedges }.associateBy { it.edge }
        val held = loop.coedges.mapTo(mutableSetOf()) { it.edge }
        val whole = rims.entries.filter { (piece, edge) -> piece !== edge && edge in own }.groupBy({ it.value }, { it.key })
            .filterValues { split -> held.containsAll(split) }
        if (whole.isEmpty()) return loop
        val parentOf = whole.flatMap { (edge, split) -> split.map { it to edge } }.toMap()
        val coedges = mutableListOf<Coedge>()
        for (use in loop.coedges) {
            val edge = parentOf[use.edge]
            when {
                edge == null -> coedges += use
                coedges.lastOrNull()?.edge !== edge -> coedges += own.getValue(edge)
            }
        }
        // A run of pieces the loop starts in the middle of is one edge, not two.
        if (coedges.size > 1 && coedges.first().edge === coedges.last().edge) coedges.removeAt(coedges.lastIndex)
        return Loop(coedges)
    }
}
