package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.trimmedCrossing
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TrimmedCrossingTest {
    private val fit = Tolerance.DEFAULT
    private val cones = run {
        val zero = Vec2(0.0, 0.0)
        val points = listOf(Vec2(4.0, 0.0), Vec2(5.0, 1.0), Vec2(4.0, 2.0), Vec2(0.0, 2.0), zero)
        val section = Profile(ProfileLoop.Path(zero, points.map { Segment.LineTo(it) }))
        val axis = Axis2(zero, Vec2(0.0, 1.0))
        Solids.revolve(section, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "cones").orThrow().faces.filter { it.surface is Cone }
    }

    private fun end(side: Double): Face {
        val from = Vec2(4.0 + side * 3.0, 0.0)
        val to = Vec2(4.0 - side * 3.0, 0.0)
        val arc = Segment.ArcTo(to, Vec2(4.0, 0.0), true)
        val half = Profile(ProfileLoop.Path(from, listOf(arc, Segment.LineTo(from))))
        return Solids.extrude(half, Frame.WORLD, 2.0, "end").orThrow().faces.single { it.surface is Cylinder }
    }

    @Test
    fun aFlippedEdgeEndsOnTheTrimmedHalfOfTheCylinder() {
        for (side in listOf(1.0, -1.0)) {
            val support = end(side)
            val three = cones + support
            val hit = Vec3(4.0, -side * 3.0, 1.0)
            val wanted = Vec3(4.0, side * 3.0, 1.0)
            assertNull(trimmedCrossing(three, wanted, fit) { support })
            val reads = listOf(10, 1000).map { count ->
                val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (3.0 + it * 2.0), "away$it").faces }
                val all = Body(three + far)
                var asked = 0
                val point = trimmedCrossing(three, hit, fit) {
                    asked++
                    all.faceCalled(it.name)
                }
                assertNear(wanted, assertNotNull(point), fit.linear)
                asked
            }
            assertEquals(listOf(1, 1), reads)
        }
    }

    @Test
    fun aCompleteCylinderDoesNotChooseBetweenTwoValidCrossings() {
        val frame = Frame(Vec3.X * 4.0, Vec3.X, Vec3.Y)
        val wall = Solids.cylinder(3.0, 2.0, "end", frame).orThrow().faces.single { it.surface is Cylinder }
        assertNull(trimmedCrossing(cones + wall, Vec3(4.0, 3.0, 1.0), fit) { wall })
    }
}
