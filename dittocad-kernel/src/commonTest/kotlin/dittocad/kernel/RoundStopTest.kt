package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.RollingBall
import dittocad.kernel.blend.RoundStop
import dittocad.kernel.blend.RoundStopWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.WholeRound
import dittocad.kernel.blend.keepsCutter
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoundStopTest {
    private val tolerance = Tolerance.DEFAULT
    private val blank = box(24.0, 12.0, 4.0, name = "blank")

    private fun Body.front() = edges.filter {
        it.curve is Line && abs(it.midpoint.z - 4.0) < tolerance.linear && abs(it.midpoint.y) < tolerance.linear
    }

    private fun boss(surface: Surface) = WholeRound.solid(surface, blank, "boss", tolerance)

    private fun walls(y: Double): List<Surface> {
        val base = Frame.fromZ(Vec3(12.0, y, 4.0), Vec3.Z)
        return listOf(
            Cylinder(base, 4.0),
            Cylinder(Frame.fromZ(base.origin, Vec3(0.0, 0.4, 1.0).normalized()), 4.0),
            Cone(base, 4.0, 0.25),
            Sphere(Frame.fromZ(Vec3(12.0, y, 3.0), Vec3.X), 4.0),
        )
    }

    @Test
    fun eitherSideStopsOnTheBossWithoutLeavingACap() {
        val rounded = Blends.fillet(blank, blank.front(), 1.0, "ref").orThrow()
        for (wall in walls(2.0) + walls(-2.0)) {
            val post = boss(wall)
            val both = Booleans.union(rounded, post).orThrow()
            val stock = Booleans.union(blank, post).orThrow()
            // The plane through the boss bisects the material taken away before adding the boss.
            val half = (stock.properties.volume - both.properties.volume) / 2.0
            val sides = stock.front()
            assertEquals(2, sides.size)
            for (edge in sides) {
                val made = assertNotNull(CarriedCut.of(stock, listOf(edge), Section.Round(1.0), "f", tolerance, trimmed = true))
                assertEquals(half, stock.properties.volume - made.properties.volume, tolerance.linear)
                assertFalse(made.keepsCutter(stock, "f"))
                assertTrue(made.faces.single { it.name.value.startsWith("f") }.surface is Cylinder)
                val far = sides.single { it !== edge }
                assertTrue(far.midpoint.distanceTo(made.front().single().midpoint) <= tolerance.linear)
                assertEquals(emptyList(), BodyCheck.findings(made))
            }
        }
    }

    @Test
    fun aWallBeyondTheRadiusDoesNotRepeatTheCut() {
        val cone = Cone(Frame.fromZ(Vec3(12.0, -2.8, 4.0), Vec3.Z), 4.0, 0.25)
        val post = boss(cone)
        val stock = Booleans.union(blank, post).orThrow()
        val rounded = Blends.fillet(blank, blank.front(), 1.0, "ref").orThrow()
        val both = Booleans.union(rounded, post).orThrow()
        val edge = stock.front().minBy { it.midpoint.x }
        val before = Booleans.runs
        val made = assertNotNull(CarriedCut.of(stock, listOf(edge), Section.Round(1.0), "f", tolerance))
        assertEquals(2L, Booleans.runs - before)
        val half = (stock.properties.volume - both.properties.volume) / 2.0
        assertEquals(half, stock.properties.volume - made.properties.volume, tolerance.linear)
        assertFalse(made.keepsCutter(stock, "f"))
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    @Test
    fun aFillingStopsAtTheBore() {
        val outer = box(36.0, 28.0, 80.0, Vec3(-6.0, -8.0, -40.0), "outer")
        val post = boss(walls(2.0).first())
        val pocket = Booleans.union(blank, post).orThrow()
        val stock = Booleans.subtract(outer, pocket).orThrow()
        val rounded = Blends.fillet(blank, blank.front(), 1.0, "ref").orThrow()
        val both = Booleans.union(rounded, post).orThrow()
        val half = (pocket.properties.volume - both.properties.volume) / 2.0
        val edge = stock.front().minBy { it.midpoint.x }
        val made = assertNotNull(CarriedCut.of(stock, listOf(edge), Section.Round(1.0), "f", tolerance))
        assertEquals(half, made.properties.volume - stock.properties.volume, tolerance.linear)
        assertFalse(made.keepsCutter(stock, "f"))
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    private fun stop(body: Body, edge: Edge): RoundStop? {
        val end = listOf(edge.startVertex, edge.endVertex).maxBy { it.position.x }
        val ball = RollingBall(edge, body.usesOf.getValue(edge), Section.Round(1.0), "f", tolerance)
        return RoundStop.of(body, ball, end, tolerance)
    }

    @Test
    fun theWallMustReachBothRails() {
        val narrow = Cylinder(Frame.fromZ(Vec3(12.0, -3.5, 4.0), Vec3.Z), 4.0)
        val stock = Booleans.union(blank, boss(narrow)).orThrow()
        assertNull(stop(stock, stock.front().minBy { it.midpoint.x }))
    }

    @Test
    fun onlyTheSectionAndItsBordersAreRead() {
        val stock = Booleans.union(blank, boss(walls(2.0).first())).orThrow()
        val edge = stock.front().minBy { it.midpoint.x }
        val expected = assertNotNull(stop(stock, edge))
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(stock.faces + boxes)
            val sections = RoundStopWork.sections
            val borders = RoundStopWork.boundaries
            val found = assertNotNull(stop(body, edge))
            assertTrue(expected.wall === found.wall)
            assertEquals(expected.reach, found.reach)
            assertEquals(3L, RoundStopWork.sections - sections)
            assertEquals(2L, RoundStopWork.boundaries - borders)
        }
    }
}
