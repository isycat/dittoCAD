package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.StoppedRounds
import dittocad.kernel.check.StoppedRoundsWork
import dittocad.kernel.construct.RoundPieces
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Counted work and parity tests for scoped [StoppedRounds] and [Rounds] removal/resize helpers:
 * - Removing a fillet beside 10 vs 1,000 unrelated cylinders checks the exact same local candidate rounds in
 *   `leftStopped` (O(changed) rather than O(F)).
 * - [RoundPieces.off] and refused [Rounds.resize] do identical local `StoppedRoundsWork` beside 10 vs 1,000 unrelated
 *   cylinders.
 * - A fillet genuinely left stopped when a fillet under it is removed is still refused identically.
 */
class RefusedRemovalAndResizeWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun filletedBlock(name: String): Pair<Body, FaceName> {
        val block = box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE, name = name)
        val edge = block.edges.first { it.curve is Line && it.midpoint.z == BLOCK_SIZE && it.midpoint.y == 0.0 }
        val rounded = Blends.fillet(block, listOf(edge), FILLET_RADIUS, "${name}f", fit).orThrow()
        val roundFace = rounded.faces.single { it.surface is Cylinder }.name
        return rounded to roundFace
    }

    private fun unrelatedCylinders(count: Int) = (1..count).flatMap { i ->
        val at = Vec3(OFFSET + (i % ROW) * STEP, (i / ROW) * STEP, 0.0)
        Solids.cylinder(FAR_RADIUS, FAR_HEIGHT, "c$i", Frame(at, Vec3.X, Vec3.Y), fit).orThrow().faces
    }

    @Test
    fun leftStoppedChecksSameLocalRoundsBesideTenAndThousandCylinders() {
        val (target, roundFace) = filletedBlock("t")
        val targetVolume = box(BLOCK_SIZE, BLOCK_SIZE, BLOCK_SIZE, name = "ref").properties.volume
        val checked = listOf(SMALL_COUNT, LARGE_COUNT).map { count ->
            val far = unrelatedCylinders(count)
            val body = Body(target.faces + far)
            body.facesOf
            val before = StoppedRoundsWork.checked
            val removed = Rounds.remove(body, setOf(roundFace), fit).orThrow()
            val delta = StoppedRoundsWork.checked - before
            val farVol = count * PI * FAR_RADIUS * FAR_RADIUS * FAR_HEIGHT
            assertEquals(targetVolume + farVol, removed.properties.volume, VOLUME_EPS)
            delta
        }
        assertEquals(checked.first(), checked.last(), "leftStopped must not check unrelated cylinders from $SMALL_COUNT to $LARGE_COUNT")
    }

    @Test
    fun roundPiecesOffAndRefusedResizeScaleIndependentlyOfUnrelatedCylinders() {
        val (target, roundFace) = filletedBlock("p")
        val counts = listOf(SMALL_COUNT, LARGE_COUNT).map { count ->
            val body = Body(target.faces + unrelatedCylinders(count))
            body.facesOf
            val beforeOff = StoppedRoundsWork.checked
            val off = RoundPieces.off(body, setOf(roundFace), fit).orThrow()
            val offChecks = StoppedRoundsWork.checked - beforeOff
            assertTrue(off.faceCalled(roundFace) == null)

            val beforeResize = StoppedRoundsWork.checked
            assertIs<Outcome.Failed>(Rounds.resize(body, setOf(roundFace), TOO_LARGE_RADIUS, fit))
            val resizeChecks = StoppedRoundsWork.checked - beforeResize
            offChecks to resizeChecks
        }
        assertEquals(counts.first(), counts.last(), "RoundPieces.off and refused resize must not grow from $SMALL_COUNT to $LARGE_COUNT")
    }

    @Test
    fun scopedStoppedRoundsMatchesFullStoppedRoundsOnEveryFace() {
        val (target, _) = filletedBlock("s")
        val body = Body(target.faces + unrelatedCylinders(SMALL_COUNT))
        val full = StoppedRounds.of(body)
        val scoped = StoppedRounds.of(body, body.faces)
        assertEquals(full.map { it.round.name }, scoped.map { it.round.name })
        body.faces.forEach { face ->
            assertEquals(full.any { it.round === face }, StoppedRounds.stoppedAt(body, face) != null)
        }
    }

    private companion object {
        const val BLOCK_SIZE = 10.0
        const val FILLET_RADIUS = 2.0
        const val TOO_LARGE_RADIUS = 50.0
        const val FAR_RADIUS = 1.0
        const val FAR_HEIGHT = 2.0
        const val OFFSET = 50.0
        const val STEP = 5.0
        const val ROW = 40
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
        const val VOLUME_EPS = 1e-3
    }
}
