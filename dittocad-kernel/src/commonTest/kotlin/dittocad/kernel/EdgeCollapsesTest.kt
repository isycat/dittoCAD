package dittocad.kernel

import dittocad.kernel.construct.EdgeCollapses
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EdgeCollapsesTest {
    @Test
    fun onlyFacesAtTheTwoEndsAreRebuilt() {
        val stock = box(1.0, 1.0, 1.0)
        val closing = stock.edges.first()
        val ends = listOf(closing.startVertex, closing.endVertex)
        val incident = ends.flatMap { stock.facesAt.getValue(it) }.map { it.name }.toSet()
        for (size in listOf(10, 1000)) {
            val far = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (it * 2.0), "far$it").faces }
            val body = Body(stock.faces + far)
            val change = EdgeCollapses(body, listOf(closing))
            val made = change.result()
            val corner = change.corners.single()
            assertEquals(closing.midpoint, corner.position)
            assertEquals(incident, made.facesAt.getValue(corner).map { it.name }.toSet())
            assertTrue(ends.all { made.edgesEnding(it).isEmpty() })
            assertTrue(made.facesOn(closing).isEmpty())
            assertEquals(body.faces.map { it.name }, made.faces.map { it.name })
            val replaced = body.faces.zip(made.faces).filter { (before, after) -> before !== after }
            assertEquals(incident.size, replaced.size)
            assertEquals(0, far.count { made.faceCalled(it.name) !== it })
            replaced.forEach { (before, after) ->
                assertSame(before.surface, after.surface)
                assertFalse(closing in after.edges)
                after.edges.forEach { edge ->
                    val uses = made.usesOf.getValue(edge)
                    assertEquals(2, uses.size)
                    assertTrue(uses.first().second.forward != uses.last().second.forward)
                }
            }
        }
    }
}
