package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.RadialStep
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GroovedBandTest {
    private val radius = 5.0
    private val width = 0.1
    private val step = 0.5
    private val axis = Frame.WORLD

    private fun grooved(): Body {
        val blank = cylinder(radius, 1.0, axis)
        val bevelled = Blends.chamfer(blank, blank.edges, width, "rim").orThrow()
        return (0..1).fold(bevelled) { body, i ->
            val theta = PI / 2 + i * PI / 6
            val place = Frame(Vec3(radius * cos(theta), radius * sin(theta), -1.0), axis.x, axis.y)
            val groove = cylinder(width, 3.0, place, "slot$i")
            Booleans.subtract(body, groove).orThrow()
        }
    }

    @Test
    fun aStripExtendsPastTheCylindersAtBothEdges() {
        val body = grooved()
        val face = body.faces.filter { it.forward && it.surface is Cylinder }.minBy { it.area() }
        val mover = RadialStep(body, face, Tolerance.DEFAULT)
        assertNull(mover.pastGrooves(width))
        assertNull(mover.pastGrooves(-step))
        val raised = assertNotNull(mover.pastGrooves(step))
        val top = assertNotNull(raised.faceCalled(face.name))
        assertNear(radius + step, (top.surface as Cylinder).radius)
        val gain = face.area() * step * (1.0 + step / (2 * radius))
        val actual = checkedProperties(raised).volume - checkedProperties(body).volume
        assertEquals(gain, actual, Tolerance.DEFAULT.linear * face.area())
        val changed = Shells.moveFace(body, face.name, step).orThrow()
        assertTrue(changed.faces.size == raised.faces.size)
        assertNear(actual, checkedProperties(changed).volume - checkedProperties(body).volume)
    }

    @Test
    fun onlyTheStripChoosesItsFourSupports() {
        val band = grooved()
        val face = band.faces.filter { it.forward && it.surface is Cylinder }.minBy { it.area() }

        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * radius, 2.0 * it, 0.0), "box$it") }
            val group = Body(band.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val change = RadialStep(group, face, Tolerance.DEFAULT) { edge ->
                visited++
                assertTrue(edge in face.edges)
                group.facesOn(edge)
            }
            val out = assertNotNull(change.pastGrooves(step))
            assertSame(distant, out.faceCalled(distant.name))
            return visited
        }

        assertEquals(4, reads(10))
        assertEquals(4, reads(1000))
    }
}
