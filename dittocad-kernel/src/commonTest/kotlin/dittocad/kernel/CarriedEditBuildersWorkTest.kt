package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.GrownRound
import dittocad.kernel.construct.OutlinePinches
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted scale checks for [GrownRound] and [OutlinePinches]:
 * - [GrownRound.of] carries descent through [carriedBody] so growing a straight inside fillet reads identical faces and
 *   performs identical piercing checks beside 10 vs 1,000 unrelated boxes.
 * - [OutlinePinches] updates only faces touching the pinched edges/vertices via [carriedBody], scaling independently of
 *   10 vs 1,000 unrelated boxes.
 */
class CarriedEditBuildersWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun withFarBoxes(base: Body, count: Int): Body {
        val far = (1..count).flatMap { i ->
            box(FAR_SIZE, FAR_SIZE, FAR_SIZE, Vec3(FAR_OFFSET + i * FAR_STEP, 0.0, 0.0), "far$i").faces
        }
        return Body(base.faces + far)
    }

    private fun warm(body: Body) {
        body.bounds
        body.shelledHeld.value
        body.faceLevelsHeld.value
        body.edgeLevelsHeld.value
        body.facesOfHeld.value
        body.usesOfHeld.value
        body.facesAtHeld.value
        body.calledHeld.value
        body.answeringHeld.value
        body.ranksHeld.value
    }

    @Test
    fun grownRoundScalesIndependentlyOfUnrelatedBoxes() {
        val lBlock = Booleans.union(
            box(BOX_SIZE, BOX_SIZE, STEP_HEIGHT, name = "base"),
            box(STEP_WIDTH, BOX_SIZE, BOX_SIZE, name = "wall"),
            fit,
        ).orThrow()
        val inside = lBlock.edges.first {
            it.curve is Line &&
                it.midpoint.x in (STEP_WIDTH - 0.1)..(STEP_WIDTH + 0.1) &&
                it.midpoint.z in (STEP_HEIGHT - 0.1)..(STEP_HEIGHT + 0.1)
        }
        val filleted = Blends.fillet(lBlock, listOf(inside), SMALL_RADIUS, "cove", fit).orThrow()
        val coveName = filleted.facesSince(lBlock).single { it.name.value.startsWith("cove[") }.name
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(filleted, n)
            warm(stock)
            val cove = assertNotNull(stock.faceCalled(coveName))
            val carried = carriedBody(stock, mapOf(cove to listOf(cove)), emptyList())
            val readsBefore = FaceReads.faces
            val checksBefore = CheckWork.faces
            val grown = assertNotNull(GrownRound.of(carried, coveName, BIG_RADIUS, fit))
            val reads = FaceReads.faces - readsBefore
            val checks = CheckWork.faces - checksBefore
            val delta = MassProperties.taken(carried, grown, carried.bounds)
            Triple(reads, checks, delta)
        }
        val (smallReads, smallChecks, smallDelta) = results[0]
        val (largeReads, largeChecks, largeDelta) = results[1]
        assertEquals(smallReads, largeReads, "GrownRound face reads grew with unrelated boxes: $smallReads vs $largeReads")
        assertEquals(smallChecks, largeChecks, "GrownRound check faces grew with unrelated boxes: $smallChecks vs $largeChecks")
        assertEquals(smallDelta, largeDelta, 1e-6)
        assertTrue(smallDelta < 0.0)
    }

    @Test
    fun outlinePinchesScalesIndependentlyOfUnrelatedBoxes() {
        val slot = Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(BOX_SIZE, 0.0),
                Vec2(BOX_SIZE, BOX_SIZE),
                Vec2(0.0, BOX_SIZE),
                Vec2(0.0, SLOT_HIGH),
                Vec2(SLOT_DEPTH, SLOT_HIGH),
                Vec2(SLOT_DEPTH, SLOT_LOW),
                Vec2(0.0, SLOT_LOW),
            ),
        )
        val block = Solids.extrude(slot, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), BOX_SIZE, "slot", fit).orThrow()
        val topName = block.faces.single { it.normalAt(it.edges.first().midpoint).z > 0.9 }.name
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(block, n)
            warm(stock)
            val top = assertNotNull(stock.faceCalled(topName))
            val carried = carriedBody(stock, mapOf(top to listOf(top)), emptyList())
            val readsBefore = FaceReads.faces
            val pinched = assertNotNull(OutlinePinches(carried, topName, PINCH_HAIR).result())
            val reads = FaceReads.faces - readsBefore
            val topLoops = assertNotNull(pinched.faceCalled(topName)).loops.size
            reads to topLoops
        }
        assertEquals(results[0], results[1], "OutlinePinches work grew with unrelated boxes: ${results[0]} vs ${results[1]}")
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val STEP_HEIGHT = 8.0
        const val STEP_WIDTH = 8.0
        const val SMALL_RADIUS = 1.5
        const val BIG_RADIUS = 3.0
        const val SLOT_LOW = 9.95
        const val SLOT_HIGH = 10.05
        const val SLOT_DEPTH = 6.0
        const val PINCH_HAIR = 0.2
        const val FAR_SIZE = 2.0
        const val FAR_OFFSET = 500.0
        const val FAR_STEP = 10.0
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
    }
}
