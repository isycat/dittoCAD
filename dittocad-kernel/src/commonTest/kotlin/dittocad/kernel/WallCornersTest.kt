package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WallCorners
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.SurfaceClearance
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WallCornersTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.45

    private fun turned(name: String, vararg points: Vec2) = Solids.revolve(
        Profile.polygon(points.toList()),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        name,
    ).orThrow()

    private fun socket(): Body {
        val blank = turned(
            "stock",
            Vec2(0.0, 0.0),
            Vec2(1.5, 0.0),
            Vec2(1.5, 6.0),
            Vec2(3.0, 7.5),
            Vec2(3.0, 7.7),
            Vec2(0.0, 7.7),
        )
        val hexagon = List(6) { i ->
            val angle = (2 * i + 1) * PI / 6
            Vec2(cos(angle), sin(angle)) * (1.0 / cos(PI / 6))
        }
        val tool = Prisms.of(Frame.WORLD, Profile.polygon(hexagon), 9.0, "socket").orThrow()
        val end = turned("end", Vec2(0.0, 6.5 - 2.0 / 3), Vec2(2.0 * sqrt(3.0), 8.5 - 2.0 / 3), Vec2(0.0, 8.5 - 2.0 / 3))
        return Booleans.subtract(blank, Booleans.intersect(tool, end).orThrow()).orThrow()
    }

    @Test
    fun onlyTheHeadAndShaftHoldCavities() {
        val blank = socket()
        val mirror = Transform.reflection(Vec3.ZERO, Vec3(1.0, 2.0, 2.0).normalized())
        val volumes = listOf(blank, blank.transformed(mirror)).map { stock ->
            val made = FaceSlabs(wall, fit).hollow(stock, emptySet())
            val cavities = made.shells.map(::Body).filter { it.properties.volume < 0.0 }
            assertEquals(2, cavities.size)
            for (inside in cavities) {
                val gap = checkNotNull(SurfaceClearance().between(inside, stock))
                assertTrue(gap.distance >= wall - fit.linear)
            }
            checkedProperties(made).volume
        }
        assertNear(volumes.first(), volumes.last())
    }

    @Test
    fun onlyThePocketAtTheCornerIsRead() {
        fun visits(count: Int): Int {
            val side = wall / 2
            val pocket = box(side, side, side)
            val inward = pocket.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (2.0 + 2 * it), "other$it") }.flatMap { it.faces }
            val made = Body(inward + others)
            var seen = 0
            val filled = WallCorners(wall, fit).filled(made, listOf(pocket.vertices.first())) {
                seen++
                made.facesBeside(it)
            }
            assertEquals(others, filled.faces)
            return seen
        }
        assertEquals(6, visits(10))
        assertEquals(6, visits(1_000))
    }
}
