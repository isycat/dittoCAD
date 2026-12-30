package dittocad.kernel

import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.Piercings
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PiercingReuseTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun aLocalCheckAfterTheBooleanOnlyAsksForNewPairs() {
        assertEquals(work(10), work(1000))
    }

    private fun work(count: Int): List<Long> {
        val ring = ring()
        val post = box(0.2, 0.2, 2.0, Vec3(4.0, 0.0, -1.0), "post")
        val local = ring.faces + post.faces
        val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (12.0 + it * 2), "other$it").faces }
        val stock = Body(local + rest)
        fun checked(before: List<Body>, tolerance: Tolerance = fit): List<Long> {
            val pairs = CheckWork.piercingPairs
            val pierced = CheckWork.pierced
            val sides = CheckWork.sides
            assertNull(Piercings(tolerance).of(stock, local, before))
            return listOf(CheckWork.piercingPairs - pairs, CheckWork.pierced - pierced, CheckWork.sides - sides)
        }
        val direct = checked(listOf(ring))
        assertTrue(direct.all { it > 0L })
        assertEquals(direct, checked(listOf(ring, post)))
        assertEquals(listOf(0L, 0L, 0L), checked(listOf(ring)))
        assertTrue(checked(listOf(ring), fit.copy(linear = fit.linear * 2)).all { it > 0L })
        return direct
    }

    @Test
    fun edgesHeldByTheSecondOperandAreAskedWhenOnlyTheFirstRemains() {
        val ring = ring()
        val post = box(0.2, 0.2, 2.0, Vec3(4.0, 0.0, -1.0), "post")
        val stock = Body(ring.faces + post.faces)
        val wall = post.faces.first { face -> face.edges.any { it.box.size.z > 1.0 } }
        val fresh = Face(wall.surface, wall.forward, wall.loops, wall.name)
        val made = carriedBody(stock, mapOf(wall to listOf(fresh)), emptyList())
        fun sides(operands: List<Body>): Long {
            val before = CheckWork.sides
            assertNull(Piercings(fit).of(made, listOf(fresh), operands))
            return CheckWork.sides - before
        }
        val all = sides(listOf(ring))
        val first = sides(listOf(ring, post))
        val second = sides(listOf(ring))
        assertTrue(second > 0L)
        assertEquals(all, first + second)
    }

    @Test
    fun aWiderCheckStillFindsTheFirstCrossingInBodyOrder() {
        val ring = ring()
        val block = box(1.0, 1.0, 1.0, Vec3.X * 12.0, "block")
        val stock = Body(block.faces + ring.faces + void())
        val check = Piercings(fit)
        val direct = assertNotNull(check.of(stock, stock.faces, listOf(ring)))
        assertNull(check.of(stock, block.faces, listOf(block, ring)))
        sameHit(direct, check.of(stock, stock.faces, listOf(ring)))
        sameHit(direct, check.of(stock))
    }

    @Test
    fun anInheritedCrossingStillCountsWhenItsOperandIsGone() {
        val ring = ring()
        val stock = Body(ring.faces + void())
        val check = Piercings(fit)
        val direct = assertNotNull(check.of(stock, stock.faces, listOf(ring)))
        assertNull(check.of(stock, stock.faces, listOf(ring, stock)))
        sameHit(direct, check.of(stock, stock.faces, listOf(ring)))
    }

    private fun sameHit(expected: Piercings.Piercing, actual: Piercings.Piercing?) {
        assertNotNull(actual)
        assertEquals(expected.face, actual.face)
        assertEquals(expected.edge, actual.edge)
        assertEquals(expected.at, actual.at)
        assertEquals(expected.beside, actual.beside)
        assertEquals(expected.sameShell, actual.sameShell)
    }

    private fun ring(): Body {
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.circle(1.5, Vec2(6.0, 0.0)), upright, axis, TWO_PI, "ring").orThrow()
    }

    private fun void(): List<Face> {
        val frame = Frame.WORLD.copy(origin = Vec3(2.0, 0.0, 0.1))
        return cylinder(4.5, 4.0, frame, "void").faces.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name)
        }
    }
}
