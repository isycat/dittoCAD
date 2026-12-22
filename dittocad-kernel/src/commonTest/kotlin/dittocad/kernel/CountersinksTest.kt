package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountersinksTest {
    private val thickness = 0.5
    private val a = 1.0 + thickness
    private val b = 1.1 + thickness * sqrt(2.0)

    private fun drilled(spacing: Double, reversed: Boolean = false): Body {
        val section = listOf(Vec2(0.0, -1.0), Vec2(1.0, -1.0), Vec2(1.0, 7.9), Vec2(2.1, 9.0), Vec2(0.0, 9.0))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = cylinder(10.0, 8.0, Frame.WORLD, "stock")
        val edge = ring.edges.single { (it.curve as? Circle)?.radius == 10.0 && it.midpoint.z == 8.0 }
        val rounded = Blends.fillet(ring, listOf(edge), 0.3, "round").orThrow()
        return (-1..1).fold(rounded) { body, i ->
            val frame = Frame(Vec3.X * (i * spacing), Vec3.X, if (reversed) -Vec3.Z else Vec3.Z)
            val outline = if (reversed) section.map { Vec2(it.x, -it.y) }.asReversed() else section
            val tool = Solids.revolve(Profile.polygon(outline), frame, axis, 2 * PI, "drill$i").orThrow()
            Booleans.subtract(body, tool).orThrow()
        }
    }

    private fun opening(body: Body) = body.faces.single { it.surface is Plane && it.bounds.center.z > 4.0 }

    @Test
    fun separatedTouchingAndOverlappingBoresKeepTheirNormalThickness() {
        for (spacing in listOf(3.7, 3.1, 3.0, 2.9)) {
            val part = drilled(spacing, spacing <= 3.0)
            val open = setOf(opening(part).name)
            val shell = Shells.shell(part, thickness, open, "shell").orThrow()
            val direct = assertNotNull(DeMorganShell.hollow(part, thickness, open, "inside", Tolerance.DEFAULT))
            val depth = b - a
            val inner = 7.5 * 9.5 * 9.5
            val bore = (7.5 - depth) * a * a + depth * (a * a + a * b + b * b) / 3
            val mid = spacing / 2
            val lens = (7.5 - depth) * overlap(a, mid) + integral(b, mid) - integral(a, mid)
            val removed = checkedProperties(part).volume - checkedProperties(shell).volume
            assertNear(PI * (inner - 3 * bore) + 2 * lens, removed)
            assertNear(checkedProperties(shell).volume, checkedProperties(direct).volume)
            val rims = shell.edges.mapNotNull { it.curve as? Circle }.filter { it.radius == a && it.frame.origin.z > thickness }
            assertTrue(rims.isNotEmpty())
            rims.forEach { assertNear(8.0 - depth, it.frame.origin.z) }
        }
    }

    // Area shared by two equal discs a half-spacing either side of the middle, and its integral in the radius.
    private fun overlap(r: Double, h: Double): Double = if (r <= h) 0.0 else 2 * (r * r * acos(h / r) - h * sqrt(r * r - h * h))

    private fun integral(r: Double, h: Double): Double =
        if (r <= h) 0.0 else 2 * (r * r * r * acos(h / r) - 2 * h * r * sqrt(r * r - h * h) + h * h * h * acosh(r / h)) / 3

    @Test
    fun theSectionReadsOnlyTheTwoRimsAndNeedsAnOpenMouth() {
        val part = drilled(3.7)
        val top = opening(part)
        val cone = part.faces.first { it.surface is Cone }
        assertNull(TaperedRims(emptySet(), Tolerance.DEFAULT, part::facesOn).section(cone, thickness))
        val tube = part.facesBeside(cone).single { it.surface is Cylinder }
        val both = TaperedRims(setOf(top.name, tube.name), Tolerance.DEFAULT, part::facesOn)
        assertNull(both.section(cone, thickness))
        val reads = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val countersinks = TaperedRims(setOf(top.name), Tolerance.DEFAULT) { edge ->
                seen++
                body.facesOn(edge)
            }
            assertNotNull(countersinks.section(cone, thickness))
            seen
        }
        assertEquals(listOf(2, 2), reads)
    }
}
