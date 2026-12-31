package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WallJoin
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

class WallJoinTest {
    private val fit = Tolerance.DEFAULT
    private val origin = Vec3(-1.0, 1.0, -0.5)
    private val step = 0.1
    private val slope = (Vec3.Y - Vec3.Z).normalized()
    private val along = -(Vec3.Y + Vec3.Z).normalized()
    private val rise = step * sqrt(2.0)

    private fun fill(side: Double) = Profile.polygon(
        listOf(Vec2(-1.0, 0.0), Vec2(-1.0, side), Vec2(0.0, side), Vec2(1.0, -side)),
    )

    private val left = Solids.extrude(fill(1.0), Frame(origin, Vec3.X, along), rise, "left").orThrow()
    private val right = Solids.extrude(
        fill(-1.0),
        Frame(origin + (Vec3.X - Vec3.Z) * step, Vec3.Y, Vec3.Z),
        1.0,
        "right",
    ).orThrow()
    private val slab = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(rise, 0.0), Vec2(0.0, step))),
        Frame(origin, slope, Vec3.X),
        1.0,
        "slab",
    ).orThrow()

    private val base = box(1.0, 1.0, 1.0, origin - Vec3(0.5, 0.5, 0.5), "base")

    private fun joined(a: Body, b: Body, c: Body, d: Body): Body {
        val corner = WallJoin(a).joined(WallJoin(b).joined(WallJoin(c), fit), fit)
        return corner.joined(WallJoin(d), fit).solid
    }

    private val expected = listOf(left, slab, right, base).reduce { a, b -> Booleans.union(a, b).orThrow() }

    @Test
    fun bothFillsMeetTheSameSlopingSlabInEitherOrder() {
        val mirror = Transform.reflection(Vec3.ZERO, Vec3.X)
        val whole = checkedProperties(expected)
        val made = joined(left, slab, right, base)
        val reflected = joined(left.transformed(mirror), slab.transformed(mirror), right.transformed(mirror), base.transformed(mirror))
        for (result in listOf(made, reflected)) {
            val actual = checkedProperties(result)
            assertNear(whole.volume, actual.volume)
            assertNear(whole.area, actual.area)
        }
    }

    @Test
    fun aCornerWithoutACoveringSlabNeverDropsAFill() {
        val corner = WallJoin(left).joined(WallJoin(slab).joined(WallJoin(right), fit), fit)
        val plain = Booleans.union(left, Booleans.union(slab, right).orThrow())
        when (val result = outcomeOf { corner.solid }) {
            is Outcome.Failed -> assertEquals(plain, result)
            is Outcome.Done -> {
                val complete = Booleans.union(Booleans.union(left, slab).orThrow(), right).orThrow()
                assertNear(complete.properties.volume, checkedProperties(result.value).volume)
            }
        }
    }

    @Test
    fun onlyPairsAtTheSlabAreCut() {
        fun pairs(count: Int): Long {
            val far = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (4.0 + 2 * it), "far$it") }
            val stock = Body(left.faces + far.flatMap { it.faces })
            val before = BooleanWork.pairs
            val made = joined(stock, slab, right, base)
            assertNear(expected.properties.volume + count, made.properties.volume)
            return BooleanWork.pairs - before
        }
        assertEquals(pairs(10), pairs(1_000))
    }
}
