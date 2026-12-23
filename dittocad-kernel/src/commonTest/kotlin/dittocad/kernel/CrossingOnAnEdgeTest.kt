package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where an edge of one solid crosses a face of the other on that face's boundary, the face's edges the crossing lies
 * on are split there too. Only the edges whose boxes the crossing lies by are asked how near it they come: the same
 * few however many holes the face has. The work is counted, never timed.
 */
class CrossingOnAnEdgeTest {
    private fun plate(holes: Int): Body = (0 until holes).fold(box(PITCH * (holes + 1), WIDE, THICK)) { body, index ->
        val at = Vec3(PITCH * (index + 1), WIDE / 2, -THICK)
        Booleans.subtract(body, cylinder(3.0, 3 * THICK, Frame(at, Vec3.X, Vec3.Y), "hole$index")).orThrow()
    }

    /** A block askew to every axis, one edge of it through a point of the plate's top edge along its end. */
    private fun wedge(): Body {
        val along = Vec3(1.0, 1.0, 1.0).normalized()
        val across = Vec3(1.0, -1.0, 0.0).normalized()
        val through = Vec3(0.0, WIDE / 2, THICK)
        return Solids.box(Vec3(6.0, 2.0, 2.0), "wedge", Frame(through - along * 3.0, along, across)).orThrow()
    }

    @Test
    fun aCrossingOnAFacesEdgeAsksTheEdgesByItHoweverManyTheFaceHas() {
        val cuts = listOf(HOLES, 4 * HOLES).map { holes ->
            val body = plate(holes)
            val before = BooleanWork.neared
            val cut = Booleans.subtract(body, wedge()).orThrow()
            val neared = BooleanWork.neared - before
            assertTrue(body.faces.all { face -> cut.faces.any { it.name == face.name } }, "$holes holes: the plate keeps its faces")
            Triple(neared, checkedProperties(body).volume - checkedProperties(cut).volume, holes)
        }
        val (few, many) = cuts
        assertNear(few.second, many.second, what = "the volume the wedge takes")
        assertTrue(few.second > 0.0, "the wedge takes some of the plate: ${few.second}")
        assertEquals(few.first, many.first, "edges asked how near the crossing they come, with ${few.third} and ${many.third} holes")
        assertTrue(many.first < many.third, "fewer edges are asked than the top has holes: ${many.first}")
    }

    private companion object {
        const val HOLES = 5
        const val PITCH = 10.0
        const val WIDE = 12.0
        const val THICK = 10.0
    }
}
