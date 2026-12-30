package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletRefitTest {
    private val fit = Tolerance.DEFAULT
    private val block = box(6.0, 5.0, 4.0)
    private val edge = Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1")).single()

    private fun made(radius: Double, body: Body = block) = Blends.filletMade(body, listOf(edge), radius, "round").orThrow()

    @Test
    fun railsMeetBothEndsAtEachNewRadius() {
        val first = made(0.5)
        val step = assertNotNull(FilletRefit(listOf(edge), "round").prepare(block, first, 0.5, fit))
        assertFalse(step.agrees(0.5, first))
        assertFalse(step.agrees(0.75, first))
        assertTrue(step.agrees(0.75, made(0.75)))
        for (radius in listOf(1.0, 1.25, 0.6)) {
            val result = assertNotNull(step.at(radius))
            val full = made(radius)
            assertEquals(full.faces.map { it.name }, result.faces.map { it.name })
            assertEquals(full.properties.volume, checkedProperties(result).volume, fit.linear)
            assertEquals(full.properties.area, result.properties.area, fit.linear)
        }
        assertNull(step.at(0.0))
        assertNull(step.at(-0.25))
        assertNull(step.at(6.0))
        assertNull(FilletRefit(listOf(edge), "another").prepare(block, first, 0.5, fit))
    }

    @Test
    fun theSecondRadiusAndLaterPreviewsOnlyReadTheLocalFaces() {
        fun counted(size: Int): List<Long> {
            val other = List(size) { box(1.0, 1.0, 1.0, Vec3.X * (it + 1.0) * 10.0, "box$it") }
            val body = Body(block.faces + other.flatMap { it.faces })
            val first = made(0.5, body)
            val next = made(0.75, body)
            val before = work()
            val step = assertNotNull(FilletRefit(listOf(edge), "round").prepare(body, first, 0.5, fit))
            assertTrue(step.agrees(0.75, next))
            val preview = assertNotNull(step.at(1.0))
            val delta = work().zip(before) { now, was -> now - was }
            assertSame(other.last().faces.last(), preview.faceCalled(other.last().faces.last().name))
            assertTrue(delta.take(3).all { it > 0L })
            assertTrue(delta.drop(3).all { it == 0L })
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    private fun bent() = Blends.filletMade(block, listOf(edge), 1.5, "bend").orThrow()

    private fun arc(stock: Body) = assertNotNull(stock.faceCalled(FaceName("box.top"))).edges.single { it.curve !is Line }

    @Test
    fun aRunFollowsBothSidesOfABend() {
        val stock = bent()
        val arc = arc(stock)
        val run = listOf(arc) + listOf("box.side0", "box.side1").flatMap {
            Blends.edgesBetween(stock, FaceName("box.top"), FaceName(it))
        }
        for (chain in listOf(false, true)) {
            val edges = if (chain) listOf(arc) else run
            fun full(radius: Double) = Blends.filletMade(stock, edges, radius, "round", chain = chain, resized = !chain).orThrow()
            val first = full(0.5)
            val proof = full(0.55)
            val turns = BlendWork.turns
            val expected = full(0.6)
            val built = BlendWork.turns
            assertTrue(built > turns)
            val before = Booleans.runs
            val step = assertNotNull(FilletRefit(edges, "round", chain, !chain).prepare(stock, first, 0.5, fit))
            assertTrue(step.agrees(0.55, proof))
            assertFalse(step.agrees(0.55, expected))
            val shown = assertNotNull(step.at(0.6))
            assertEquals(before, Booleans.runs)
            assertEquals(built, BlendWork.turns)
            assertEquals(expected.faces.map { it.name }, shown.faces.map { it.name })
            assertEquals(expected.properties.volume, checkedProperties(shown).volume, fit.linear)
            assertEquals(expected.properties.area, shown.properties.area, fit.linear)
            assertNull(step.at(2.0))
        }
    }

    @Test
    fun aBendCannotSweepThroughAHollow() {
        val stock = bent()
        val picked = listOf(arc(stock))
        val hole = box(0.2, 0.01, 0.01, Vec3(2.0, 0.175, 3.815), "hollow")
        fun hollow(body: Body) = Booleans.subtract(body, hole).orThrow()
        fun full(radius: Double) = hollow(Blends.filletMade(stock, picked, radius, "round", chain = true).orThrow())
        val first = full(0.5)
        val seed = hollow(stock)
        val step = assertNotNull(FilletRefit(listOf(arc(seed)), "round", chain = true).prepare(seed, first, 0.5, fit))
        assertTrue(step.agrees(0.55, full(0.55)))
        assertNull(step.at(0.7))
    }

    @Test
    fun followingABendReadsOnlyItsWalls() {
        val stock = bent()
        val picked = listOf(arc(stock))
        fun counted(size: Int): List<Long> {
            val others = List(size) { box(1.0, 1.0, 1.0, Vec3.X * (it + 1.0) * 10.0, "box$it") }
            val body = Body(stock.faces + others.flatMap { it.faces })
            fun full(radius: Double) = Blends.filletMade(body, picked, radius, "round", chain = true).orThrow()
            val first = full(0.5)
            val proof = full(0.55)
            val before = work()
            val step = assertNotNull(FilletRefit(picked, "round", chain = true).prepare(body, first, 0.5, fit))
            assertTrue(step.agrees(0.55, proof))
            val preview = assertNotNull(step.at(0.6))
            val delta = work().zip(before, Long::minus)
            assertSame(others.last().faces.last(), preview.faceCalled(others.last().faces.last().name))
            assertTrue(delta.take(3).all { it > 0L })
            assertTrue(delta.drop(3).all { it == 0L })
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
}
