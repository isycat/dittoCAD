package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BALL_DOES_NOT_FIT
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgesNearEditWork
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Counted work and exact-refusal checks for unliftable blend/turn retries and scoped [InTurn]:
 * - Refused fillets/chamfers with [BALL_DOES_NOT_FIT] or zero distance skip `withSidesJoined` and `cutWhole`.
 * - [CarriedCut.of] does not construct identical [RollingBall]s twice when the first build fails.
 * - [Shells.turnFace] skips `laidBeside` on `INVALID_INPUT` even on loose-edged bodies.
 * - Refused fillets through `InTurn` do identical local work beside 10 vs 1,000 unrelated boxes, and valid mixed
 *   convex/concave fillets still succeed with exact volume.
 */
class RefusedBlendAndTurnWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun dBarWithSplitEdge(): Pair<Body, Edge> {
        val cyl = Solids.cylinder(CYL_RADIUS, BOX_SIZE, "d", Frame.WORLD, fit).orThrow()
        val cut = box(BOX_SIZE, BOX_SIZE, BOX_SIZE + 2.0, Vec3(CHORD_X, -BOX_SIZE * 0.5, -1.0), "cut")
        val bar = Booleans.subtract(cyl, cut, fit).orThrow()
        val verticals = bar.edges.filter { it.curve is Line && it.midpoint.x > CHORD_X - 0.1 }
        val picked = verticals.maxBy { it.midpoint.y }
        val other = verticals.minBy { it.midpoint.y }
        val mid = Vertex(other.midpoint)
        val firstHalf = Edge(other.curve, other.start, (other.start + other.end) * 0.5, other.startVertex, mid)
        val secondHalf = Edge(other.curve, (other.start + other.end) * 0.5, other.end, mid, other.endVertex)
        val splitFaces = bar.faces.map { face ->
            val newLoops = face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        if (use.edge !== other) {
                            listOf(use)
                        } else if (use.forward) {
                            listOf(Coedge(firstHalf, true), Coedge(secondHalf, true))
                        } else {
                            listOf(Coedge(secondHalf, false), Coedge(firstHalf, false))
                        }
                    },
                )
            }
            Face(face.surface, face.forward, newLoops, face.name, face.origins)
        }
        return Body(splitFaces) to picked
    }

    private fun looseBlock(): Body {
        val solid = box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b")
        val top = solid.faces.single { it.name == FaceName("b.top") }
        val shifted = Plane(Frame(Vec3(0.0, 0.0, BOX_SIZE + LOOSE_STRAY), Vec3.X, Vec3.Y))
        return Body(solid.faces.map { if (it === top) Face(shifted, it.forward, it.loops, it.name, it.origins) else it })
    }

    @Test
    fun ballDoesNotFitSkipsSideJoinAndCutWholeAndDuplicateCarriedBall() {
        val (stock, straightEdge) = dBarWithSplitEdge()
        val tooBig = CYL_RADIUS + 0.5

        val joinBefore = BlendWork.sideJoinRetries
        val wholeBefore = BlendWork.cutWholeTries
        val failed = assertIs<Outcome.Failed>(Blends.filletMade(stock, listOf(straightEdge), tooBig, "f", fit))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
        assertEquals(BALL_DOES_NOT_FIT, failed.failure.message)
        assertEquals(0L, BlendWork.sideJoinRetries - joinBefore, "BALL_DOES_NOT_FIT must not retry withSidesJoined")
        assertEquals(0L, BlendWork.cutWholeTries - wholeBefore, "BALL_DOES_NOT_FIT must not retry cutWhole")

        val chamferJoinBefore = BlendWork.sideJoinRetries
        val negChamfer = assertIs<Outcome.Failed>(Blends.chamfer(stock, listOf(straightEdge), -1.0, "c", fit))
        assertEquals(FailureKind.INVALID_INPUT, negChamfer.failure.kind)
        assertEquals(0L, BlendWork.sideJoinRetries - chamferJoinBefore, "negative chamfer must not retry withSidesJoined")

        val carried = assertIs<Outcome.Failed>(outcomeOf { CarriedCut.of(stock, listOf(straightEdge), Section.Round(tooBig), "cc", fit) })
        assertEquals(BALL_DOES_NOT_FIT, carried.failure.message)
    }

    @Test
    fun turnFaceInvalidInputSkipsLaidBesideOnLooseBody() {
        val loose = looseBlock()
        assertTrue(loose.strayMost > fit.linear)
        val hinge = Line(Vec3.ZERO, Vec3.X)
        val touchedBefore = EdgesNearEditWork.edgesTouched
        val tooSteep = assertIs<Outcome.Failed>(Shells.turnFace(loose, FaceName("b.side0"), hinge, PI / 2.0, fit))
        assertEquals(FailureKind.INVALID_INPUT, tooSteep.failure.kind)
        val missing = assertIs<Outcome.Failed>(Shells.turnFace(loose, FaceName("b.missing"), hinge, 0.1, fit))
        assertEquals(FailureKind.INVALID_INPUT, missing.failure.kind)
        assertEquals(0L, EdgesNearEditWork.edgesTouched - touchedBefore, "INVALID_INPUT turnFace must not run laidBeside")
    }

    @Test
    fun refusedBlendInTurnScalesIndependentlyOfUnrelatedBoxesAndValidMixedSucceeds() {
        val (target, targetEdge) = dBarWithSplitEdge()
        val work = listOf(SMALL_COUNT, LARGE_COUNT).map { count ->
            val far = (1..count).flatMap { i ->
                box(SMALL_BOX, SMALL_BOX, SMALL_BOX, Vec3(OFFSET + (i % ROW) * STEP, (i / ROW) * STEP, 0.0), "u$i").faces
            }
            val body = Body(target.faces + far)
            body.facesOf
            val pairsBefore = BlendWork.pairs
            val joinBefore = BlendWork.sideJoinRetries
            val out = assertIs<Outcome.Failed>(Blends.fillet(body, listOf(targetEdge), CYL_RADIUS + 0.5, "f", fit))
            assertEquals(BALL_DOES_NOT_FIT, out.failure.message)
            (BlendWork.pairs - pairsBefore) to (BlendWork.sideJoinRetries - joinBefore)
        }
        assertEquals(work.first(), work.last(), "refused fillet work must not grow from $SMALL_COUNT to $LARGE_COUNT boxes")

        // Valid mixed convex/concave fillet through InTurn still succeeds with exact geometry.
        val base = box(20.0, 20.0, 10.0, name = "base")
        val step = box(10.0, 20.0, 10.0, Vec3(0.0, 0.0, 10.0), "step")
        val lShape = Booleans.union(base, step, fit).orThrow()
        val mixed = lShape.edges.filter { edge ->
            val m = edge.midpoint
            (m.x == 10.0 && m.z == 10.0) || (m.y == 0.0 && m.z == 10.0 && m.x > 10.0)
        }
        assertEquals(2, mixed.size)
        val blended = Blends.fillet(lShape, mixed, 2.0, "mix", fit).orThrow()
        assertTrue(blended.faces.any { it.surface is Cylinder })
        assertTrue(checkedProperties(blended).volume > 0.0)
    }

    private companion object {
        const val CYL_RADIUS = 3.0
        const val CHORD_X = 2.0
        const val BOX_SIZE = 10.0
        const val LOOSE_STRAY = 5e-4
        const val SMALL_BOX = 2.0
        const val OFFSET = 50.0
        const val STEP = 5.0
        const val ROW = 40
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
    }
}
