package dittocad.model.evaluation

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.GrooveContact
import dittocad.kernel.construct.InterruptedRim
import dittocad.kernel.construct.MovedEdge
import dittocad.kernel.construct.RaisedFloor
import dittocad.kernel.construct.RefilledSlot
import dittocad.kernel.construct.SectorSupport
import dittocad.kernel.construct.changedRims
import dittocad.kernel.construct.grooveContacts
import dittocad.kernel.construct.movedRims
import dittocad.kernel.construct.rimsPast
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.startOfMoving
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import kotlin.math.min

internal data class RimPaths(
    val continued: Map<FaceName, List<FaceName>> = emptyMap(),
    val carried: Map<FaceName, List<MovedEdge>> = emptyMap(),
    val floor: RaisedFloor? = null,
    val slot: RefilledSlot? = null,
)

internal data class ClosedRim(
    val face: FaceName,
    val walls: Set<FaceName>,
    val contacts: Map<FaceName, GrooveContact>,
    val paths: RimPaths = RimPaths(),
    val sector: SectorSupport? = null,
    val orbit: InterruptedRim? = null,
) {
    private fun filletWall(id: BodyId, definition: BlendFeature): FaceName? {
        if (definition.shape != BlendShape.FILLET || definition.forks.isNotEmpty() || definition.tangentFromOldFile) return null
        if (definition.along != null || !picked(id, definition)) return null
        return definition.edges.singleOrNull()?.takeIf { it.near == null }?.let(::wall)
    }

    /** Every edge of the fillet [definition] with the face beside the closed face there, none where one of them is elsewhere. */
    private fun filletWalls(id: BodyId, definition: BlendFeature): List<Pair<EdgeReference, FaceName>>? {
        if (definition.shape != BlendShape.FILLET || definition.forks.isNotEmpty() || definition.tangentFromOldFile) return null
        if (definition.along != null || !picked(id, definition)) return null
        val sides = definition.edges.map { edge -> wall(edge)?.let { edge to it } }
        return sides.filterNotNull().takeIf { it.isNotEmpty() && it.size == sides.size }
    }

    fun rounded(body: Body, id: BodyId, definition: BlendFeature, name: String, radius: () -> Double): Body? {
        val wall = filletWall(id, definition) ?: return null
        return sector?.rounded(body, wall, radius(), name)
            ?: orbit?.rounded(body, wall, radius(), name)
            ?: paths.floor?.rounded(body, wall, radius(), name)
            ?: paths.slot?.rounded(body, wall, radius(), name)
    }

    fun continuedOn(body: Body, id: BodyId, definition: BlendFeature): List<Edge>? {
        val sides = filletWalls(id, definition) ?: return null
        val each = sides.map { (edge, side) -> carriedTo(body, edge, side) ?: between(body, edge, side) }
        return each.filterNotNull().takeIf { it.size == each.size }?.flatten()?.distinct()
    }

    /** Where a move carried the edges [reference] names beside [side]: all of them, or the one that lay nearest its point. */
    private fun carriedTo(body: Body, reference: EdgeReference, side: FaceName): List<Edge>? {
        val moved = paths.carried[side]?.takeIf { edges -> edges.all { body.facesOn(it.top).size == 2 } } ?: return null
        val named = reference.near?.let { (x, y, z) -> listOf(moved.minBy { it.foot.distanceTo(Vec3(x, y, z)) }) } ?: moved
        return named.map { it.top }
    }

    /** The edges that took the place of the ones [reference] names: all of them, or the piece of a notched rim nearest its point. */
    private fun between(body: Body, reference: EdgeReference, side: FaceName): List<Edge>? {
        val next = paths.continued[side]?.takeIf { it.isNotEmpty() } ?: return null
        val groups = next.map { Blends.edgesBetween(body, side, it) }
        if (groups.any { it.isEmpty() }) return null
        val edges = groups.flatten().distinct()
        val near = reference.near?.let { (x, y, z) -> Vec3(x, y, z) } ?: return edges
        // The closed face left the piece's place across it, so the point still lies beside the piece, not past its end.
        val piece = edges.minBy { it.distanceTo(near) }
        val ends = min(near.distanceTo(piece.startVertex.position), near.distanceTo(piece.endVertex.position))
        return listOf(piece).takeIf { next.size == 1 && (piece.isClosed || piece.distanceTo(near) < ends) }
    }

    private fun picked(id: BodyId, definition: BlendFeature) = (definition.on.isEmpty() || id in definition.on) &&
        definition.faces.isEmpty() && definition.chains.isEmpty() && definition.bodies.isEmpty()

    fun appliesTo(body: Body, id: BodyId, definition: BlendFeature): Boolean {
        val anchored = filletWall(id, definition)?.let { wall ->
            paths.slot?.supports(body, wall) == true || sector?.supports(body, wall) == true ||
                orbit?.supports(body, wall) == true || paths.floor?.supports(body, wall) == true
        }
        return anchored == true || consumed(id, definition) || continuedOn(body, id, definition) != null
    }

    fun consumed(id: BodyId, definition: BlendFeature): Boolean =
        (picked(id, definition) && definition.edges.isNotEmpty() && definition.edges.all { wall(it) in walls }) ||
            filletWall(id, definition)?.let { paths.continued[it]?.isEmpty() } == true

    fun crossed(definition: BlendFeature, radius: Double): FaceName? {
        if (definition.shape != BlendShape.FILLET) return null
        val side = definition.edges.singleOrNull()?.let(::wall) ?: return null
        return contacts[side]?.takeIf { it.reaches(radius) }?.next
    }

    private fun wall(edge: EdgeReference): FaceName? {
        val a = FaceName(edge.first.value)
        val b = FaceName(edge.second.value)
        return when (face) {
            a -> b
            b -> a
            else -> null
        }
    }
}

