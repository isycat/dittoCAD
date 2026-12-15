package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ClosingBores
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClosingBoresTest {
    private fun drilled(): Body {
        val block = Solids.box(Vec3(10.0, 6.0, 4.0), "plate").orThrow()
        return listOf(2.0, 8.0).fold(block) { body, x ->
            val frame = Frame(Vec3(x, 3.0, -1.0), Vec3.X, Vec3.Y)
            val tool = Solids.cylinder(1.0, 6.0, "drill$x", frame).orThrow()
            Booleans.subtract(body, tool).orThrow()
        }
    }

    @Test
    fun onlyTheHoleThatReachesItsAxisCloses() {
        val body = drilled()
        val (first, second) = body.faces.filter { it.surface is Cylinder }
        val close = ClosingBores(body, Tolerance.DEFAULT)
        assertNull(close.moved(first.name, -1.0))
        assertNull(close.moved(first.name, 0.5))
        for (distance in listOf(1.0, 1.5)) {
            val moved = Shells.moveFace(body, first.name, distance).orThrow()
            assertTrue(BodyCheck.findings(moved).isEmpty())
            assertEquals(240.0 - 4.0 * PI, moved.properties.volume, Tolerance.DEFAULT.linear)
            assertNull(moved.faceCalled(first.name))
            assertSame(second, moved.faceCalled(second.name))
        }
    }

    @Test
    fun aTubeKeepsItsOutsideWhenItsInsideCloses() {
        val blank = Solids.cylinder(3.0, 4.0, "tube").orThrow()
        val tool = Solids.cylinder(1.0, 6.0, "drill", Frame(Vec3.Z * -1.0, Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.subtract(blank, tool).orThrow()
        val outer = body.faces.single { it.surface is Cylinder && it.forward }
        val inner = body.faces.single { it.surface is Cylinder && !it.forward }
        assertNull(ClosingBores(body, Tolerance.DEFAULT).moved(outer.name, -3.0))
        val moved = Shells.moveFace(body, inner.name, 1.0).orThrow()
        assertTrue(BodyCheck.findings(moved).isEmpty())
        assertEquals(36.0 * PI, moved.properties.volume, Tolerance.DEFAULT.linear)
        assertSame(outer, moved.faceCalled(outer.name))
    }

    @Test
    fun onlyTheTwoMouthsAreAskedForTheirWalls() {
        val plate = drilled()
        val bore = plate.faces.first { it.surface is Cylinder }
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(plate.faces + boxes)
            var checked = 0
            val closing = ClosingBores(body, Tolerance.DEFAULT) {
                checked++
                body.facesOn(it)
            }
            val moved = assertNotNull(closing.moved(bore.name, 1.0))
            assertEquals(2, checked)
            assertSame(boxes.last(), moved.faceCalled(boxes.last().name))
            assertEquals(240.0 - 4.0 * PI + count, moved.properties.volume, Tolerance.DEFAULT.linear)
        }
    }
}
