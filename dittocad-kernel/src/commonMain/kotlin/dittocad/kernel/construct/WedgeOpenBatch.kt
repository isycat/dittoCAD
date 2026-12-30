package dittocad.kernel.construct

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * Subtracts [openings] from [wedge], packing pairwise strictly 3D-disjoint openings into a single compound cut via a
 * [BoxTree] index and exact separating-plane checks on ruled surfaces. Touching or overlapping openings are placed in
 * separate batches and cut sequentially; any failed compound cut falls back to sequential subtraction.
 */
internal fun subtractOpenings(wedge: Body, openings: List<Body>, tolerance: Tolerance, work: WedgeWork): Body {
    val live = openings.filter { !it.isEmpty && it.bounds.overlaps(wedge.bounds, Booleans.reachOf(wedge, it, tolerance)) }
    if (live.isEmpty()) return wedge
    if (live.size == 1) return work.boolean(BooleanKind.SUBTRACTION, wedge, live.single(), tolerance)
    val margin = live.maxOf { Booleans.reachOf(wedge, it, tolerance) }
    val batches = disjointBatches(live, margin, tolerance)
    return batches.fold(wedge) { left, batch -> subtractBatch(left, batch, margin, tolerance, work) }
}

private fun subtractBatch(left: Body, batch: List<Body>, margin: Double, tolerance: Tolerance, work: WedgeWork): Body {
    if (left.isEmpty) return left
    val active = batch.filter { it.bounds.overlaps(left.bounds, margin) }
    if (active.isEmpty()) return left
    if (active.size == 1) return work.boolean(BooleanKind.SUBTRACTION, left, active.single(), tolerance)
    val renamed = active.mapIndexed { index, part -> uniqueCoverFaces(part, index, left, margin) }
    return work.subtractCompound(left, renamed, tolerance).orNull()
        ?: active.fold(left) { cur, part ->
            if (cur.isEmpty) cur else work.boolean(BooleanKind.SUBTRACTION, cur, part, tolerance)
        }
}

private fun uniqueCoverFaces(part: Body, index: Int, target: Body, margin: Double): Body {
    val prefix = "$COVER_NAME."
    var changed = false
    val faces = part.faces.map { face ->
        if (face.name.value.startsWith(prefix) && !face.bounds.overlaps(target.bounds, margin)) {
            changed = true
            val suffix = face.name.value.removePrefix(prefix)
            Face(face.surface, face.forward, face.loops, FaceName("$COVER_NAME#$index.$suffix"), face.origins)
        } else {
            face
        }
    }
    return if (changed) Body(faces) else part
}

internal fun disjointBatches(openings: List<Body>, margin: Double, tolerance: Tolerance): List<List<Body>> {
    val boxes = openings.map { it.bounds }
    val tree = BoxTree(boxes)
    val nameOwners = LinkedHashMap<FaceName, MutableList<Int>>()
    val hulls = arrayOfNulls<RuledHull>(openings.size)
    val batchOf = IntArray(openings.size) { -1 }
    val batches = ArrayList<ArrayList<Body>>()
    fun hullOf(index: Int): RuledHull = hulls[index] ?: RuledHull(openings[index], tolerance).also { hulls[index] = it }

    for (i in openings.indices) {
        stillWanted()
        val blocked = LinkedHashSet<Int>()
        recordNameConflicts(openings[i], i, nameOwners, batchOf, blocked)
        for (j in tree.overlapping(boxes[i], margin)) {
            if (j < i && batchOf[j] !in blocked && !separated(hullOf(i), hullOf(j), margin)) blocked += batchOf[j]
        }
        val chosen = firstFreeSlot(blocked)
        batchOf[i] = chosen
        if (chosen == batches.size) batches.add(ArrayList())
        batches[chosen] += openings[i]
    }
    return batches
}

private fun recordNameConflicts(
    opening: Body,
    index: Int,
    nameOwners: MutableMap<FaceName, MutableList<Int>>,
    batchOf: IntArray,
    blocked: MutableSet<Int>,
) {
    val coverPrefix = "$COVER_NAME."
    for (face in opening.faces) {
        if (!face.name.value.startsWith(coverPrefix)) {
            val owners = nameOwners.getOrPut(face.name) { ArrayList(1) }
            for (owner in owners) blocked += batchOf[owner]
            owners += index
        }
    }
}

private fun firstFreeSlot(blocked: Set<Int>): Int {
    var slot = 0
    while (slot in blocked) slot++
    return slot
}

/**
 * Exact 3D projection helper for a solid whose faces are all ruled analytic surfaces ([Plane], [Cylinder], [Cone]):
 * every point of such a face lies on a straight segment between boundary edges, so its extrema along any unit axis
 * occur on its vertices or boundary curves' [outermost] points.
 */
private class RuledHull(body: Body, tolerance: Tolerance) {
    val ruled: Boolean = body.faces.all { it.surface is Plane || it.surface is Cylinder || it.surface is Cone }
    val center: Vec3 = body.bounds.center
    private val vertices: List<Vec3> = body.vertices.map { it.position }
    private val curvedEdges = body.edges.filter { it.curve !is Line }
    val axes: List<Vec3> = candidateAxes(body, tolerance)

    fun span(axis: Vec3): Pair<Double, Double> {
        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        for (p in vertices) {
            val d = p dot axis
            lo = minOf(lo, d)
            hi = maxOf(hi, d)
        }
        if (curvedEdges.isEmpty()) return lo to hi
        val dirs = listOf(axis, -axis)
        for (edge in curvedEdges) {
            for (t in edge.curve.outermost(dirs, edge.start, edge.end)) {
                val d = edge.curve.point(t) dot axis
                lo = minOf(lo, d)
                hi = maxOf(hi, d)
            }
        }
        return lo to hi
    }

    private fun candidateAxes(body: Body, tolerance: Tolerance): List<Vec3> {
        if (!ruled) return emptyList()
        val found = ArrayList<Vec3>()
        fun addUnique(v: Vec3) {
            val len = v.length
            if (len <= tolerance.angular) return
            val unit = v * (1.0 / len)
            if (found.none { (it cross unit).length <= tolerance.angular }) found += unit
        }
        val planes = body.faces.mapNotNull { (it.surface as? Plane)?.frame?.z }
        planes.forEach(::addUnique)
        val cylAxes = body.faces.mapNotNull { (it.surface as? Cylinder)?.frame?.z }
        for (cylAxis in cylAxes) {
            for (planeNormal in planes) addUnique(planeNormal cross cylAxis)
        }
        return found
    }
}

private fun separated(a: RuledHull, b: RuledHull, margin: Double): Boolean {
    if (!a.ruled || !b.ruled) return false
    val delta = b.center - a.center
    if (delta.length > margin && clears(a, b, delta.normalized(), margin)) return true
    return a.axes.any { clears(a, b, it, margin) } || b.axes.any { clears(a, b, it, margin) }
}

private fun clears(a: RuledHull, b: RuledHull, axis: Vec3, margin: Double): Boolean {
    val (aLo, aHi) = a.span(axis)
    val (bLo, bHi) = b.span(axis)
    return aHi + margin < bLo || bHi + margin < aLo
}
