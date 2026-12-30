package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.MadeUpEndsWork
import dittocad.kernel.blend.hasRoundOf
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ChamferedSlabs
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.PutBackNames
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.RoundedChamfers
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Face-move round checks, chamfer-ride diffing, [MadeUpEnds] caching/short-circuiting, [PutBackNames] memoization,
 * and [UprightsUnder] put-backs all scale with local edited faces rather than unrelated solids in the body.
 */
class PutBackAndEndsWorkTest {
    private fun filletedBoxTemplate(): Body {
        val plain = box(SIDE, SIDE, SIDE, name = "t")
        val edge = Blends.edgesBetween(plain, FaceName("t.top"), FaceName("t.side0"))
        return Blends.fillet(plain, edge, FILLET_RADIUS, "r").orThrow()
    }

    private fun unrelatedFilletedBoxes(template: Body, count: Int): List<Body> = (0 until count).map { index ->
        val at = Vec3(UNRELATED_OFFSET + (index % ROW) * SPACING, (index / ROW) * SPACING, 0.0)
        template.transformed(Transform.translation(at)).renamed { FaceName("u$index.${it.value}") }
    }

    private fun unrelatedPlainBoxes(count: Int): List<Body> = (0 until count).map { index ->
        val at = Vec3(UNRELATED_OFFSET + (index % ROW) * SPACING, (index / ROW) * SPACING, 0.0)
        box(SIDE, SIDE, SIDE, at, "p$index")
    }

    @Test
    fun besideRoundsAndFaceDragWorkDoNotGrowWithUnrelatedFilletedSolids() {
        val template = filletedBoxTemplate()
        fun measure(unrelated: Int): Pair<List<Long>, Double> {
            val target = box(SIDE, SIDE, SIDE, name = "target")
            val others = unrelatedFilletedBoxes(template, unrelated)
            val body = Body(target.faces + others.flatMap { it.faces })
            val readingsBefore = RoundWork.readings
            val roundsInBefore = RoundWork.roundsIn
            assertFalse(FaceMoves.besideRounds(body, FaceName("target.top"), Tolerance.DEFAULT))
            val readingsDelta = RoundWork.readings - readingsBefore
            val roundsInDelta = RoundWork.roundsIn - roundsInBefore
            assertEquals(0L, readingsDelta, "besideRounds must not trigger whole-body Rounds.withSwept")

            val moved = Shells.moveFace(body, FaceName("target.top"), MOVE_DISTANCE).orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT))
            val volumeGain = moved.properties.volume - body.properties.volume
            assertNear(SIDE * SIDE * MOVE_DISTANCE, volumeGain, relative = VOLUME_TOLERANCE)

