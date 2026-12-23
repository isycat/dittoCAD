package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BoreOpening
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BoreOpeningTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 1.5
    private val depth = 5.0
    private val end = Vec3(5.0, 5.0, depth)
    private val drill = cylinder(radius, depth + 1.0, Frame(end - Vec3.Z * (depth + 1.0), Vec3.X, Vec3.Y))
    private val stock = Booleans.subtract(box(10.0, 10.0, 10.0), drill).orThrow()
    private val disk = stock.faces.single { it.surface is Plane && it.bounds.center.distanceTo(end) < fit.linear }

    @Test
    fun aBlindBoreOpensIntoTheCavityAndKeepsItsWall() {
        val made = assertNotNull(DeMorganShell.hollow(stock, wall, setOf(disk.name), "shell", fit))
        val inside = 10.0 - 2 * wall
        val outside = radius + wall
        val expected = inside * inside * inside - PI * outside * outside * (depth - wall)
        assertNear(expected, checkedProperties(stock).volume - checkedProperties(made).volume)
        assertEquals(Containment.OUTSIDE, made.locate(end, fit))
        assertEquals(Containment.OUTSIDE, made.locate(end + Vec3.Z * wall, fit))
        val halfway = end - Vec3.Z * (depth / 2)
        assertEquals(Containment.INSIDE, made.locate(halfway + Vec3.X * (radius + wall / 2), fit))
        assertEquals(Containment.OUTSIDE, made.locate(halfway + Vec3.X * (outside + wall), fit))
    }

    @Test
    fun theOpeningLooksOnlyAtTheWallOnItsCircle() {
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(stock.faces + others)
            var seen = 0
            val opening = assertNotNull(BoreOpening.from(disk, fit) { group.facesOn(it).also { seen++ } })
            assertFalse(opening.opens(group, group, wall, fit))
            val tool = assertNotNull(opening.tool(wall, fit))
            assertTrue(tool.bounds.center.distanceTo(end - Vec3.Z * (depth / 2)) <= fit.linear)
            assertNear(depth, tool.bounds.size.z)
            return seen
        }
        assertEquals(1, visits(10))
        assertEquals(1, visits(1000))
    }
}
