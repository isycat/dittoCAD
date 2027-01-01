package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ChainPass
import dittocad.kernel.blend.seamPasses
import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SharedSectionTest {
    private fun divided(tilt: Double): Body {
        val block = box(8.0, 5.0, 4.0)
        val corner = block.edges.single { it.midpoint == Vec3(8.0, 0.0, 2.0) }
        val curved = Blends.fillet(block, listOf(corner), 3.0, "bend").orThrow()
        val stock = Body(curved.faces.map { if (it.surface is Cylinder) splinedArc(it) else it })
        val place = Transform.translation(Vec3(5.0, 0.0, 0.0)) after Transform.rotation(Vec3.Z, tilt)
        val tool = box(10.0, 10.0, 10.0, Vec3(0.0, -2.0, -2.0), "tool").transformed(place)
        val cuts = Arrangement(stock, tool, Tolerance.DEFAULT)
        return Body(
            stock.faces.flatMap { face ->
                cuts.split(face).mapIndexed { index, piece -> Face(piece, FaceName("${face.name.value}.$index")) }
            },
        )
    }

    private fun selected(body: Body) = body.edges.filter { it.midpoint.z == 0.0 && it.midpoint.y < 1.0 }

    @Test
    fun aBallCrossingBothSeamsAtOnceLeavesOneSection() {
        val plain = divided(0.0)
        val whole = Blends.fillet(plain, Blends.tangentEdges(plain, selected(plain).take(1)), 1.0, "round").orThrow()
        val volume = checkedProperties(whole).volume
        for (tilt in listOf(-1e-10, 1e-10)) {
            val body = divided(tilt)
            val picked = Blends.tangentEdges(body, selected(body).take(1))
            assertEquals(3, picked.size)
            val passes = ChainPass.among(body, picked, { 1.0 }, "round", Tolerance.DEFAULT)
            assertTrue(passes.isEmpty())
            for (edges in listOf(picked, picked.reversed())) {
                val result = Blends.filletMade(body, edges, 1.0, "round").orThrow()
                assertEquals(3, result.faces.count { it.name.value.startsWith("round[") })
                assertNear(volume, checkedProperties(result).volume)
            }
        }
    }

    @Test
    fun aBallCrossingOneSeamFirstSweepsBetweenThem() {
        val stock = divided(0.05)
        val picked = selected(stock)
        val counts = listOf(10, 1000).map { count ->
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(0.0, 0.0, 10.0 + it * 2.0), "box$it") }
            val body = Body(stock.faces + others.flatMap { it.faces })
            val before = seamPasses.count
            val result = Blends.fillet(body, picked, 1.0, "round").orThrow()
            assertEquals(others.size * 6 + 14, result.faces.size)
            seamPasses.count - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
