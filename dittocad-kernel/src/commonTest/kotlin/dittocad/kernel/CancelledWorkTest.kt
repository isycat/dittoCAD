package dittocad.kernel

import dittocad.kernel.boolean.sharedOut
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Twist
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.ambientGoing
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.setAmbientGoing
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.unlessDropped
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.halvings
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Work whose caller wants it no more stops within one step of the loop it is in: a walk along where two surfaces meet,
 * a halving search, and the pieces it is shared out among, even where the work inside has a say of its own. A fillet
 * edit traced against an offset B-spline surface for half an hour past its limit, never asked. A halving search whose
 * spans stopped shrinking ran the stack out before its cap. Counted, never timed.
 */
class CancelledWorkTest {
    /** A round of [ROUND] along x for [RUN], a rational B-spline: across it a quarter circle from a floor to a wall. */
    private fun round(): BSplineSurface {
        val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, ROUND, 0.0), Vec3(0.0, ROUND, ROUND))
        val along = (0..3).map { Vec3(RUN * it / 3, 0.0, 0.0) }
        return BSplineSurface(
            2,
            3,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            cubicKnots(1),
            quarter.map { at -> along.map { it + at } },
            listOf(1.0, sqrt(0.5), 1.0).map { w -> List(along.size) { w } },
        )
    }

    /** A flat B-spline at height [z], wider and longer than the round, crossing its curved part. */
    private fun level(z: Double): BSplineSurface {
        val corner = Vec3(-1.0, -1.0, z)
        val (first, second) = Vec3(RUN + 2.0, 0.0, 0.0) to Vec3(0.0, ROUND + 2.0, 0.0)
        return BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(corner, corner + second), listOf(corner + first, corner + first + second)),
        )
    }

    /** The walk along where the level at half the round's height meets it, from a point of that curve. */
    private fun walked() = Marcher(Meeting(level(ROUND / 2), round()), REGION).trace(SEED)

    @Test
    fun aWalkWantedNoMoreStopsWithinOneStep() {
        val whole = TracingWork.walkSteps
        assertNotNull(walked(), "the curve is followed when nobody cancels")
        val taken = TracingWork.walkSteps - whole
        assertTrue(taken > 1, "the whole walk takes $taken steps")
        val before = TracingWork.walkSteps
        assertFailsWith<DroppedException> { whileStillWanted({ false }) { walked() } }
        assertEquals(0L, TracingWork.walkSteps - before, "a cancel raised before the walk began")
        val begun = TracingWork.walkSteps
        assertFailsWith<DroppedException> { whileStillWanted({ TracingWork.walkSteps - begun < 1 }) { walked() } }
        assertTrue(TracingWork.walkSteps - begun <= 1, "a cancel raised at the first step: ${TracingWork.walkSteps - begun} steps")
    }

    @Test
    fun workWithASayOfItsOwnStopsWhereItsCallerCancelled() {
        assertFailsWith<DroppedException> { whileStillWanted({ false }) { wanting({ true }) { stillWanted() } } }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                unlessDropped {
                    wanting({ false }) { stillWanted() }
                    Unit
                }
            }
        }
        assertEquals(
            null,
            whileStillWanted({ true }) {
                unlessDropped {
                    wanting({ false }) { stillWanted() }
                    Unit
                }
            },
            "its own cancel",
        )
    }

    @Test
    fun piecesOnOtherThreadsAskWhatTheirCallerAsks() {
        // Each piece starts as on a thread of its own, knowing nothing of what the calling thread was asked.
        val apart = object : Tasks {
            override val width = 2

            override fun <T> all(work: List<() -> T>): List<T> = work.map { piece ->
                val calling = ambientGoing()
                setAmbientGoing(null)
                try {
                    piece()
                } finally {
                    setAmbientGoing(calling)
                }
            }
        }
        val answers = whileStillWanted({ false }) { sharedOut(apart, listOf(1, 2, 3), { false }) { ask, _ -> stillWanted().let { ask } } }
        answers.filterNotNull().forEach { assertIs<DroppedException>(it.exceptionOrNull()) }
        assertTrue(answers.filterNotNull().isNotEmpty(), "pieces ran")
    }

    @Test
    fun aHalvingWhoseSpansNeverSettleEndsAtItsCapNotTheStack() {
        var halved = 0
        val stopped = assertFailsWith<FailureException> {
            halvings<Double>(0.0, 1.0) { _, _ ->
                if (++halved > CAP) fail(FailureKind.LIMIT_EXCEEDED, "halved past the cap")
                null
            }
        }
        assertEquals(FailureKind.LIMIT_EXCEEDED, stopped.failure.kind)
        assertEquals(CAP + 1, halved)
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75), halvings(0.0, 1.0) { a, b -> if (b - a <= 0.25) listOf(a) else null }, "in order")
    }

    private companion object {
        const val ROUND = 2.0
        const val RUN = 6.0
        val REGION = Aabb(Vec3(0.0, -ROUND, 0.0), Vec3(RUN, ROUND * 3, ROUND * 4))

        // Where the level at half the round's height meets the round, half way along it.
        val SEED = Vec3(RUN / 2, sqrt(ROUND * ROUND - ROUND * ROUND / 4), ROUND / 2)

        // As many halvings as a search for where a curve meets a surface takes at most: far more than a stack holds as calls.
        const val CAP = 200_000
    }

    @Test
    fun measuringASolidsVolumeAsksWhetherItIsStillWantedAtEveryPieceItSums() {
        // A square twisted a quarter turn: its sides are B-splines, summed piece by piece, across each face at every
        // point along its edges. A measure halved so, as a filter housing's, ran on for minutes without asking.
        val square = Profile.polygon(listOf(Vec2(-ROUND, -ROUND), Vec2(ROUND, -ROUND), Vec2(ROUND, ROUND), Vec2(-ROUND, ROUND)))
        val bar = Solids.twisted(square, Frame.WORLD, listOf(Twist(RUN, PI / 2)), "measured").orThrow()
        val before = MeasureWork.pieces
        var asked = 0L
        whileStillWanted({ asked++ >= 0 }) { MassProperties.of(bar) }
        val pieces = MeasureWork.pieces - before
        assertTrue(pieces > 0 && asked >= pieces, "asked $asked times over $pieces pieces summed")
    }
}
