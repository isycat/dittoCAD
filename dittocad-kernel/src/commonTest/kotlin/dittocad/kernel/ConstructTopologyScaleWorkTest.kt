package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BoreWork
import dittocad.kernel.construct.Bores
import dittocad.kernel.construct.Hairs
import dittocad.kernel.construct.Slots
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConstructTopologyScaleWorkTest {
    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val template = box(4.0, 4.0, 4.0)
        val extra = (0 until unrelated).flatMap { i ->
            template.transformed(Transform.translation(Vec3(100.0 + 10.0 * i, 0.0, 0.0)))
                .renamed { FaceName("extra$i.${it.value}") }
                .faces
        }
        return carriedBody(Body(primary.faces + extra), emptyMap(), emptyList())
    }

    @Test
    fun boresAndSlotsSkipWholeBodyFacesOfEdgesAcrossTenAndThousandSolids() {
        val block = box(20.0, 20.0, 10.0)
        val hole = cylinder(3.0, 14.0, Frame(Vec3(10.0, 10.0, -2.0), Vec3.X, Vec3.Y), "bore")
        val drilled = Booleans.subtract(block, hole, Tolerance.DEFAULT).orThrow()
        val top = drilled.faces.single { it.surface is Plane && it.bounds.minZ > 9.9 }
        val side = drilled.faces.first { it.surface is Plane && it.bounds.maxX < 0.1 }
        val boreWall = drilled.faces.first { it.surface is Cylinder }

        fun measureSlots(unrelated: Int): Long {
            val body = carriedWithUnrelated(drilled, unrelated)
            val reads0 = FaceReads.faces
            assertFalse(Slots.slotRound(body, boreWall.name, Tolerance.DEFAULT))
            assertEquals(setOf(boreWall.name), Slots.withFootedBalls(body, setOf(boreWall.name), Tolerance.DEFAULT))
            return FaceReads.faces - reads0
        }

        val smallSlots = measureSlots(10)
        val largeSlots = measureSlots(1_000)
        assertEquals(
            smallSlots,
            largeSlots,
            "Slots reads identical faces across 10 and 1,000 unrelated solids ($smallSlots vs $largeSlots)",
        )

        fun measureBoresSideAndHairs(unrelated: Int): Long {
            val body = carriedWithUnrelated(drilled, unrelated)
            val reads0 = FaceReads.faces
            assertNull(Bores.filled(body, side.name, Tolerance.DEFAULT), "plain side face has no bore beside it")
            assertNull(Hairs.zipped(body, top.name), "non-sliver face returns null without walking body")
            return FaceReads.faces - reads0
        }

        val smallSide = measureBoresSideAndHairs(10)
        val largeSide = measureBoresSideAndHairs(1_000)
        assertEquals(
            smallSide,
            largeSide,
            "Bores.filled(side) and Hairs.zipped read identical faces across 10 and 1,000 solids ($smallSide vs $largeSide)",
        )

        fun measureBoresFilling(unrelated: Int): Long {
            val body = carriedWithUnrelated(drilled, unrelated)
            val walls0 = BoreWork.wallsScanned
            assertTrue(Bores.filled(body, top.name, Tolerance.DEFAULT) != null, "drilled top face has a filling bore")
            return BoreWork.wallsScanned - walls0
        }

        val smallWalls = measureBoresFilling(10)
        val largeWalls = measureBoresFilling(1_000)
        assertEquals(
            smallWalls,
            largeWalls,
            "Bores.filled(top) scans identical candidate walls across 10 and 1,000 solids ($smallWalls vs $largeWalls)",
        )
    }
}
