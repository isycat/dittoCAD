package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.WallPockets
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facingIn
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class WallPocketsTest {
    private val source = box(6.0, 6.0, 6.0, name = "wall")
    private val wall = source.faces.single { it.bounds.max.x == 0.0 }
    private val fit = Tolerance.DEFAULT
    private val far = box(1.0, 1.0, 1.0, Vec3(2.0, 2.0, 2.0), "far")
    private val pockets = WallPockets(wall, 0.5, fit)

    @Test
    fun eachSliceOfALongPocketCanHaveItsOwnWitness() {
        val rod = cylinder(0.05, 4.0, Frame(Vec3(0.1, 0.1, 1.0), Vec3.X, Vec3.Y))
        val stock = Body(rod.faces + far.faces)
        for (axis in listOf(Vec3.X, Vec3.Y, Vec3.Z)) {
            val turn = Transform.rotation(axis, PI / 2)
            val rotated = assertNotNull(source.transformed(turn).faceNamed(wall.name))
            val cut = WallPockets(rotated, 0.5, fit).removeFrom(stock.transformed(turn))
            assertNear(1.0, checkedProperties(cut).volume)
            assertEquals(far.faces.map { it.name }, cut.faces.map { it.name })
        }
    }

    @Test
    fun aTrimmedSplineCanBoundThePocket() {
        val slab = box(0.2, 0.2, 3.0, Vec3(0.05, 0.05, 1.0), "slab")
        val edge = slab.edges.single { it.midpoint == Vec3(0.25, 0.25, 2.5) }
        val rounded = Blends.fillet(slab, listOf(edge), 0.1, "round").orThrow()
        val pocket = Body(rounded.faces.map { if (it.surface is Cylinder) splinedArc(it) else it })
        checkedProperties(pocket)
        val cut = pockets.removeFrom(Body(pocket.faces + far.faces))
        assertNear(1.0, checkedProperties(cut).volume)
    }

    @Test
    fun theCrestBetweenTheEndsOfAnArcMustFitToo() {
        val frame = Frame(Vec3(0.27, 0.0, 1.0), Vec3.Y, -Vec3.X)
        val rod = cylinder(0.3, 3.0, frame)
        val cavity = Body(far.faces + rod.faces)
        assertSame(cavity, pockets.removeFrom(cavity))
    }

    @Test
    fun aVoidAndTheShellAroundItStayTogether() {
        val outer = box(0.2, 0.2, 0.2, Vec3(0.1, 0.1, 0.1), "outer")
        val inner = box(0.1, 0.1, 0.1, Vec3(0.15, 0.15, 0.15), "void")
        val cavity = Body(far.faces + outer.faces + facingIn(inner.faces))
        assertSame(cavity, pockets.removeFrom(cavity))
        assertNear(1.007, checkedProperties(cavity).volume)
    }

    @Test
    fun aPocketAtTheLimitStays() {
        val block = box(0.1, 0.1, 0.1, Vec3(0.2, 0.3, 1.0), "limit")
        val cavity = Body(far.faces + block.faces)
        assertSame(cavity, pockets.removeFrom(cavity))
        assertSame(cavity, WallPockets(wall, fit.linear, fit).removeFrom(cavity))
        assertSame(block, pockets.removeFrom(block))
    }

    @Test
    fun onlyLocalFacesAreExamined() {
        val pocket = box(0.1, 0.1, 0.1, Vec3(0.1, 0.1, 1.0), "pocket")
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(pocket.faces + others)
            var seen = 0
            val cut = pockets.removeFrom(body) { box, margin ->
                body.facesMeeting(box, margin).also { seen += it.size }
            }
            assertEquals(others, cut.faces)
            seen
        }
        assertEquals(listOf(12, 12), counts)
    }
}
