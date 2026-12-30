package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.blend.VaryingSection
import dittocad.kernel.blend.metAgain
import dittocad.kernel.blend.varyingWedge
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FilletGrooveTest {
    private val radius = 5.0
    private val slot = 0.05
    private val fit = Tolerance.DEFAULT

    private fun grooved(): Body {
        val blank = cylinder(radius, 2.0)
        val bevelled = Blends.chamfer(blank, blank.edges, 0.3, "rim").orThrow()
        return (0..1).fold(bevelled) { body, i ->
            val theta = PI / 2 + i * PI / 6
            val place = Frame(Vec3(radius * cos(theta), radius * sin(theta), -1.0), Vec3.X, Vec3.Y)
            val groove = cylinder(slot, 4.0, place, "slot$i")
            Booleans.subtract(body, groove).orThrow()
        }
    }

    private fun pickedOn(stock: Body) = stock.edges.filter { edge ->
        val walls = stock.facesOn(edge)
        edge.curve is Circle && walls.any { it.surface is Cone } && walls.any { it.surface is Cylinder }
    }.minBy { it.end - it.start }

    private fun boxes(size: Int) = List(size) { box(1.0, 1.0, 1.0, Vec3(2 * radius, 2.0 * it, 0.0), "box$it") }

    @Test
    fun theCutterStopsHalfwayAcrossEachGroove() {
        val stock = grooved()
        val picked = pickedOn(stock)
        val sides = stock.usesOf.getValue(picked)
        val pair = sides.single { it.second.forward }.first to sides.single { !it.second.forward }.first
        val section = assertNotNull(VaryingSection.rolled(picked, pair, 0.5, "round", fit))
        val wedge = varyingWedge(picked, pair.first, pair.second, section)
        val halfGap = radius * 2 * asin(slot / (2 * radius))
        fun counted(size: Int): Long {
            val others = boxes(size)
            val group = Body(stock.faces + others.flatMap { it.faces })
            val before = BlendWork.grooveFaces
            for (end in listOf(picked.startVertex, picked.endVertex)) {
                val past = assertNotNull(metAgain(group, wedge, end, fit))
                assertEquals(halfGap, past, fit.linear)
            }
            return BlendWork.grooveFaces - before
        }
        val small = counted(10)
        assertTrue(small > 0L)
        assertEquals(small, counted(1_000))
    }

    @Test
    fun aRimBetweenGroovesFollowsOnlyTheTwoWallsAndEnds() {
        val stock = grooved()
        val picked = pickedOn(stock)
        fun full(r: Double) = Blends.filletMade(stock, listOf(picked), r, "round", chain = false).orThrow()
        val started = Booleans.runs
        val first = full(0.5)
        assertTrue(Booleans.runs > started)
        val proof = full(0.505)
        val expected = full(0.55)
        val step = assertNotNull(FilletRefit(picked, "round").prepare(stock, first, 0.5, fit))
        assertTrue(step.agrees(0.505, proof))
        assertFalse(step.agrees(0.505, expected))
        assertNull(step.at(radius))
        val next = assertNotNull(step.at(0.55))
        assertEquals(expected.faces.map { it.name }, next.faces.map { it.name })
        assertEquals(expected.properties.area, next.properties.area, fit.linear)
        assertEquals(expected.properties.volume, checkedProperties(next).volume, fit.linear)
        fun counted(size: Int): List<Long> {
            val others = boxes(size).flatMap { it.faces }
            val group = Body(stock.faces + others)
            val cut = Body(first.faces + others)
            val before = work()
            val recipe = assertNotNull(FilletRefit(picked, "round").prepare(group, cut, 0.5, fit))
            val shown = assertNotNull(recipe.at(0.55))
            val delta = work().zip(before, Long::minus)
            assertSame(others.last(), shown.faceCalled(others.last().name))
            assertTrue(delta.dropLast(1).all { it > 0L })
            assertEquals(0L, delta.last())
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, BlendWork.grooveFaces, BlendWork.balls, Booleans.runs)
}
