package dittocad.kernel

import dittocad.kernel.construct.LipBridges
import dittocad.kernel.construct.LipPlanes
import dittocad.kernel.construct.LipProfile
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RoundedLipTest {
    @Test
    fun theBallTouchesBothSupportsAtBothEndsOfAnInclinedLip() {
        for (hand in listOf(Vec3.X, -Vec3.X)) {
            for (slope in listOf(0.25, 0.75)) {
                val floor = Plane(Frame.WORLD)
                val cap = Plane(Frame.fromZ(Vec3.Z * 16.0, Vec3.Z - Vec3.Y * slope))
                val wall = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y))
                val lip = LipProfile(LipPlanes(floor, cap, wall), hand, Vec3.ZERO, 4.0, 0.75)
                val path = assertNotNull(lip.path(Tolerance.DEFAULT))
                for (p in listOf(lip.start, lip.finish)) {
                    assertNear(p, path.point(path.parameter(p)))
                    assertNear(-lip.size, cap.signedDistance(p))
                    assertNear(lip.size, lip.upright.signedDistance(p))
                }
                assertNear(0.0, wall.signedDistance(lip.side))
                assertNear(0.0, cap.signedDistance(lip.roof), 1e-7)
                val foot = Cylinder(Frame.fromZ(lip.bottom, Vec3.Y), lip.upright.radius)
                for (t in listOf(0.0, 0.5, 1.0)) {
                    val point = lip.mitre.point(t)
                    assertNear(foot.radius, foot.frame.offAxis(point))
                    assertNear(foot.radius, lip.upright.frame.offAxis(point))
                }
            }
        }
    }

    @Test
    fun aBridgeNeedsTwoUniqueSurvivingEnds() {
        val stock = box(6.0, 8.0, 4.0)
        val sides = stock.faces.filter { abs(it.normalAt(Vec3.ZERO).x) > 0.0 }
        val bridges = stock.faces.filter { abs(it.normalAt(Vec3.ZERO).y) > 0.0 }
        val chain = (sides + bridges.first()).mapTo(mutableSetOf()) { it.name }
        val two = Body(stock.faces.map { if (it in bridges) Face(it, FaceName("${it.name}.split")) else it })
        assertNull(LipBridges(stock, two, chain).restored())
        assertNull(LipBridges(stock, two, chain - sides.first().name).restored())
    }

    @Test
    fun onlyTheNeighborsOfTheTwoEndsAreRead() {
        val stock = box(6.0, 8.0, 4.0)
        val original = stock.faces.first { abs(it.normalAt(Vec3.ZERO).y) > 0.0 }
        val ends = stock.faces.filter { abs(it.normalAt(Vec3.ZERO).x) > 0.0 }
        val chain = (ends + original).mapTo(mutableSetOf()) { it.name }
        val split = Face(original, FaceName("split"))
        val changed = stock.faces.map { if (it === original) split else it }
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it") }
            val after = Body(changed + others.flatMap { it.faces })
            var read = 0
            val joined = LipBridges(stock, after, chain) { face -> after.facesBeside(face).also { read += it.size } }
            val result = assertNotNull(joined.restored()).getValue(split).single()
            assertEquals(original.name, result.name)
            assertEquals(original.origins, result.origins)
            return read
        }
        assertEquals(8, reads(10))
        assertEquals(8, reads(1000))
    }
}
