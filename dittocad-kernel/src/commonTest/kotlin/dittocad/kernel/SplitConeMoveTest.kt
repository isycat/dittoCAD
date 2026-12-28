package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal fun splitCone(): Body {
    fun half(out: Vec3, name: String): Body {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(0.0, 8.0), Vec2(10.0, 7.0), Vec2(10.0, 0.0)))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Z, out), Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), PI, name).orThrow()
    }

    val left = half(Vec3.X, "left")
    val right = half(-Vec3.X, "right")
    val names = (left.faces + right.faces).filter { it.surface is Cone }.map { it.name }.toSet()
    return Booleans.apply(BooleanKind.UNION, left, right, Tolerance.DEFAULT, names).orThrow()
}

class SplitConeMoveTest {
    private val fit = Tolerance(linear = 0.001)

    private val part = splitCone()
    private val names = part.faces.filter { it.surface is Cone }.map { it.name }

    @Test
    fun bothSeamsFollowAMoveSmallerThanTheFileFit() {
        assertEquals(2, names.size)
        for (name in names) {
            for (distance in listOf(fit.linear / 2, -fit.linear / 2)) {
                val made = Shells.moveFace(part, name, distance, fit).orThrow()
                val shift = distance * sqrt(1.0 + 0.1 * 0.1)
                val lower = 8.0 + shift
                val upper = 7.0 + shift
                val expected = PI * 10 * (lower * lower + lower * upper + upper * upper) / 3
                assertNear(expected, checkedProperties(made).volume)
                assertTrue(made.edges.all { it.endGap <= Tolerance.DEFAULT.linear })
            }
        }
    }

    @Test
    fun theOtherSolidsAddNoResurfacing() {
        fun work(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(part.faces + others.flatMap { it.faces })
            val before = MoveWork.built
            val made = Shells.moveFace(stock, names.first(), fit.linear / 2, fit).orThrow()
            assertEquals(stock.faces.size, made.faces.size)
            assertTrue(made.facesCalled(names.first()).single().edges.all { it.endGap <= Tolerance.DEFAULT.linear })
            return MoveWork.built - before
        }
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1000))
    }
}
