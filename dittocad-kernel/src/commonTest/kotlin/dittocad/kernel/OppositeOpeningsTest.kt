package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.OpeningDepth
import dittocad.kernel.construct.PlaneOpening
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OppositeOpeningsTest {
    private val stock = box(12.0, 10.0, 6.0)
    private val names = setOf(FaceName("box.bottom"), FaceName("box.top"))
    private val ends = stock.facesCalledAny(names)
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    @Test
    fun eachEndOpensIntoTheCavity() {
        val tube = assertNotNull(DeMorganShell.hollow(stock, wall, names, "tube", fit))
        assertEquals(2, ends.size)
        assertNear((12.0 * 10.0 - 11.0 * 9.0) * 6.0, checkedProperties(tube).volume)
        assertTrue(OpeningDepth(stock, wall, fit).through(stock, tube, ends))
    }

    @Test
    fun twoShallowPocketsDoNotOpenIntoTheCavity() {
        val depth = wall / 2
        val pockets = listOf(-depth, 6.0 - depth).foldIndexed(stock) { index, part, z ->
            val tool = box(10.0, 8.0, wall, Vec3(1.0, 1.0, z), "pocket$index")
            Booleans.subtract(part, tool).orThrow()
        }
        assertEquals(2, ends.size)
        assertTrue(ends.all { PlaneOpening.opens(stock, it, pockets, fit) })
        assertFalse(OpeningDepth(stock, wall, fit).through(stock, pockets, ends))
    }

    @Test
    fun onlyTheRequestedPatchesNeedDepthChecks() {
        val core = box(11.0, 9.0, 8.0, Vec3(wall, wall, -1.0), "core")
        val tube = Booleans.subtract(stock, core).orThrow()
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val cavity = Body(stock.faces + others)
            var seen = 0
            val opened = ends.all { end ->
                PlaneOpening.opens(cavity, end, tube, fit) {
                    seen++
                    true
                }
            }
            assertTrue(opened)
            assertEquals(2, seen)
        }
    }
}
