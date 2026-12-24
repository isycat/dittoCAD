package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.subtractSeeingTakenLocally
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.meeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TakenBodiesTest {
    private val stock = box(10.0, 10.0, 10.0, Vec3.ZERO, "stock")
    private val corner = box(4.0, 5.0, 6.0, Vec3(-1.0, -1.0, -1.0), "tool")

    @Test
    fun ordinaryBooleansGroupNoRemovedFaces() {
        val before = BooleanWork.takenFaces
        assertNear(1060.0, checkedProperties(Booleans.union(stock, corner).orThrow()).volume)
        assertNear(940.0, checkedProperties(Booleans.subtract(stock, corner).orThrow()).volume)
        assertNear(60.0, checkedProperties(Booleans.intersect(stock, corner).orThrow()).volume)
        assertEquals(0L, BooleanWork.takenFaces - before)
    }

    @Test
    fun aCutGroupsOnlyTheRequestedCornerHoweverManyOtherSolidsTheToolHas() {
        val counts = listOf(10, 1000).map { count ->
            val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val tool = Body(corner.faces + rest)
            val before = BooleanWork.takenFaces
            val plain = Booleans.subtract(stock, tool).orThrow()
            assertEquals(0L, BooleanWork.takenFaces - before)
            val (cut, taken) = Booleans.subtractSeeingTaken(stock, tool).orThrow()
            val grouped = BooleanWork.takenFaces - before
            val lump = taken.single()
            assertEquals(lump.faces.size.toLong(), grouped)
            assertNear(60.0, checkedProperties(lump).volume)
            assertNear(940.0, checkedProperties(cut).volume)
            assertNear(cut.properties.volume, checkedProperties(plain).volume)
            assertEquals(cut.faces.map { it.name }, plain.faces.map { it.name })
            grouped
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aCutAtLocalPrecisionKeepsWhatItTook() {
        val far = box(1.0, 1.0, 1.0, Vec3.X * 20.0, "far")
        val end = far.faces.first()
        val frame = (end.surface as Plane).frame
        val shifted = Plane(frame.copy(origin = frame.origin + frame.z * (LOOSEST_FIT / 2)))
        val loose = Face(shifted, end.forward, end.loops, end.name)
        val tool = Body(corner.faces + loose + far.faces.drop(1))
        val asked = Tolerance.DEFAULT
        assertTrue(asked.meeting(stock, tool).linear > asked.meeting(stock, corner).linear)
        val (cut, taken) = subtractSeeingTakenLocally(stock, tool).orThrow()
        assertNear(940.0, checkedProperties(cut).volume)
        assertNear(60.0, checkedProperties(taken.single()).volume)
    }

    @Test
    fun aToolWhollyInsideTheStockHasNoLumpWithAStockFace() {
        val inside = box(2.0, 3.0, 4.0, Vec3(1.0, 1.0, 1.0), "inside")
        val before = BooleanWork.takenFaces
        val (cut, taken) = Booleans.subtractSeeingTaken(stock, inside).orThrow()
        assertTrue(taken.isEmpty())
        assertEquals(0L, BooleanWork.takenFaces - before)
        assertNear(976.0, checkedProperties(cut).volume)
    }
}
