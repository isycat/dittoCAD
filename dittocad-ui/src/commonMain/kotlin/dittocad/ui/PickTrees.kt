// It finds keys on solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.VertexKey

/**
 * What a body's edges and vertices found again changed from those of the body drawn before in its place: the edges of
 * that body [gone], those [come] in their place, and the vertices [named] anew.
 */
internal class Changed(val gone: List<Pickables.Drawn>, val come: List<Pickables.Drawn>, val named: Collection<VertexKey>)

/** The pieces of [edges], each from one point an edge is drawn through to the next, in a tree that holds for every view. */
internal class PieceRun(val edges: List<Pickables.Drawn>) {
    val tree = SightTree.ofPieces(Lines(edges))

    // Where each edge's pieces start among all of them, and past the last: one entry per edge, never one per piece.
    private val firstPieces: IntArray = IntArray(edges.size + 1).also { starts ->
        var at = 0
        edges.forEachIndexed { index, drawn ->
            starts[index] = at
            at += maxOf(0, drawn.points.size - 1)
        }
        starts[edges.size] = at
    }

    /** The edge piece [piece] is of. */
    fun edgeOf(piece: Int): Pickables.Drawn = edges[edgeIndexOf(piece)]

    /** The index in its edge's points of the point piece [piece] starts at. */
    fun startOf(piece: Int): Int = piece - firstPieces[edgeIndexOf(piece)]

    // The edge holding piece [piece]: the last whose pieces start at or before it, of those with pieces.
    private fun edgeIndexOf(piece: Int): Int {
        val found = firstPieces.asList().binarySearch(piece, 0, edges.size)
        if (found < 0) return -found - 2
        var edge = found
        while (firstPieces[edge + 1] == piece) edge++
        return edge
    }
}

/**
 * A body's edges' pieces in trees: those of [base], made for a body drawn before in its place, but for the edges [gone]
 * from it since, and those [come] since in a small tree of their own. A step of an edit bounds the few edges it changes,
 * not every edge of the body (a chamfer on a plate of 247 faces bounded all 591 of its edges at each step, 2026-11-24).
 */
internal class EdgePieces(private val base: PieceRun, private val gone: Set<Pickables.Drawn>, private val come: PieceRun?) {
    val runs: List<PieceRun> = listOfNotNull(base, come)

    /** Whether [drawn], found in [run], is drawn now. */
    fun drawn(run: PieceRun, drawn: Pickables.Drawn): Boolean = run !== base || drawn !in gone

    /** These for the body drawn next in its place, its [edges] [changed] from these: all bounded anew once many are. */
    fun next(edges: List<Pickables.Drawn>, changed: Changed): EdgePieces {
        val before = come?.edges.orEmpty()
        val cameBefore = before.toHashSet()
        val dropped = changed.gone.toHashSet()
        val nowGone = gone + changed.gone.filterNot { it in cameBefore }
        val nowCome = before.filterNot { it in dropped } + changed.come
        return if (nowGone.size + nowCome.size > base.edges.size / CHANGED_SHARE) {
            whole(edges)
        } else {
            EdgePieces(base, nowGone, nowCome.takeIf { it.isNotEmpty() }?.let(::PieceRun))
        }
    }

    companion object {
        /** All of [edges] bounded. */
        fun whole(edges: List<Pickables.Drawn>) = EdgePieces(PieceRun(edges), emptySet(), null)
    }
}

/** The vertices [keys] in a tree that holds for every view. */
internal class CornerRun(val keys: List<VertexKey>) {
    val tree = SightTree.ofPoints(Positions(keys))
}

/**
 * A body's vertices in trees: those of [base], made for a body drawn before in its place, [held] by their keys, each
 * there while the body still has it, and those [come] since in a small tree of their own.
 */
internal class CornerPoints(private val base: CornerRun, private val held: Set<VertexKey>, private val come: CornerRun?) {
    val runs: List<CornerRun> = listOfNotNull(base, come)

    /** These for the body drawn next in its place, with [vertices] [changed] from these: all anew once many are. */
    fun next(vertices: Map<VertexKey, List<FaceKey>>, changed: Changed): CornerPoints {
        val nowCome = (come?.keys.orEmpty().filter { it in vertices } + changed.named.filterNot { it in held }).distinct()
        // Every vertex of the body is held by the base or has come since: those of the base gone are the rest.
        val gone = base.keys.size - (vertices.size - nowCome.size)
        return if (gone + nowCome.size > base.keys.size / CHANGED_SHARE) {
            whole(vertices)
        } else {
            CornerPoints(base, held, nowCome.takeIf { it.isNotEmpty() }?.let(::CornerRun))
        }
    }

    companion object {
        /** All of [vertices] bounded. */
        fun whole(vertices: Map<VertexKey, List<FaceKey>>) = CornerPoints(CornerRun(vertices.keys.toList()), vertices.keys, null)
    }
}

/** Where each vertex of [keys] is, read through, never copied. */
private class Positions(private val keys: List<VertexKey>) : AbstractList<Vec3>() {
    override val size: Int get() = keys.size

    override fun get(index: Int): Vec3 = keys[index].vertex.position
}

/** The points each edge of [edges] is drawn through, read through, never copied. */
private class Lines(private val edges: List<Pickables.Drawn>) : AbstractList<List<Vec3>>() {
    override val size: Int get() = edges.size

    override fun get(index: Int): List<Vec3> = edges[index].points
}

// The share of a body's edges or vertices bounded before that may have changed before all are bounded anew.
private const val CHANGED_SHARE = 4
