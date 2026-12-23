package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.PocketRim
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class PocketRimTest {
    private val rim = PocketRim(Tolerance.DEFAULT)

    private fun socket(): Body {
        val stock = box(2.0, 2.0, 2.0, Vec3(-1.0, -1.0, 4.0), "seat")
        val key = box(1.0, 1.0, 2.0, Vec3(-0.5, -0.5, 5.0), "key")
        return Booleans.subtract(stock, key).orThrow()
    }

    @Test
    fun openingTheWholeEndLeavesTheSameWallWithAndWithoutABlindSocket() {
        val blank = cylinder(5.0, 6.0)
        val cutter = box(1.0, 1.0, 2.0, Vec3(-0.5, -0.5, 5.0), "key")
        val stock = Booleans.subtract(blank, cutter).orThrow()
        val end = stock.faces.single { it.surface is Plane && it.loops.size == 2 }
        val shell = FaceSlabs(0.5, Tolerance.DEFAULT).hollow(stock, setOf(end.name))
        assertEquals(1, shell.shells.size)
        assertNear(PI * (5.0 * 5.0 * 6.0 - 4.5 * 4.5 * 5.5), checkedProperties(shell).volume)
    }

    @Test
    fun aPocketStillConnectedToTheOuterWallStays() {
        val part = socket()
        val end = part.faces.single { it.loops.size == 2 }
        assertSame(part, rim.attached(end, part))
    }

    @Test
    fun onlyTheDetachedSocketLeavesWithTheOpenedEnd() {
        val blank = cylinder(5.0, 6.0)
        val bore = cylinder(4.0, 6.0, Frame(Vec3.Z, Vec3.X, Vec3.Y), "inside")
        val outside = Booleans.subtract(blank, bore).orThrow()
        val lip = outside.faces.single { it.surface is Plane && it.loops.size == 2 }
        val outer = lip.loops.maxBy { (it.coedges.first().edge.curve as Circle).radius }
        val cup = socket()
        val top = cup.faces.single { it.loops.size == 2 }
        val hole = top.loops.minBy { abs(it.coedges.first().startVertex.position.x) }
        val opened = Face(top.surface, top.forward, listOf(outer, hole), top.name)
        val holeTool = box(0.5, 0.5, 0.5, Vec3(-0.25, -0.25, 4.25), "void")
        val enclosed = Booleans.subtract(cup, holeTool).orThrow()
        val nested = Body(outside.faces + enclosed.faces)
        assertSame(nested, rim.attached(opened, nested))
        val split = Face(top.surface, top.forward, listOf(outer, hole), lip.name)
        val piece = Face(top.surface, top.forward, top.loops, top.name, setOf(split.name))
        val socketFaces = cup.faces.map { if (it === top) piece else it }
        val counts = listOf(10, 1000).map { count ->
            val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "box$it").faces }
            val original = Body(outside.faces + cup.faces + rest)
            assertEquals(outside.faces + rest, rim.attached(opened, original).faces)
            val part = Body(outside.faces + socketFaces + rest)
            assertEquals(2, part.facesAnswering(split.name).size)
            var seen = 0
            val result = rim.attached(split, part) { face -> part.facesBeside(face).also { seen++ } }
            assertEquals(outside.faces + rest, result.faces)
            assertNear(outside.properties.volume + count, result.properties.volume)
            seen
        }
        assertEquals(listOf(cup.faces.size, cup.faces.size), counts)
    }
}
