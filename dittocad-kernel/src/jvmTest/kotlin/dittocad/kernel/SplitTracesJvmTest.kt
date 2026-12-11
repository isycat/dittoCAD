package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val BORE = 3.4
private const val BLOCK = 12.0
private const val HEIGHT = 11.0

/**
 * A Boolean whose surfaces' traces are shared out among pieces side by side, each on its own copies of the surfaces,
 * is the Boolean worked out one pair after another, number for number: the slowest pair of a printhead's collision search,
 * a cowling's thread in its coupler's, spent 20 of its 27 seconds in 44 traces one after another.
 */
class SplitTracesJvmTest {
    /**
     * Pieces run each on a thread of its own, the first on the asking thread; how many traces each piece took is kept.
     * Each piece takes the next trace left, so which piece takes how many is the threads' timing. With [othersFirst] the
     * first piece starts once the others are done, so the pieces working on copies of the surfaces take every trace,
     * whatever the timing.
     */
    private class OnThreads(override val width: Int, private val othersFirst: Boolean = false) : Tasks {
        val taken = ArrayList<Int>()
        private val threads = List(width - 1) { Executors.newSingleThreadExecutor() }

        override fun <T> all(work: List<() -> T>): List<T> {
            val started = work.drop(1).mapIndexed { k, piece -> threads[k].submit(Callable { piece() }) }
            val done = if (othersFirst) started.map { it.get() } else null
            val results = listOf(work.first()()) + (done ?: started.map { it.get() })
            results.forEach { taken += (it as List<*>).size }
            return results
        }

        fun close() = threads.forEach { it.shutdown() }
    }

    // Each worked out on a fresh thread, which keeps no meeting worked out before.
    private fun <T> onAFreshThread(work: () -> T): T = Executors.newSingleThreadExecutor().let { thread ->
        try {
            thread.submit(Callable { work() }).get()
        } finally {
            thread.shutdown()
        }
    }

    private fun operands(): Pair<Body, Body> {
        val ridge = threadRidge()
        val drill = cylinder(BORE, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
        val block = Booleans.subtract(box(BLOCK, BLOCK, HEIGHT, Vec3(-BLOCK / 2, -BLOCK / 2, 0.0)), drill).orThrow()
        return block to ridge
    }

    @Test
    fun tracesSharedOutGiveTheBooleanWorkedOneAfterAnother() {
        val alone = onAFreshThread {
            val (block, ridge) = operands()
            assertIs<Outcome.Done<Body>>(Booleans.intersect(block, ridge) { true }).value
        }
        val split = OnThreads(3, othersFirst = true)
        val (block, ridge) = operands()
        val shared = try {
            onAFreshThread { assertIs<Outcome.Done<Body>>(Booleans.intersect(block, ridge, split = split) { true }).value }
        } finally {
            split.close()
        }
        assertEquals(alone.faces.map { it.name }, shared.faces.map { it.name })
        val (one, other) = MassProperties.of(alone) to MassProperties.of(shared)
        assertEquals(one.volume.toRawBits(), other.volume.toRawBits(), "volumes ${one.volume} and ${other.volume}")
        assertEquals(one.area.toRawBits(), other.area.toRawBits(), "areas ${one.area} and ${other.area}")
        // The pieces on copies took every trace, and each curve found lies on the operands' own surfaces, never on a
        // piece's copies.
        assertTrue(
            split.taken.size == 3 && split.taken.first() == 0 && split.taken.drop(1).sum() > 0,
            "traces taken by the pieces: ${split.taken}",
        )
        val surfaces = (block.faces + ridge.faces).map { it.surface }
        val traced = shared.edges.mapNotNull { it.curve as? IntersectionCurve }
        assertTrue(traced.isNotEmpty())
        traced.forEach { curve -> assertTrue(surfaces.any { it === curve.first } && surfaces.any { it === curve.second }) }
    }

    /**
     * A Boolean that takes no tasks, as a feature's cut or a blend's, run within [sharingTraces], shares its traces
     * among those tasks' pieces and is the Boolean worked out one pair after another.
     */
    @Test
    fun aBooleanWithinSharingTracesSharesThemOut() {
        val alone = onAFreshThread {
            val (block, ridge) = operands()
            Booleans.subtract(block, ridge).orThrow()
        }
        val split = OnThreads(3, othersFirst = true)
        val (block, ridge) = operands()
        val shared = try {
            onAFreshThread { split.sharingTraces { Booleans.subtract(block, ridge).orThrow() } }
        } finally {
            split.close()
        }
        // The traces went to the pieces on copies of the surfaces.
        assertTrue(
            split.taken.size == 3 && split.taken.first() == 0 && split.taken.drop(1).sum() > 0,
            "traces taken by the pieces: ${split.taken}",
        )
        assertEquals(alone.faces.map { it.name }, shared.faces.map { it.name })
        val (one, other) = MassProperties.of(alone) to MassProperties.of(shared)
        assertEquals(one.volume.toRawBits(), other.volume.toRawBits(), "volumes ${one.volume} and ${other.volume}")
    }

    /**
     * Shared out again and again, which piece traces which pair of faces changing from one run to the next, the
     * Boolean is the very same every time, and the same as worked out alone: a curve traced on a piece's copies finds
     * its points as one traced on the surfaces themselves.
     */
    @Test
    fun tracesSharedOutGiveTheSameBooleanEveryRun() {
        val alone = onAFreshThread {
            val (block, ridge) = operands()
            val made = assertIs<Outcome.Done<Body>>(Booleans.intersect(block, ridge) { true }).value
            MassProperties.of(made).let { it.volume.toRawBits() to it.area.toRawBits() }
        }
        val volumes = (0 until RUNS).map {
            val split = OnThreads(3)
            val (block, ridge) = operands()
            try {
                onAFreshThread {
                    val made = assertIs<Outcome.Done<Body>>(Booleans.intersect(block, ridge, split = split) { true }).value
                    MassProperties.of(made).let { it.volume.toRawBits() to it.area.toRawBits() }
                }
            } finally {
                split.close()
            }
        }
        assertEquals(listOf(alone), volumes.distinct(), "the volume and area of each run: $volumes, alone: $alone")
    }

    /**
     * Edges crossing searched faces, worked out ahead side by side as the Boolean is made: a slot through a thread's
     * flanks, whose sides' edges cross each turn. The first piece reads the cells the Boolean keeps, which were not yet
     * made then (Support Wabeco's collision search, 2026-11-25: a NullPointerException, and the window stopped answering).
     */
    @Test
    fun edgesCrossingSearchedFacesAreWorkedOutSideBySide() {
        val slot = box(2.0, 0.4, 11.0, Vec3(3.3, -0.2, 0.0))
        val alone = onAFreshThread { Booleans.subtract(threadRidge(), slot).orThrow() }
        val split = OnThreads(3)
        val shared = try {
            onAFreshThread { split.sharingTraces { Booleans.subtract(threadRidge(), slot).orThrow() } }
        } finally {
            split.close()
        }
        assertEquals(alone.faces.map { it.name }, shared.faces.map { it.name })
        assertEquals(MassProperties.of(alone).volume.toRawBits(), MassProperties.of(shared).volume.toRawBits())
    }

    private companion object {
        const val RUNS = 8
    }
}
