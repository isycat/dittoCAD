package dittocad.kernel

import dittocad.kernel.boolean.Abutting
import dittocad.kernel.boolean.abutting
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AbuttingScaleWorkTest {
    private fun abuttingWithUnrelated(unrelated: Int): List<Body> {
        val left = box(10.0, 10.0, 10.0).renamed { FaceName("left.${it.value}") }
        val right = box(10.0, 10.0, 10.0)
            .transformed(Transform.translation(Vec3(10.0, 0.0, 0.0)))
            .renamed { FaceName("right.${it.value}") }
        val template = box(2.0, 2.0, 2.0)
        val extra = (0 until unrelated).map { i ->
            template.transformed(Transform.translation(Vec3(50.0 + 5.0 * i, 0.0, 0.0)))
                .renamed { FaceName("extra$i.${it.value}") }
        }
        return listOf(left, right) + extra
    }

    @Test
    fun abuttingScansOnlyOverlappingWallsAndEdgesAcrossTenAndThousandDisjointSolids() {
        fun measure(unrelated: Int): Pair<Long, Long> {
            val solids = abuttingWithUnrelated(unrelated)
            val wallFaces0 = Abutting.wallFaces
            val meetingEdges0 = Abutting.meetingEdges
            val united = abutting(solids, Tolerance.DEFAULT)
            assertNotNull(united)
            assertEquals(6 + 6 * unrelated, united.faces.size)
            assertEquals(2000.0 + 8.0 * unrelated, MassProperties.of(united).volume, 1e-6)
            return (Abutting.wallFaces - wallFaces0) to (Abutting.meetingEdges - meetingEdges0)
        }

        val (smallFaces, smallEdges) = measure(10)
        val (largeFaces, largeEdges) = measure(1_000)
        assertEquals(
            smallFaces,
            largeFaces,
            "abutting wall faces scanned stays constant across 10 and 1,000 disjoint solids ($smallFaces vs $largeFaces)",
        )
        assertEquals(
            smallEdges,
            largeEdges,
            "abutting meeting edges scanned stays constant across 10 and 1,000 disjoint solids ($smallEdges vs $largeEdges)",
        )
    }

    @Test
    fun abuttingStillRefusesPartiallySharedWall() {
        val left = box(10.0, 10.0, 10.0)
        val partial = box(10.0, 6.0, 10.0).transformed(Transform.translation(Vec3(10.0, 2.0, 0.0)))
        assertNull(abutting(listOf(left, partial), Tolerance.DEFAULT))
    }
}
