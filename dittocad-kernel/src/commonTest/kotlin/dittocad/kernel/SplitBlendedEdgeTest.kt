package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edge a file splits in two where nothing else meets it, as STEP files split a round rim into halves: only the edge's
 * own two faces meet at the split, so it is no corner. A fillet or chamfer of both pieces runs on through the split as
 * it runs along the edge whole, and makes the solid the whole edge's blend makes, for every kind of edge.
 */
class SplitBlendedEdgeTest {
    @Test
    fun aFilletRunsThroughASplitInAStraightEdge() = assertRunsThrough(block, blockTop, Blend.FILLET)

    @Test
    fun aChamferRunsThroughASplitInAStraightEdge() = assertRunsThrough(block, blockTop, Blend.CHAMFER)

    @Test
    fun aFilletRunsThroughTheSplitsOfARoundRim() = assertRunsThrough(post, postRim, Blend.FILLET)

    @Test
    fun aChamferRunsThroughTheSplitsOfARoundRim() = assertRunsThrough(post, postRim, Blend.CHAMFER)

    @Test
    fun aFilletRunsThroughTheSplitsOfASlantedCutsRim() = assertRunsThrough(slanted, slantedRim, Blend.FILLET)

    @Test
    fun aChamferRunsThroughTheSplitsOfASlantedCutsRim() = assertRunsThrough(slanted, slantedRim, Blend.CHAMFER)

    /**
     * The ball rolled along each piece of a split edge finds the meeting of the two faces' offsets the first piece's
     * worked out: one meeting for all the pieces, as for the edge whole. Each piece's ball met them again over a box
     * about its own piece before, as the eight pieces of a half shaft's rim did, each time walking the same curve.
     */
    @Test
    fun theBallsAlongASplitEdgesPiecesMeetTheFacesOffsetsOnce() {
        val split = slanted.splitAt(slantedRim(slanted), SPLITS)
        val pieces = split.edges.filter { it.curve === slantedRim(slanted).curve }
        forgetLately()
        val whole = met { blend(slanted, listOf(slantedRim(slanted)), Blend.FILLET) }
        forgetLately()
        val inPieces = met { blend(split, pieces, Blend.FILLET) }
        assertTrue(inPieces <= whole, "meetings worked out: the edge whole $whole, in ${pieces.size} pieces $inPieces")
    }

    private fun met(work: () -> Unit): Long = TracingWork.meetings.let { before ->
        work()
        TracingWork.meetings - before
    }

    private enum class Blend { FILLET, CHAMFER }

    private fun blend(body: Body, edges: List<Edge>, kind: Blend): Body = when (kind) {
        Blend.FILLET -> Blends.fillet(body, edges, SIZE, "blend")
        Blend.CHAMFER -> Blends.chamfer(body, edges, SIZE, "blend")
    }.let { made ->
        when (made) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> kotlin.test.fail("the ${kind.name.lowercase()} was refused: ${made.failure}")
        }
    }

    /**
     * The blend of [edgeOf]'s edge split at [SPLITS] against the blend of it whole: the same solid,
     * its blend face split alike, for no more search than the pieces' own.
     */
    private fun assertRunsThrough(body: Body, edgeOf: (Body) -> Edge, kind: Blend) {
        val split = body.splitAt(edgeOf(body), SPLITS)
        val pieces = split.edges.filter { it.curve === edgeOf(body).curve }
        assertEquals(SPLITS.size + 1, pieces.size, "pieces of the split edge")
        val (whole, wholeWork) = searched { blend(body, listOf(edgeOf(body)), kind) }
        val (through, throughWork) = searched { blend(split, pieces, kind) }
        // Running through a split costs a cut across the blend there, never a search of the blend's surroundings.
        assertTrue(throughWork <= wholeWork * pieces.size, "cells searched: the edge whole $wholeWork, in pieces $throughWork")
        assertNear(checkedProperties(whole).volume, checkedProperties(through).volume, what = "the volume blended through the splits:")
        assertEquals(whole.faces.size + SPLITS.size, through.faces.size, "faces, a blend face along each piece")
    }

    private fun <T> searched(work: () -> T): Pair<T, Long> = TracingWork.cells.let { before -> work() to TracingWork.cells - before }

    /** This body with [edge] split at each of [fractions] along it. */
    private fun Body.splitAt(edge: Edge, fractions: List<Double>): Body {
        val at = fractions.map { edge.start + (edge.end - edge.start) * it }
        val vertices = listOf(edge.startVertex) + at.map { Vertex(edge.curve.point(it)) } + edge.endVertex
        val bounds = listOf(edge.start) + at + edge.end
        val pieces = bounds.indices.drop(1).map { i -> Edge(edge.curve, bounds[i - 1], bounds[i], vertices[i - 1], vertices[i]) }
        return Body(
            faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                when {
                                    use.edge !== edge -> listOf(use)
                                    use.forward -> pieces.map { Coedge(it, true) }
                                    else -> pieces.asReversed().map { Coedge(it, false) }
                                }
                            },
                        )
                    },
                )
            },
        )
    }

    private val block = box(40.0, 20.0, 10.0)
    private val blockTop = { body: Body ->
        body.edges.single { edge -> edge.midpoint.let { abs(it.z - 10.0) + abs(it.y) < 1e-9 && abs(it.x - 20.0) < 1e-9 } }
    }

    private val post = cylinder(10.0, 20.0)
    private val postRim = { body: Body -> body.edges.single { it.isClosed && abs(it.midpoint.z - 20.0) < 1e-9 } }

    /** A post cut off by a plane leaning [LEAN] radians: its top rim is an ellipse between the post's side and the cut. */
    private val slanted: Body = Booleans.subtract(
        cylinder(10.0, 40.0),
        Solids.box(
            Vec3(80.0, 80.0, 40.0),
            "cutter",
            Frame(Vec3(-40.0 * cos(LEAN), -40.0, 25.0 - 40.0 * sin(LEAN)), Vec3(cos(LEAN), 0.0, sin(LEAN)), Vec3.Y),
        ).orThrow(),
    ).orThrow()
    private val slantedRim = { body: Body -> body.edges.single { it.isClosed && it.midpoint.z > 10.0 } }

    private companion object {
        const val SIZE = 2.0
        const val LEAN = 0.35
        val SPLITS = listOf(0.3, 0.7)
    }
}
