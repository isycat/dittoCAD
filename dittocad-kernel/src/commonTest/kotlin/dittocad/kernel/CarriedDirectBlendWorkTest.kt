package dittocad.kernel

import dittocad.kernel.blend.CarriedRevolvedRing
import dittocad.kernel.blend.RollingBall
import dittocad.kernel.blend.Section
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted work and exact-result checks for direct topology blend builders using [carriedBody]:
 * - [CarriedRevolvedRing.build] preserves descent and does identical face reads and piercing pair checks beside
 *   10 vs 1,000 unrelated boxes, with exact volume parity.
 */
class CarriedDirectBlendWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun cylinderWithFarBoxes(boxCount: Int): Body {
        val cyl = Solids.cylinder(CYL_RADIUS, CYL_HEIGHT, "cyl", Frame.WORLD, fit).orThrow()
        val far = (1..boxCount).flatMap { i ->
            box(FAR_SIZE, FAR_SIZE, FAR_SIZE, Vec3(FAR_OFFSET + i * FAR_STEP, 0.0, 0.0), "far$i").faces
        }
        return Body(cyl.faces + far)
    }

    @Test
    fun carriedRevolvedRingScalesIndependentlyOfUnrelatedBoxes() {
        val counts = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = cylinderWithFarBoxes(n)
            val rim = stock.edges.first { it.isClosed && it.curve is Circle && it.midpoint.z > CYL_HEIGHT * HALF }
            val uses = stock.usesOf.getValue(rim)
            val ball = RollingBall(rim, uses, Section.Round(FILLET_RADIUS), "f", fit)
            // Warm stock lookups once so the measurement captures the direct topology build + BodyCheck.wholeSince.
            stock.shelledHeld.value
            stock.faceLevelsHeld.value
            stock.edgeLevelsHeld.value
            stock.facesAtHeld.value
            stock.calledHeld.value
            stock.answeringHeld.value
            stock.ranksHeld.value
            val readsBefore = FaceReads.faces
            val pairsBefore = CheckWork.piercingPairs
            val built = assertNotNull(CarriedRevolvedRing(ball, FaceName("f[cyl]"), fit).build(stock))
            val reads = FaceReads.faces - readsBefore
            val pairs = CheckWork.piercingPairs - pairsBefore
            val fresh = built.facesSince(stock)
            assertTrue(fresh.size <= MAX_FRESH_FACES, "expected only local facesSince, got ${fresh.size}")
            Triple(reads, pairs, MassProperties.taken(stock, built, rim.bounds.grown(FILLET_RADIUS * 2.0)))
        }
        val (smallReads, smallPairs, smallTaken) = counts[0]
        val (largeReads, largePairs, largeTaken) = counts[1]
        assertEquals(smallReads, largeReads, "CarriedRevolvedRing face reads grew with unrelated boxes: $smallReads vs $largeReads")
        assertEquals(smallPairs, largePairs, "CarriedRevolvedRing piercing pairs grew with unrelated boxes: $smallPairs vs $largePairs")
        assertEquals(smallTaken, largeTaken, 1e-6, "volume taken must be identical beside 10 vs 1,000 unrelated boxes")
        assertTrue(smallTaken > 0.0, "convex revolved fillet must remove positive volume")
    }

    private companion object {
        const val CYL_RADIUS = 10.0
        const val CYL_HEIGHT = 20.0
        const val FILLET_RADIUS = 1.5
        const val HALF = 0.5
        const val FAR_SIZE = 2.0
        const val FAR_OFFSET = 500.0
        const val FAR_STEP = 10.0
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
        const val MAX_FRESH_FACES = 4
    }
}
