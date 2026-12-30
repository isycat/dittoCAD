package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.coneSolid
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TracedSectionRefitTest {
    @Test
    fun aPlaneCrossingAConeFollowsItsHyperbola() {
        val fit = Tolerance.DEFAULT
        val block = box(3.0, 16.0, 10.0, Vec3(8.9, -8.0, 0.0))
        val tool = assertNotNull(coneSolid(Cone(Frame.WORLD, 0.0, 1.0), block.bounds, 16.0, "cone", fit))
        val body = Booleans.subtract(block, tool).orThrow()
        val picked = body.faces.single { face ->
            val plane = face.surface as? Plane ?: return@single false
            (plane.frame.z cross Vec3.X).length < fit.angular && face.edges.any { it.curve is IntersectionCurve }
        }.name
        fun moved(by: Double) = Shells.moveFace(body, picked, by).orThrow()
        val first = moved(0.05)
        val proof = moved(0.0505)
        val expected = listOf(0.051, 0.055, 0.075).associateWith(::moved)
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, TracingWork.walkSteps, TracingWork.cells, Booleans.runs)
        fun counted(count: Int): List<Long> {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * it), "far$it").faces }
            fun withOthers(stock: Body) = Body(stock.faces + others)
            val recipe = assertNotNull(FaceRefit.move(withOthers(body), withOthers(first), picked, 0.05))
            assertTrue(recipe.agrees(0.0505, withOthers(proof)))
            assertFalse(recipe.agrees(0.0505, withOthers(expected.getValue(0.075))))
            return expected.flatMap { (by, full) ->
                val before = work()
                val preview = assertNotNull(recipe.at(by))
                val delta = work().zip(before, Long::minus)
                assertTrue(delta.first() > 0L)
                assertEquals(listOf(0L, 0L), delta.takeLast(2))
                assertSame(others.last(), preview.faceCalled(others.last().name))
                val local = Body(preview.faces - others.toSet())
                val wall = assertNotNull(local.faceCalled(picked))
                assertTrue(wall.edges.any { it.curve is IntersectionCurve })
                assertEquals(full.faces.map { it.name }, local.faces.map { it.name })
                assertEquals(full.properties.volume, checkedProperties(local).volume, fit.linear)
                delta
            }
        }
        assertEquals(counted(10), counted(1_000))
    }
}
