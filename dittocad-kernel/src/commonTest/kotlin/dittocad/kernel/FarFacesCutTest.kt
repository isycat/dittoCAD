package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A small cut into a solid of many faces arranges only the faces it can reach against the tool; the rest are carried
 * over as they are, the very faces. A pin cut into a file's part of five hundred faces arranged all of them, met by
 * a few (MiniSB's cowling, 2026-11-21: 39 ms a cut, most of it on faces the pin never came near).
 */
class FarFacesCutTest {
    private fun plate(holes: Int): Body = (0 until holes).fold(box(holes * PITCH + 2.0, 20.0, 10.0)) { body, index ->
        val at = Vec3(5.0 + PITCH * index, 10.0, -10.0)
        Booleans.subtract(body, cylinder(3.0, 30.0, Frame(at, Vec3.X, Vec3.Y), "hole$index")).orThrow()
    }

    @Test
    fun aSmallCutArrangesTheFacesItCanReachAndCarriesTheRestOver() {
        val arranged = listOf(HOLES, 2 * HOLES).map { holes ->
            val body = plate(holes)
            val pin = cylinder(1.0, 4.0, Frame(Vec3(1.5, 3.0, 8.0), Vec3.X, Vec3.Y), "pin")
            val before = BooleanWork.faces
            val cut = Booleans.subtract(body, pin).orThrow()
            val faces = BooleanWork.faces - before
            assertNear(checkedProperties(body).volume - PI * 2.0, checkedProperties(cut).volume, relative = 1e-9, what = "$holes holes")
            assertEquals(body.faces.size + 2, cut.faces.size, "$holes holes: the pin's wall and floor are added")
            val walls = body.faces.filter { it.name.value.startsWith("hole") }
            assertTrue(walls.all { wall -> cut.faces.any { it === wall } }, "$holes holes: every hole's wall is the very face it was")
            faces
        }
        // The plate's top and its sides the pin's box comes near, and the pin's own faces: the same however many holes.
        assertTrue(
            arranged[0] == arranged[1] && arranged[0] <= MOST_ARRANGED,
            "faces arranged with $HOLES and ${2 * HOLES} holes: $arranged",
        )
    }

    /**
     * Two plates of many holes that overlap at their ends, as two parts of an assembly that collide where they touch,
     * are intersected and joined with the faces of each that the other's box comes near arranged, the same few however
     * many holes either has; the rest of each solid's faces are carried over or left out as they are.
     */
    @Test
    fun twoSolidsThatOverlapAtTheirEndsArrangeTheFacesNearTheOverlapAlone() {
        val arranged = listOf(HOLES, 2 * HOLES).map { holes ->
            val one = plate(holes)
            val length = holes * PITCH + 2.0
            val other = plate(holes).transformed(Transform.translation(Vec3(length - 1.0, 0.0, 0.0)))
            val before = BooleanWork.faces
            val both = Booleans.intersect(one, other).orThrow()
            val met = BooleanWork.faces - before
            val joined = Booleans.union(one, other).orThrow()
            assertNear(OVERLAP, checkedProperties(both).volume, relative = 1e-9, what = "$holes holes: what both hold")
            val whole = checkedProperties(one).volume
            assertNear(2 * whole - OVERLAP, checkedProperties(joined).volume, relative = 1e-9, what = "$holes holes: the two joined")
            met
        }
        assertTrue(
            arranged[0] == arranged[1] && arranged[0] <= MOST_ARRANGED,
            "faces intersected with $HOLES and ${2 * HOLES} holes: $arranged",
        )
    }

    private companion object {
        /** The slab both plates hold: 1 mm of their 20 by 10 ends. */
        const val OVERLAP = 200.0
        const val HOLES = 6
        const val PITCH = 8.0
        const val MOST_ARRANGED = 12L
    }
}