            val faceReadsBefore = FaceReads.faces
            val boolsBefore = Booleans.runs
            ChamferedSlabs.laidBack(body, FaceName("target.top"), Tolerance.DEFAULT, kept = moved) { it }
            RoundedChamfers.ridden(body, FaceName("target.top"), Tolerance.DEFAULT, moved) { it }
            val faceReadsDelta = FaceReads.faces - faceReadsBefore
            val boolsDelta = Booleans.runs - boolsBefore
            return listOf(readingsDelta, roundsInDelta, faceReadsDelta, boolsDelta) to volumeGain
        }
        val (smallWork, _) = measure(SMALL_COUNT)
        val (largeWork, _) = measure(LARGE_COUNT)
        assertEquals(smallWork, largeWork, "besideRounds and moveFace work must not grow from $SMALL_COUNT to $LARGE_COUNT boxes")

        val filletedTarget = template.renamed { FaceName("near.${it.value}") }
        val readingsBefore = RoundWork.readings
        assertTrue(FaceMoves.besideRounds(filletedTarget, FaceName("near.t.top"), Tolerance.DEFAULT))
        assertEquals(0L, RoundWork.readings - readingsBefore, "positive besideRounds must also stay local")
    }

    @Test
    fun madeUpEndsCachesResultShortCircuitsAndScalesIndependently() {
        val plain = box(SIDE, SIDE, SIDE, name = "b")
        val edge = Blends.edgesBetween(plain, FaceName("b.top"), FaceName("b.side0"))
        val made = Blends.fillet(plain, edge, FILLET_RADIUS, "f").orThrow()

        val runsBeforeShort = MadeUpEndsWork.runs
        val kept = MadeUpEnds(plain, edge, FILLET_RADIUS, "f", Tolerance.DEFAULT).offOrGoneOn(made)
        assertSame(made, kept)
        assertEquals(0L, MadeUpEndsWork.runs - runsBeforeShort, "offOrGoneOn short-circuits when no cutter face shows")

        val runsBeforeFirst = MadeUpEndsWork.runs
        val first = MadeUpEnds(plain, edge, FILLET_RADIUS, "f", Tolerance.DEFAULT).off(made)
        assertEquals(1L, MadeUpEndsWork.runs - runsBeforeFirst, "first off() runs once")
        val runsBeforeSecond = MadeUpEndsWork.runs
        val second = MadeUpEnds(plain, edge, FILLET_RADIUS, "f", Tolerance.DEFAULT).off(made)
        assertSame(first, second)
        assertEquals(0L, MadeUpEndsWork.runs - runsBeforeSecond, "second off() on the same body hits latestResult cache")

        fun measureScale(unrelated: Int): Long {
            val stock = Body(box(SIDE, SIDE, SIDE, name = "s").faces + unrelatedPlainBoxes(unrelated).flatMap { it.faces })
            val targetEdge = Blends.edgesBetween(stock, FaceName("s.top"), FaceName("s.side0"))
            val filleted = Blends.fillet(stock, targetEdge, FILLET_RADIUS, "f").orThrow()
            val readsBefore = FaceReads.faces
            val ended = MadeUpEnds(stock, targetEdge, FILLET_RADIUS, "f", Tolerance.DEFAULT).off(filleted)
            assertTrue(ended.hasRoundOf(stock, targetEdge, "f"))
            return FaceReads.faces - readsBefore
        }
        assertEquals(measureScale(SMALL_COUNT), measureScale(LARGE_COUNT), "MadeUpEnds work must not grow with unrelated boxes")
    }

    @Test
    fun putBackNamesMemoizesPiecesAndGoneLookups() {
        val plain = box(SIDE, SIDE, SIDE, name = "b")
        val top = checkNotNull(plain.faceCalled(FaceName("b.top")))
        val filleted = Blends.fillet(plain, top.edges, FILLET_RADIUS, "r").orThrow()
        val whole = Rounds.withSwept(filleted)
        assertTrue(whole.size >= FOUR_SIDES, "four top rim fillets in one chain")

        var piecesCalls = 0
        var goneCalls = 0
        val distinctSides = LinkedHashSet<FaceName>()
        val names = PutBackNames(
            was = filleted,
            whole = whole,
            into = { it },
            pieces = { side ->
                piecesCalls++
                distinctSides += side
                listOf(side)
            },
            kept = { it != FaceName("b.top") },
            gone = {
                goneCalls++
                mapOf(FaceName("b.top") to setOf(FaceName("b.bottom")))
            },
        )
        val probe = filleted.faces.first { it.name == whole.first().face }
        names.of(probe, setOf("b.bottom", "b.side0"))
        assertEquals(distinctSides.size, piecesCalls, "pieces() must be computed at most once per distinct side face")
        assertEquals(1, goneCalls, "gone() must be evaluated at most once even across a multi-round chain")
    }

    @Test
    fun uprightsUnderScalesIndependentlyOfUnrelatedBoxes() {
        fun measure(unrelated: Int): Pair<Long, Double> {
            val stock = Body(box(SIDE, SIDE, SIDE, name = "u").faces + unrelatedPlainBoxes(unrelated).flatMap { it.faces })
            val u0 = Blends.edgesBetween(stock, FaceName("u.side0"), FaceName("u.side1"))
            val u1 = Blends.edgesBetween(stock, FaceName("u.side1"), FaceName("u.side2"))
            val one = Blends.fillet(stock, u0, UPRIGHT_RADIUS, "u0").orThrow()
            val two = Blends.fillet(
                one,
                u1.map { e -> one.edges.first { it.midpoint.distanceTo(e.midpoint) < Tolerance.DEFAULT.linear } },
                UPRIGHT_RADIUS,
                "u1",
            ).orThrow()
            val topLoop = checkNotNull(two.faceCalled(FaceName("u.top"))).edges
            val boolsBefore = Booleans.runs
            val made = Blends.fillet(two, topLoop, LARGE_RADIUS, "top").orThrow()
            val boolsDelta = Booleans.runs - boolsBefore
            assertTrue(BodyCheck.soundSince(made, listOf(two), Tolerance.DEFAULT))
            return boolsDelta to (two.properties.volume - made.properties.volume)
        }
        val (smallBools, smallLoss) = measure(SMALL_COUNT)
        val (largeBools, largeLoss) = measure(LARGE_COUNT)
        assertEquals(smallBools, largeBools, "UprightsUnder Boolean count must not grow from $SMALL_COUNT to $LARGE_COUNT boxes")
        assertNear(smallLoss, largeLoss, relative = VOLUME_TOLERANCE)
    }

    private companion object {
        const val SIDE = 10.0
        const val FILLET_RADIUS = 1.0
        const val UPRIGHT_RADIUS = 0.5
        const val LARGE_RADIUS = 2.0
        const val MOVE_DISTANCE = 2.0
        const val UNRELATED_OFFSET = 100.0
        const val SPACING = 20.0
        const val ROW = 40
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
        const val FOUR_SIDES = 4
        const val VOLUME_TOLERANCE = 1e-6
    }
}
