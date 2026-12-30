package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.WorkCounted
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesHoldingMeeting

/** A fitted fillet at its original size, sewn to its original supports where the perimeter still fits exactly. */
internal fun Body.restoreFittedRounds(source: Body, chain: List<Round>, tolerance: Tolerance): Body? {
    if (chain.none { source.faceCalled(it.face)?.fitted == true }) return null
    val fillets = (
        chain.map {
            it.face
        } + chain.flatMap { it.chain }
        ).distinct().map { source.facesCalled(it).singleOrNull() ?: return null }
    if (!bounded || fillets.any { faceCalled(it.name) != null }) return null
    val pairs = chain.flatMap { it.pairs() }.toSet()
    val sides = pairs.flatMapTo(LinkedHashSet()) { listOf(it.first, it.second) }
    val supports = supportsKept(source, sides) ?: return null
    val old = supports.map { it.second } + fillets
    if (!sameBorder(old, supports.map { it.first }, pairs) || !unobstructed(source, fillets, sides, tolerance)) return null
    val restored = carriedBody(this, supports.associate { (now, before) -> now to listOf(before) }, fillets)
    return restored.takeIf { BodyCheck.soundSince(it, listOf(this, source), tolerance) }
}

/** The faces called [names] here and in [source], each on the same surface in both; null where one is not. */
private fun Body.supportsKept(source: Body, names: Set<FaceName>): List<Pair<Face, Face>>? = names.map { name ->
    val old = source.facesCalled(name).singleOrNull() ?: return null
    val now = facesCalled(name).singleOrNull() ?: return null
    if (!now.sameSupport(old) || now.forward != old.forward) return null
    now to old
}

// Opposite coedges cancel, including the two uses of a seam on a single face.
private fun sameBorder(original: List<Face>, sharp: List<Face>, pairs: Set<Pair<FaceName, FaceName>>): Boolean {
    fun owners(faces: List<Face>) = faces.flatMap { face -> face.loops.flatMap { it.coedges }.map { it to face.name } }.toMap()
    val before = owners(original)
    val after = owners(sharp)
    fun border(uses: Set<Coedge>) = uses.filterTo(LinkedHashSet()) { it.reversed() !in uses }
    if (border(before.keys) != border(after.keys)) return false
    val junctions = before.keys.filter { it.reversed() in before }.groupBy { before[it] to before[it.reversed()] }
    val added = after.filterKeys { it !in before }
    return added.isNotEmpty() && added.all { (use, a) ->
        val b = after[use.reversed()] ?: return false
        (a to b) in pairs || (b to a) in pairs || junctions[a to b].orEmpty().any { use.extends(it) }
    }
}

// Sharpening a rim can extend a straight junction between two supports to the restored corner.
private fun Coedge.extends(old: Coedge): Boolean {
    if (edge.curve !is Line || old.edge.curve !is Line) return false
    val direction = endVertex.position - startVertex.position
    val along = old.endVertex.position - old.startVertex.position
    return (direction dot along) > 0.0 && edge.distanceTo(old.startVertex.position) <= Tolerance.DEFAULT.linear &&
        edge.distanceTo(old.endVertex.position) <= Tolerance.DEFAULT.linear
}

// The difference of the radial vectors is affine, so its norm on the patch is bounded by the box corners.
private fun Face.sameSupport(old: Face): Boolean {
    if (surface == old.surface) return true
    val now = surface as? Cylinder ?: return false
    val before = old.surface as? Cylinder ?: return false
    if (now.radius != before.radius) return false
    fun Cylinder.radial(point: Vec3): Vec3 {
        val offset = point - frame.origin
        return offset - frame.z * (offset dot frame.z)
    }
    return old.bounds.corners.all { now.radial(it).distanceTo(before.radial(it)) <= Tolerance.DEFAULT.linear }
}

private val Face.fitted: Boolean get() = surface is BSplineSurface || surface is OffsetSurface

internal val fittedNeighbours = WorkCounted()

private fun Body.unobstructed(source: Body, fillets: List<Face>, sides: Set<FaceName>, tolerance: Tolerance): Boolean =
    fillets.flatMapTo(LinkedHashSet()) { facesHoldingMeeting(it.extent, tolerance.linear) }.all { now ->
        fittedNeighbours.add()
        val was = source.faceCalled(now.name)
        now.name in sides || now === was ||
            (was != null && now.forward == was.forward && now.surface == was.surface && now.loops == was.loops)
    }
