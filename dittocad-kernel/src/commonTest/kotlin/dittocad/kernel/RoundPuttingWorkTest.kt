package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.rolledPast
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.TrieWork
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Putting fillets back, rolling over smaller uprights, short-circuiting hopeless whole-edge hops, and refusing an
 * unliftable resize on a loose body all do work local to the edited edges rather than walking unrelated solids or
 * repeating futile passes.
 */
class RoundPuttingWorkTest {
    private fun boxes(count: Int): Body = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3((index % ROW) * SPACING, (index / ROW) * SPACING, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(SIDE, SIDE, SIDE), "b$index", at).orThrow().faces
        },
    )

    private fun Body.between(a: String, b: String): List<Edge> = Blends.edgesBetween(this, FaceName(a), FaceName(b))

    private fun counted(): List<Long> = listOf(FaceReads.faces, TrieWork.entries, BoxTreeWork.boxes, Booleans.runs)

    @Test
    fun roundPuttingWorkDoesNotGrowWithUnrelatedSolids() {
        fun measure(count: Int): Pair<List<Long>, Double> {
            val plain = boxes(count)
            val edge = plain.between("b0.top", "b0.side0")
            val filleted = Blends.fillet(plain, edge, SMALL_RADIUS, "r").orThrow()
            val roundFace = filleted.faces.first { it.surface is Cylinder && it.name.value.startsWith("r[") }.name
            val sharp = Rounds.sharpAround(filleted, setOf(roundFace), Tolerance.DEFAULT, Rounds.Taken.THESE).orThrow()
            val fullSharp = Rounds.Sharp(sharp.body, listOf(listOf(checkNotNull(Rounds.roundOf(filleted, roundFace)))))
            // Warm once so the solid's own trees and maps are ready before counting.
            fullSharp.rounded(filleted, LARGE_RADIUS, Tolerance.DEFAULT)
            val before = counted()
            val made = fullSharp.rounded(filleted, LARGE_RADIUS, Tolerance.DEFAULT)
            val work = counted().zip(before) { now, was -> now - was }
            assertEquals(filleted.faces.size, made.faces.size, "resized face count kept with $count boxes")
            return work to (checkedProperties(made).volume - checkedProperties(plain).volume)
        }

        val (fewWork, fewDelta) = measure(FEW_BOXES)
        val (manyWork, manyDelta) = measure(MANY_BOXES)
        assertEquals(fewWork, manyWork, "RoundPutting work stays identical from $FEW_BOXES to $MANY_BOXES boxes")
        assertTrue(abs(fewDelta - manyDelta) <= Tolerance.DEFAULT.linear, "resized volume matches: $fewDelta vs $manyDelta")
    }

    @Test
    fun invalidInputResizeOnLooseBodyDoesNotRepeatPassTwo() {
        val block = Solids.box(Vec3(SIDE, SIDE, SIDE), "box").orThrow()
        val edge = block.between("box.top", "box.side0")
        val filleted = Blends.fillet(block, edge, SMALL_RADIUS, "r").orThrow()
        val roundFace = filleted.faces.first { it.surface is Cylinder }.name
        // Shift one unrelated edge slightly off its planes so the solid behaves as a loosely fitted imported body.
        val farEdge = filleted.between("box.bottom", "box.side2").first()
        val line = farEdge.curve as Line
        val drifted = Edge(
            Line(line.origin + Vec3(0.0, 0.0, LOOSE_STRAY), line.direction),
            farEdge.start,
            farEdge.end,
            farEdge.startVertex,
            farEdge.endVertex,
        )
        val loose = Body(
            filleted.faces.map { face ->
                if (farEdge !in face.edges) {
                    face
                } else {
                    Face(
                        face.surface,
                        face.forward,
                        face.loops.map { loop ->
                            Loop(loop.coedges.map { if (it.edge === farEdge) Coedge(drifted, it.forward) else it })
                        },
                        face.name,
                        face.origins,
                    )
                }
            },
        )
        assertTrue(loose.strayMost > Tolerance.DEFAULT.linear, "solid is treated as loosely fitted")
        val closingsBefore = RoundWork.closings
        val outcome = Rounds.resize(loose, setOf(roundFace), TOO_LARGE_RADIUS)
        assertIs<Outcome.Failed>(outcome, "oversized radius is refused")
        assertEquals(1L, RoundWork.closings - closingsBefore, "INVALID_INPUT refusal does not re-run on laidBeside")
    }

    @Test
    fun rolledPastShortCircuitsWhenAnyEdgeLacksSmoothValley() {
        val block = Solids.box(Vec3(SIDE, SIDE, SIDE), "box").orThrow()
        val first = block.between("box.side0", "box.side1")
        val rounded = Blends.fillet(block, first, SMALL_RADIUS, "u").orThrow()
        val withValley = rounded.between("box.top", "box.side0").first()
        val withoutValley = rounded.between("box.bottom", "box.side2").first()
        val ballsBefore = BlendWork.balls
        val hopped = rounded.rolledPast(listOf(withValley, withoutValley), Section.Round(LARGE_RADIUS), "h", Tolerance.DEFAULT) { true }
        assertNull(hopped, "cannot whole-hop when an edge has no smooth valley")
        assertEquals(0L, BlendWork.balls - ballsBefore, "rolledPast builds no RollingBall when an edge lacks a valley")
    }

    @Test
    fun uprightsUnderClustersNearIdenticalUprightRadiiIntoOnePass() {
        fun build(secondRadius: Double): Pair<Body, List<Long>> {
            val block = Solids.box(Vec3(SIDE, SIDE, SIDE), "box").orThrow()
            val u0 = block.between("box.side0", "box.side1")
            val u1 = block.between("box.side1", "box.side2")
            val one = Blends.fillet(block, u0, UPRIGHT_RADIUS, "u0").orThrow()
            val two = Blends.fillet(
                one,
                u1.map { e -> one.edges.first { it.midpoint.distanceTo(e.midpoint) < Tolerance.DEFAULT.linear } },
                secondRadius,
                "u1",
            ).orThrow()
            val topLoop = checkNotNull(two.faceCalled(FaceName("box.top"))).edges
            val before = counted()
            val made = Blends.fillet(two, topLoop, LARGE_RADIUS, "top").orThrow()
            assertTrue(BodyCheck.soundSince(made, listOf(two), Tolerance.DEFAULT), "result is sound")
            return made to counted().zip(before) { now, was -> now - was }
        }

        val (exact, exactWork) = build(UPRIGHT_RADIUS)
        val (jittered, jitteredWork) = build(UPRIGHT_RADIUS + RADIUS_JITTER)
        assertEquals(exactWork, jitteredWork, "near-identical upright radii use one back pass, not two")
        assertTrue(
            abs(checkedProperties(exact).volume - checkedProperties(jittered).volume) <= Tolerance.DEFAULT.linear * VOLUME_SCALE,
            "volumes match",
        )
    }

    private companion object {
        const val SIDE = 10.0
        const val SPACING = 20.0
        const val ROW = 40
        const val FEW_BOXES = 10
        const val MANY_BOXES = 1000
        const val SMALL_RADIUS = 1.0
        const val LARGE_RADIUS = 2.0
        const val UPRIGHT_RADIUS = 0.5
        const val RADIUS_JITTER = 1e-12
        const val TOO_LARGE_RADIUS = 20.0
        const val LOOSE_STRAY = 5e-5
        const val VOLUME_SCALE = 100.0
    }
}
