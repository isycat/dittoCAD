package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops

/**
 * This body, made of [before] by taking fillets off, with the folds of its faces' outlines closed: where a loop runs
 * out along one edge and back along another that lies on it, each beside another face, the face has no width there, and
 * those two faces meet along the edge instead. Fillets either side of a groove that end past its bottom, on a face the
 * groove cuts in two, leave one on the groove's wall where they come off.
 */
internal fun Body.withoutFolds(before: Body, tolerance: Tolerance): Body = generateSequence(this) { it.unfolded(before, tolerance) }.last()

/** This body with its first fold on a face [before] does not hold closed; null where it has none. */
private fun Body.unfolded(before: Body, tolerance: Tolerance): Body? =
    facesSince(before).asSequence().flatMap { face -> foldsOf(face, tolerance) }.firstOrNull()?.closed(tolerance)

private fun Body.foldsOf(face: Face, tolerance: Tolerance): List<OutlineFold> =
    face.loops.flatMap { loop -> loop.coedges.indices.mapNotNull { at -> foldAt(face, loop, at, tolerance) } }

/**
 * This body, made of [before] by taking fillets off, with the faces on one surface that only now meet made one: the
 * two parts of a face a filleted groove cut through, where the groove's sharp bottom ends short of its far edge.
 */
internal fun Body.withMetFacesJoined(before: Body, tolerance: Tolerance): Body {
    val changed = facesSince(before)
    val met = { a: Face, b: Face -> before.faceCalled(a.name)?.let { was -> before.facesBeside(was).none { it.name == b.name } } == true }
    val placed = Simplifier(tolerance, across = met, bySurface = true).mergeFacesPlaced(changed)
    if (placed.all { (at, made) -> made.singleOrNull() === changed[at] }) return this
    val made = placed.associate { (at, joined) -> changed[at] to joined }
    return withFaces(changed.associateWith { made[it].orEmpty() }.filterNot { (face, joined) -> joined.singleOrNull() === face })
}

private fun Body.foldAt(face: Face, loop: Loop, at: Int, tolerance: Tolerance): OutlineFold? {
    val (out, back) = loop.coedges[at] to loop.coedges[(at + 1) % loop.coedges.size]
    val (short, long) = if (out.edge.liesOn(back.edge, tolerance)) out to back else back to out
    if (loop.coedges.size <= 2 || !turnsBack(out, back, tolerance) || !short.edge.liesOn(long.edge, tolerance)) return null
    val beside = listOf(short, long).mapNotNull { use -> facesOn(use.edge).singleOrNull { it !== face } }
    return OutlineFold(this, face, short, long, beside).takeIf { beside.distinct().size == 2 }
}

/** Whether an outline that runs [out] to a corner leaves it [back] the way it came, along another edge. */
private fun turnsBack(out: Coedge, back: Coedge, tolerance: Tolerance): Boolean {
    val open = out.edge !== back.edge && !out.edge.isClosed && !back.edge.isClosed
    val tip = out.endVertex
    return open && leavingAt(out.edge, tip).distanceTo(leavingAt(back.edge, tip)) <= tolerance.angular
}

/** Whether this edge, which shares a corner with [other] and leaves it the same way, runs on it to its own far end. */
private fun Edge.liesOn(other: Edge, tolerance: Tolerance): Boolean =
    listOf(startVertex.position, midpoint, endVertex.position).all { other.distanceTo(it) <= tolerance.linear }

/** The fold of [face] between [short] and [long], the edge that runs on past it, [beside] the faces across each. */
private class OutlineFold(
    private val body: Body,
    private val face: Face,
    private val short: Coedge,
    private val long: Coedge,
    private val beside: List<Face>,
) {
    fun closed(tolerance: Tolerance): Body? {
        val tip = listOf(short.startVertex, short.endVertex).single { it === long.startVertex || it === long.endVertex }
        val foot = if (short.startVertex === tip) short.endVertex else short.startVertex
        val rest = rest(tip, foot, tolerance) ?: return null
        // The way the long edge ran, along the short one and what is left of it.
        val run = listOf(Coedge(short.edge, (short.edge.startVertex === tip) == (long.edge.startVertex === tip))) + rest
        val whole = if (long.edge.startVertex === tip) run else run.reversed()
        val used = { use: Coedge, by: List<Coedge> -> if (use.forward) by else by.reversed().map(Coedge::reversed) }
        val made = mapOf(
            face to face.rewritten { use ->
                when {
                    use.edge === short.edge -> emptyList()
                    use.edge === long.edge -> used(use, rest)
                    else -> listOf(use)
                }
            },
            beside.last() to beside.last().rewritten { use -> if (use.edge === long.edge) used(use, whole) else listOf(use) },
        )
        return body.withFaces(made.mapValues { listOf(it.value) })
    }

    /** What is left of the long edge past [foot], the way it runs; nothing where both edges end there, null where none can be. */
    private fun rest(tip: Vertex, foot: Vertex, tolerance: Tolerance): List<Coedge>? = with(long.edge) {
        val far = if (startVertex === tip) endVertex else startVertex
        if (far === foot) return emptyList()
        val at = passing(foot.position, tolerance.linear)?.takeIf { it > start && it < end } ?: return null
        listOf(Coedge(if (startVertex === tip) Edge(curve, at, end, foot, far) else Edge(curve, start, at, far, foot), true))
    }
}

private fun Face.rewritten(change: (Coedge) -> List<Coedge>): Face =
    withLoops(loops.map { loop -> Loop(loop.coedges.flatMap(change)) }.filter { it.coedges.isNotEmpty() })
