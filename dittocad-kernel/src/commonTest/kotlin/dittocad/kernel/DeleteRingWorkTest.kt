package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.NeighbourWork
import dittocad.kernel.construct.Neighbours
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DeleteRingWorkTest {
    private fun block(index: Int): Body =
        Solids.box(Vec3(1.0, 1.0, 1.0), "block$index", Frame(Vec3.X * (2.0 * index), Vec3.X, Vec3.Y)).orThrow()

    @Test
    fun growingRingsFindEachRegionOnceAndGroupOnlyWhatRemains() {
        val stock = block(0)
        val top = stock.faces.first()
        val taken = linkedSetOf(top, stock.facesBeside(top).first())
        val count = stock.faces.size.toLong()

        fun work(others: Int): Pair<Long, Long> {
            val body = Body(stock.faces + (1..others).flatMap { block(it).faces })
            assertEquals(stock.facesBeside(top), body.facesBeside(top))
            val visits = NeighbourWork.visits
            val read = NeighbourWork.read
            val adjacent = Neighbours(body)
            assertEquals(taken, adjacent.withCutOff(taken))
            val grown = adjacent.grown(taken)
            assertEquals(stock.faces.toSet(), grown)
            assertEquals(grown, adjacent.withCutOff(grown))
            return NeighbourWork.visits - visits to NeighbourWork.read - read
        }

        val expected = (count + (count - taken.size)) to count
        assertEquals(expected, work(10))
        assertEquals(expected, work(1_000))
    }

    @Test
    fun smallerGroupsFollowTheFirstSeedInEachComponentAndTiedLargestGroupsStay() {
        val first = block(0)
        val second = block(1)
        val third = block(2)
        val adjacent = Neighbours(Body(first.faces + second.faces + third.faces))
        val one = first.faces.first()
        val two = first.facesBeside(one).first()
        val large = first.faces - setOf(one, two)
        val small = third.faces.drop(1) + second.faces.drop(1)
        val taken = (large + small).toSet()
        assertEquals(large + small + third.faces.first() + second.faces.first(), adjacent.withCutOff(taken).toList())
        assertEquals(small, adjacent.withCutOff(small.toSet()).toList())
    }

    @Test
    fun aBossStandsOnThePlateWithoutTakingThePlateWithIt() {
        val plate = Solids.box(Vec3(4.0, 4.0, 1.0), "plate").orThrow()
        val frame = Frame(Vec3(1.0, 1.0, 0.5), Vec3.X, Vec3.Y)
        val tool = Solids.box(Vec3(2.0, 2.0, 2.0), "boss", frame).orThrow()
        val body = Booleans.union(plate, tool).orThrow()
        val opening = body.faces.single { it.loops.size == 2 }
        val boss = body.faces.filter { it.bounds.max.z > 1.0 }.toSet()
        val top = boss.single { it.bounds.min.z > 1.0 }
        val neighbours = Neighbours(body)
        assertEquals(boss, neighbours.grown(setOf(top)))
        assertEquals(boss, neighbours.withCutOff(boss))
        assertEquals(boss, neighbours.grown(boss))
        assertTrue(neighbours.grown(setOf(opening)).containsAll(boss - top))
    }

    @Test
    fun twoWallsWithOneNameLeaveThePocketTogether() {
        val plate = Solids.box(Vec3(6.0, 4.0, 1.0), "plate").orThrow()
        val frame = Frame(Vec3(2.0, 1.5, 0.5), Vec3.X, Vec3.Y)
        val tool = Solids.box(Vec3(2.0, 1.0, 1.0), "pocket", frame).orThrow()
        val cut = Booleans.subtract(plate, tool).orThrow()
        val wall = FaceName("wall")
        val sides = cut.faces.filter { it.name.value.startsWith("pocket.") && it.name.value != "pocket.bottom" }
        val both = sides.take(2).toSet()
        val body = Body(cut.faces.map { if (it in both) Face(it, wall) else it })
        assertEquals(2, body.facesCalled(wall).size)
        val whole = assertNotNull(Heals.wholeOf(body, setOf(FaceName("pocket.bottom"))))
        assertEquals(4, whole.size)
        assertEquals(5, whole.sumOf { body.facesCalled(it).size })
        assertEquals(plate.properties.volume, Heals.deleteFaces(body, whole).orThrow().properties.volume, Tolerance.DEFAULT.linear)
    }
}