/** This solid as the move of the one face answering to [name] that made [made] started from it ([startOfMoving]). */
private fun Body.startOf(name: FaceName, made: Body, tolerance: Tolerance): Body =
    facesAnswering(name).singleOrNull()?.let { startOfMoving(it.name, made, tolerance) } ?: this

// A blend on a closed rim has no edge to trim until the face move exposes that rim again.
internal fun Volume.afterMove(from: Body, move: FaceMoveFeature, distance: Double, tolerance: Tolerance): Volume {
    val name = move.faces.singleOrNull()?.let { FaceName(it.value) } ?: return this
    val before = from.startOf(name, solid, tolerance)
    val picked = before.facesAnswering(name).singleOrNull() ?: return this
    val surface = picked.surface as? Cylinder
    val reachesAxis = surface != null && !picked.forward && distance >= surface.radius - tolerance.linear
    val orbit = if (move.rotations.isEmpty() && move.locations.isEmpty() && distance > tolerance.linear) {
        InterruptedRim.closed(before, solid, picked, distance, tolerance)
    } else {
        null
    }
    return when {
        solid.faceNamed(name) != null -> carriedAlong(before, picked, orbit, tolerance = tolerance)
        reachesAxis -> {
            val walls = before.facesBeside(picked).mapTo(mutableSetOf()) { it.name }
            afterClosure(ClosedRim(name, walls, grooveContacts(before, picked, tolerance)))
        }
        solid.facesAnswering(name).isNotEmpty() -> carriedAlong(before, picked, orbit, tolerance = tolerance)
        else -> afterRemoval(before, picked, name, emptySet(), tolerance, orbit)
    }
}

// An edge shared by two erased faces cannot be rebound to a surviving wall of the recess.
internal fun Volume.afterShift(from: Body, location: FaceLocation, tolerance: Tolerance): Volume {
    val name = FaceName(location.face.value)
    if (solid === from) return this
    val before = from.startOf(name, solid, tolerance)
    val picked = before.facesAnswering(name).singleOrNull()?.takeIf { it.surface is Plane } ?: return this
    val slot = RefilledSlot.of(before, solid, picked, tolerance)
    return when {
        slot != null -> afterClosure(ClosedRim(name, emptySet(), emptyMap(), RimPaths(slot = slot)))
        solid.facesAnswering(name).isNotEmpty() ->
            carriedAlong(before, picked, null, RaisedFloor.of(before, solid, picked, tolerance), tolerance)
        else -> {
            val gone = before.facesBeside(picked).mapNotNullTo(mutableSetOf()) { wall ->
                wall.name.takeIf { solid.facesAnswering(it).isEmpty() }
            }
            afterRemoval(before, picked, name, gone, tolerance)
        }
    }
}

private fun Volume.afterRemoval(
    before: Body,
    picked: Face,
    name: FaceName,
    gone: Set<FaceName>,
    tolerance: Tolerance,
    orbit: InterruptedRim? = null,
): Volume {
    val paths = changedRims(before, solid, picked, tolerance)
    val sector = SectorSupport.of(before, solid, picked, tolerance)
    val vanished = if (picked.surface !is Plane && sector == null && orbit == null) {
        before.facesBeside(picked).mapNotNullTo(LinkedHashSet()) { wall ->
            wall.name.takeIf { it !in paths && solid.facesAnswering(it).isNotEmpty() }
        }
    } else {
        emptySet()
    }
    val allGone = gone + vanished
    val supported = sector != null || orbit != null
    if (allGone.isEmpty() && paths.isEmpty() && !supported) return this
    return afterClosure(ClosedRim(name, allGone, emptyMap(), RimPaths(paths), sector, orbit))
}

private fun Volume.carriedAlong(
    before: Body,
    picked: Face,
    orbit: InterruptedRim?,
    raised: RaisedFloor? = null,
    tolerance: Tolerance = Tolerance.DEFAULT,
): Volume {
    val surviving = solid.facesAnswering(picked.name).filter { it !== picked }
    if (surviving.isEmpty()) return this
    val paths = LinkedHashMap<FaceName, List<MovedEdge>>()
    for (now in surviving) {
        for ((wall, edges) in movedRims(before, solid, picked, now)) {
            paths[wall] = (paths[wall].orEmpty() + edges).distinct()
        }
        for ((wall, edges) in rimsPast(before, solid, picked, now)) paths.getOrPut(wall) { edges }
    }
    val goneWalls = LinkedHashSet<FaceName>()
    for (wall in before.facesBeside(picked)) {
        if (solid.facesAnswering(wall.name).isNotEmpty()) continue
        val next = changedRims(before, solid, wall, tolerance)[picked.name]
        val edges = next.orEmpty().flatMap { after ->
            surviving.flatMap { now -> Blends.edgesBetween(solid, now.name, after) }
        }.distinct()
        if (edges.isNotEmpty()) {
            paths[wall.name] = edges.map { MovedEdge(it, it) }
        } else {
            goneWalls += wall.name
        }
    }
    val unchanged = paths.isEmpty() && goneWalls.isEmpty()
    if (unchanged && orbit == null && raised == null) return this
    val carried = RimPaths(carried = paths, floor = raised)
    return afterClosure(ClosedRim(picked.name, goneWalls, emptyMap(), carried, orbit = orbit))
}
