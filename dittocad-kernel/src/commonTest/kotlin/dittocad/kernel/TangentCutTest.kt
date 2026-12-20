package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The reference report 61: a cut that only touches a face, tangent to it, leaves the face whole, with no edge where they touch. */
class TangentCutTest {
    private val plate = box(70.0, 40.0, 20.0, name = "F1")
    private val front = FaceName("F1.side0")
    private val right = FaceName("F1.side1")

    /** A hole of radius 8 through the plate's thickness, its axis at ([x], [y]). */
    private fun hole(x: Double, y: Double) = cylinder(8.0, 40.0, Frame(Vec3(x, y, -10.0), Vec3.X, Vec3.Y), "F3")

    /** One face under its own name, every edge of it on its rectangle's sides: none runs across it where the cut touches. */
    private fun assertWhole(body: Body, face: FaceName) {
        val named = body.faces.filter { face in it.origins || it.name == face }
        assertEquals(listOf(face), named.map { it.name }, "one face, under its own name")
        val whole = named.single()
        val (low, high) = whole.bounds.min to whole.bounds.max
        val onSide = { p: Vec3 ->
            listOf(p.x to (low.x to high.x), p.y to (low.y to high.y), p.z to (low.z to high.z))
                .filter { (_, span) -> span.second - span.first > 1e-9 }
                .any { (value, span) -> abs(value - span.first) < 1e-9 || abs(value - span.second) < 1e-9 }
        }
        assertTrue(whole.edges.all { onSide(it.midpoint) }, "an edge runs across ${whole.name}: ${whole.edges.map { it.midpoint }}")
    }

    @Test
    fun aHoleTouchingASideFromInsideLeavesItWhole() {
        listOf(hole(35.0, 8.0) to front, hole(62.0, 20.0) to right).forEach { (tool, touched) ->
            val drilled = Booleans.subtract(plate, tool).orThrow()
            assertSolid(drilled, 70.0 * 40.0 * 20.0 - PI * 64.0 * 20.0, MassProperties.of(drilled).area)
            assertWhole(drilled, touched)
            val wall = drilled.faces.single { it.name.value.startsWith("F3.side0") }
            assertEquals(2, wall.loops.size, "the hole's wall is one band, not cut where it touches the side")
        }
    }

    @Test
    fun aCylinderTouchingASideFromOutsideTakesNothingAndLeavesItWhole() {
        val untouched = Booleans.subtract(plate, hole(35.0, -8.0)).orThrow()
        assertSolid(untouched, 70.0 * 40.0 * 20.0, 2 * (70.0 * 40.0 + 70.0 * 20.0 + 40.0 * 20.0), faces = 6)
        assertWhole(untouched, front)
    }

    @Test
    fun twoRodsTouchingAlongALineJoinAsTwoWholeShells() {
        val first = cylinder(5.0, 30.0, name = "a")
        val second = cylinder(5.0, 30.0, Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, Vec3.Y), "b")
        val joined = Booleans.union(first, second).orThrow()
        assertSolid(joined, 2 * PI * 25.0 * 30.0, 2 * (2 * PI * 25.0 + 2 * PI * 5.0 * 30.0), faces = 6, shells = 2)
        assertTrue(joined.faces.none { "~" in it.name.value }, "${joined.faces.map { it.name }}")
    }
}
