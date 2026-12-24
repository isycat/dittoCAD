package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BarrelRoof
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BarrelRoofTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 3.5
    private val length = 4.5
    private val centre = Vec3(length, 4.0, 0.0)

    private fun part(): Body {
        val plate = box(12.0, 8.0, 4.0, Vec3(0.0, 0.0, -2.0))
        val pole = Vec2(0.0, -radius)
        val sides = listOf(
            Segment.ArcTo(Vec2(radius, 0.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(radius, length)),
            Segment.LineTo(Vec2(0.0, length)),
            Segment.LineTo(pole),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frame = Frame(centre, Vec3.Y, -Vec3.X)
        val boss = Solids.revolve(Profile(ProfileLoop.Path(pole, sides)), frame, axis, TWO_PI, "boss").orThrow()
        val stock = Booleans.union(plate, boss).orThrow()
        val hole = cylinder(1.5, 9.0, Frame(Vec3(-1.0, 4.0, 0.0), Vec3.Y, Vec3.Z))
        return Booleans.subtract(stock, hole).orThrow()
    }

    @Test
    fun bothRoofsStayHollowAboveTheBoreAndUnderTheirRoundEnds() {
        val body = part()
        val shell = assertNotNull(DeMorganShell.hollow(body, wall, emptySet(), "shell", fit))
        checkedProperties(shell)
        val inside = radius - wall
        for (sign in listOf(1.0, -1.0)) {
            for (x in listOf(2.0, length, length + 1.0)) {
                val past = (x - length).coerceAtLeast(0.0)
                val height = sqrt(inside * inside - past * past)
                fun at(z: Double) = shell.locate(Vec3(x, centre.y, sign * z), fit)
                assertEquals(Containment.INSIDE, at(2.0 - wall / 2))
                assertEquals(Containment.BOUNDARY, at(2.0))
                assertEquals(Containment.OUTSIDE, at(2.5))
                assertEquals(Containment.BOUNDARY, at(height))
                assertEquals(Containment.INSIDE, at(height + wall / 2))
            }
        }
    }

    @Test
    fun onlyTheEdgesOfTheCapAndBarrelIdentifyTheRoof() {
        val body = part()
        val cap = body.faces.first { it.surface is Sphere }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(body.faces + others)
            var seen = 0
            val roof = assertNotNull(BarrelRoof.at(cap, fit) { group.facesOn(it).also { seen++ } })
            val tool = assertNotNull(roof.tool(wall, fit))
            assertEquals(Containment.INSIDE, tool.locate(Vec3(2.0, centre.y, 2.5), fit))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
