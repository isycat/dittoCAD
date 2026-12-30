package dittocad.kernel

import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.Piercings
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PiercingLineTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun equalLinesInFreshBodiesNeedNoNewSamplesDuringOneMove() {
        assertEquals(work(10), work(1000))
    }

    private fun work(count: Int): Long {
        val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (12.0 + it * 2), "other$it").faces }
        fun check(tolerance: Tolerance): Long {
            val post = box(0.2, 0.2, 2.0, Vec3(4.0, 0.0, -1.0), "post")
            val stock = Body(ring().faces + post.faces + rest)
            val before = CheckWork.sides
            assertNull(Piercings(tolerance).of(stock, post.faces))
            return CheckWork.sides - before
        }
        val direct = check(fit)
        assertTrue(direct > 0L)
        withRoundTries {
            assertEquals(direct, check(fit))
            assertEquals(0L, check(fit))
            assertEquals(direct, check(fit.copy(linear = fit.linear * 2)))
        }
        withRoundTries { assertEquals(direct, check(fit)) }
        return direct
    }

    @Test
    fun aRootOutsideOneTrimStillCrossesTheNext() {
        val sector = ring(TWO_PI * 0.75)
        val wall = sector.faces.single { it.surface is Torus }
        val whole = Face(wall.surface, wall.forward, emptyList(), wall.name)
        val void = box(0.2, 0.2, 3.0, Vec3(4.8, -0.5, -1.5), "void").faces.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name)
        }
        val open = Body(sector.faces + void)
        val closed = Body(listOf(whole) + void)
        val check = Piercings(fit)
        val direct = assertNotNull(check.of(closed, void))
        withRoundTries {
            val before = CheckWork.sides
            assertNull(check.of(open, void))
            assertTrue(CheckWork.sides > before)
            val hit = assertNotNull(check.of(closed, void))
            assertEquals(whole, hit.face)
            assertEquals(direct.at, hit.at)
            assertEquals(direct.edge, hit.edge)
        }
    }

    private fun ring(angle: Double = TWO_PI): Body {
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.circle(1.5, Vec2(6.0, 0.0)), upright, axis, angle, "ring").orThrow()
    }
}
