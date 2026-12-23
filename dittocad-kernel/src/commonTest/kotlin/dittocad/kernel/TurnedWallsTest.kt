package dittocad.kernel

import dittocad.kernel.construct.HollowSections
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RadialLine
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WallRun
import dittocad.kernel.construct.coveredFlank
import dittocad.kernel.construct.hollowUnderTeeth
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TurnedWallsTest {
    private val tolerance = Tolerance.DEFAULT

    private fun toothed(count: Int): Body {
        val pitch = 2 * PI / count
        fun at(r: Double, a: Double) = Vec2(r * cos(a), r * sin(a))
        val start = at(3.0, -pitch / 4)
        val sides = (0 until count).flatMap { i ->
            val end = if (i == count - 1) start else at(3.0, (i + 1) * pitch - pitch / 4)
            listOf(
                Segment.LineTo(at(3.25, i * pitch)),
                Segment.LineTo(at(3.0, i * pitch + pitch / 4)),
                Segment.ArcTo(end, Vec2(0.0, 0.0), true),
            )
        }
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, 4.0, "teeth").orThrow()
    }

    @Test
    fun aThickWallUnderNarrowTeethClosesTheOpening() {
        for (count in listOf(48, 96)) {
            val body = toothed(count)
            val picked = body.faces.first { it.surface is Cylinder }
            val result = Shells.shell(body, 0.5, setOf(picked.name), "hollow").orThrow()
            assertEquals(2, result.shells.size)
            assertEquals(body.faces.size + 3, result.faces.size)
            assertNear(body.properties.volume - PI * 2.5 * 2.5 * 3.0, checkedProperties(result).volume)
        }
    }

    private fun flank(body: Body) = body.faces.first { face ->
        face.surface is Plane && face.edges.size == 4 && face.edges.all { it.curve is Line }
    }

    @Test
    fun aCoveredFlankLeavesTheSameHollowAsTheRoot() {
        val body = toothed(96)
        val pick = flank(body)
        val result = Shells.shell(body, 0.5, setOf(pick.name), "hollow").orThrow()
        assertEquals(2, result.shells.size)
        assertEquals(body.faces.size + 3, result.faces.size)
        assertNear(body.properties.volume - PI * 2.5 * 2.5 * 3.0, checkedProperties(result).volume)
        assertNull(hollowUnderTeeth(body, pick.name, 0.2, "thin", tolerance))
    }

    @Test
    fun onlyTheFlanksNeighboursTellWhetherTheWallCoversIt() {
        val part = toothed(96)
        val pick = flank(part)
        for (count in listOf(10, 1000)) {
            val others = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", Frame.WORLD.copy(origin = Vec3(8.0 + 2.0 * i, 0.0, 0.0))).orThrow()
            }
            val group = Body(part.faces + others.flatMap { it.faces })
            var seen = 0
            assertNotNull(coveredFlank(pick, 0.5, tolerance) { group.facesBeside(it).also { seen++ } })
            assertEquals(1, seen)
        }
    }

    @Test
    fun aThinWallStillReachesTheTeeth() {
        val body = toothed(48)
        val picked = body.faces.first { it.surface is Cylinder }
        assertNull(hollowUnderTeeth(body, picked.name, 0.01, "thin", tolerance))
    }

    @Test
    fun aPinAndACollarLeaveTwoHollowsWhenTheNeckCloses() {
        val runs = listOf(
            WallRun(0.0, 5.0, RadialLine(1.0, 0.0), true),
            WallRun(0.0, 5.0, RadialLine(3.0, 0.0), false),
            WallRun(0.0, 2.0, RadialLine(2.5, 0.0), true),
            WallRun(2.0, 4.0, RadialLine(4.0, 0.0), true),
            WallRun(4.0, 5.0, RadialLine(2.5, 0.0), true),
            WallRun(5.0, 8.0, RadialLine(6.0, -1.0), true),
        )
        val profiles = assertNotNull(HollowSections(tolerance).loops(runs))
        assertEquals(2, profiles.size)
        assertEquals(setOf(Vec2(1.0, 0.0), Vec2(1.0, 5.0), Vec2(0.0, 6.0), Vec2(0.0, 0.0)), profiles.first().toSet())
        assertEquals(setOf(Vec2(4.0, 2.0), Vec2(4.0, 4.0), Vec2(3.0, 2.0), Vec2(3.0, 4.0)), profiles.last().toSet())
    }
}
