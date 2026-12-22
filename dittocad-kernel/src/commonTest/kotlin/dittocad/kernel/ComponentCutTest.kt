package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.CompoundTool
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComponentCutTest {
    private fun plate(sides: Int): Body {
        val width = sides + 6.0
        val edge = (0..sides).map { Vec2(3.0 + it, if (it % 2 == 0) 0.0 else 0.5) }
        val outline = listOf(Vec2(0.0, 0.0)) + edge + listOf(Vec2(width, 0.0), Vec2(width, 3.0), Vec2(0.0, 3.0))
        return Solids.extrude(Profile.polygon(outline), Frame.WORLD, 2.0, "plate").orThrow()
    }

    private fun sameCut(stock: Body, parts: List<Body>): Pair<Body, Long> {
        val tool = CompoundTool(parts)
        val before = BooleanWork.faces
        val cut = tool.subtractFrom(stock).orThrow()
        val arranged = BooleanWork.faces - before
        val full = Booleans.subtract(stock, Body(parts.flatMap { it.faces })).orThrow()
        assertTrue(BodyCheck.findings(cut).isEmpty())
        assertEquals(full.faces.map { it.name }, cut.faces.map { it.name })
        assertNear(full.properties.volume, cut.properties.volume)
        assertNear(full.properties.area, cut.properties.area)
        assertNear(full.properties.centroid, cut.properties.centroid)
        return cut to arranged
    }

    @Test
    fun twoSlotsArrangeTheSameFacesRegardlessOfTheSidesBetweenThem() {
        val counts = listOf(10, 1000).map { sides ->
            val stock = plate(sides)
            val left = box(1.0, 5.0, 4.0, Vec3(1.0, -1.0, -1.0), "left")
            val right = box(1.0, 5.0, 4.0, Vec3(sides + 4.0, -1.0, -1.0), "right")
            val (cut, count) = sameCut(stock, listOf(right, left))
            assertNear(stock.properties.volume - 12.0, cut.properties.volume)
            assertTrue(count > 0)
            count
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aToolWhollyInsideTheStockStillMakesAVoidBesideACrossingTool() {
        val sides = 10
        val stock = plate(sides)
        val inside = box(1.0, 1.0, 1.0, Vec3(sides + 4.0, 1.0, 0.5), "inside")
        val across = box(1.0, 1.0, 2.0, Vec3(1.0, 1.0, 1.0), "across")
        val (cut, _) = sameCut(stock, listOf(inside, across))
        assertNear(stock.properties.volume - 2.0, cut.properties.volume)
        assertEquals(2, cut.shells.size)
    }

    @Test
    fun facesWhollyInsideOneToolAreKeptInTheArrangement() {
        val small = box(1.0, 1.0, 1.0, Vec3(1.0, 1.0, 1.0), "small")
        val large = box(4.0, 4.0, 4.0, Vec3(8.0, 0.0, 0.0), "large")
        val around = box(3.0, 3.0, 3.0, name = "around")
        val across = box(1.0, 1.0, 2.0, Vec3(9.0, 1.0, 3.0), "across")
        val between = box(1.0, 1.0, 1.0, Vec3(5.0, 1.0, 1.0), "between")
        val (cut, _) = sameCut(Body(small.faces + between.faces + large.faces), listOf(around, across))
        assertNear(64.0, cut.properties.volume)
        assertEquals(2, cut.shells.size)
        assertTrue(between.faces.all { cut.faceOfName(it.name) === it })
    }
}
