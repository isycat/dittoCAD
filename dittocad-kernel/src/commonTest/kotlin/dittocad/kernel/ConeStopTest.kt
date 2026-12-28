package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConeStopTest {
    private val path = listOf(Vec2(5.1, 0.0), Vec2(4.9, 10.0), Vec2(0.0, 10.0), Vec2(0.0, 0.0))
    private val cone = Solids.revolve(
        Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path.map(Segment::LineTo))),
        Frame(Vec3.ZERO, Vec3.Y, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "cone",
    ).orThrow()

    private fun round(x: Double, y: Double, count: Int): Long {
        val width = abs(y)
        val rib = box(9.0, width * 2.0, 3.0, Vec3(x, -width, 2.0), "rib")
        fun rolled(body: Body): Body {
            val edge = body.edges.single { it.midpoint.y == y && it.midpoint.z == 5.0 && it.midpoint.x > x }
            return Blends.fillet(body, listOf(edge), 1.0, "round").orThrow()
        }
        val union = Booleans.union(cone, rib).orThrow()
        val expected = Booleans.union(cone, rolled(rib)).orThrow()
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(union.faces + others.flatMap { it.faces })
        val before = BlendWork.coneStops
        val made = rolled(body)
        val checks = BlendWork.coneStops - before
        val result = if (count == 0) checkedProperties(made) else made.properties
        assertEquals(expected.faces.size + count * 6, made.faces.size)
        assertNear(expected.properties.volume + count, result.volume)
        assertNear(expected.properties.area + count * 6.0, result.area)
        return checks
    }

    @Test
    fun bothSidesOfARibStopAtTheCone() {
        listOf(4.8, 4.85, 4.9).forEach { x ->
            listOf(-2.0, -1.5, 1.5, 2.0).forEach { y -> round(x, y, 0) }
        }
    }

    @Test
    fun onlyNeighbouringWallsAreChecked() {
        val small = round(4.8, 1.5, 10)
        assertTrue(small > 0)
        assertEquals(small, round(4.8, 1.5, 1000))
    }
}
