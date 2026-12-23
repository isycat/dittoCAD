package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.PlaneOpening
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlaneOpeningTest {
    private val fit = Tolerance.DEFAULT
    private val cap = FaceName("cylinder.top")
    private val angle = PI / 18.0
    private val wall = 0.5
    private val post = Shells.draft(cylinder(10.0, 30.0), setOf(FaceName("cylinder.side0")), angle, Frame.WORLD).orThrow()

    @Test
    fun aPlaneAcrossATaperEndsTheCavityAtItsExactHeight() {
        val made = assertNotNull(DeMorganShell.hollow(post, wall, setOf(cap), "shell", fit))
        val lower = 10.0 - wall / cos(angle) - wall * tan(angle)
        val upper = 10.0 - wall / cos(angle) - 30.0 * tan(angle)
        val volume = PI * (30.0 - wall) * (lower * lower + lower * upper + upper * upper) / 3.0
        assertTrue(BodyCheck.findings(made, fit).isEmpty())
        assertTrue(PlaneOpening.opens(post, assertNotNull(post.faceNamed(cap)), made, fit))
        assertEquals(Containment.OUTSIDE, made.locate(Vec3.Z * 30.0, fit))
        assertEquals(volume, post.properties.volume - made.properties.volume, fit.linear)
    }

    @Test
    fun aPocketFloorHasReentrantEdges() {
        val stock = box(10.0, 10.0, 10.0)
        val pocket = box(4.0, 4.0, 8.0, Vec3(3.0, 3.0, 5.0), "pocket")
        val cut = Booleans.subtract(stock, pocket).orThrow()
        val floor = assertNotNull(cut.faceNamed(FaceName("pocket.bottom")))
        assertFalse(PlaneOpening.flush(floor, fit, cut::facesOn))
    }

    @Test
    fun aSealedMouthDoesNotCountAsOpen() {
        val top = assertNotNull(post.faceNamed(cap))
        assertFalse(PlaneOpening.opens(post, top, post, fit))
    }

    @Test
    fun openingOneFlangeKeepsTheOtherFlangeClosed() {
        val shaft = cylinder(6.0, 12.0)
        val lower = cylinder(10.0, 4.0, name = "lower")
        val upper = cylinder(10.0, 4.0, Frame(Vec3.Z * 8.0, Vec3.X, Vec3.Y), "upper")
        val spool = Booleans.union(Booleans.union(shaft, lower).orThrow(), upper).orThrow()
        val picked = spool.faces.single { (it.surface as? Cylinder)?.radius == 10.0 && it.bounds.center.z < 4.0 }
        val made = assertNotNull(DeMorganShell.hollow(spool, wall, setOf(picked.name), "shell", fit))
        assertTrue(BodyCheck.findings(made, fit).isEmpty())
        assertEquals(Containment.OUTSIDE, made.locate(Vec3(10.0, 0.0, 2.0), fit))
        assertEquals(Containment.OUTSIDE, made.locate(Vec3(9.75, 0.0, 2.0), fit))
        assertEquals(Containment.INSIDE, made.locate(Vec3(9.75, 0.0, 10.0), fit))
    }

    @Test
    fun onlyTheTwoCirclesAreReadToFindTheEndsOfTheOpening() {
        val barrel = cylinder(10.0, 4.0)
        val side = barrel.faces.single { it.surface is Cylinder }
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val model = Body(barrel.faces + others)
            var visits = 0
            val flush = PlaneOpening.barrel(side, fit) { edge ->
                visits++
                model.facesOn(edge)
            }
            assertTrue(flush)
            assertEquals(2, visits)
        }
    }

    @Test
    fun onlyTheRimIsReadToCheckForTransverseWalls() {
        val top = assertNotNull(post.faceNamed(cap))
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val model = Body(post.faces + others)
            var visits = 0
            val flush = PlaneOpening.flush(top, fit) { edge ->
                visits++
                model.facesOn(edge)
            }
            assertTrue(flush)
            assertEquals(top.edges.size, visits)
        }
    }
}
