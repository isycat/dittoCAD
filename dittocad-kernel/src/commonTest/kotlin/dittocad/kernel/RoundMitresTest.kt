package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundMitresTest {
    private val base = box(40.0, 40.0, 6.0, Vec3(-10.0, -10.0, -6.0), "base")
    private val pad = box(20.0, 20.0, 10.0, name = "pad")
    private val upright = pad.edges.single { it.midpoint == Vec3(0.0, 0.0, 5.0) }

    private fun foot(on: Body, radius: Double): Body {
        val block = Booleans.union(base, on).orThrow()
        val edges = block.edges.filter { edge ->
            val p = edge.midpoint
            p.z == 0.0 && p.x in 0.0..<20.0 && p.y in 0.0..<20.0
        }
        return Blends.fillet(block, edges, radius, "foot").orThrow()
    }

    private fun remove(radius: Double, count: Int): Long {
        val corner = Blends.fillet(pad, listOf(upright), radius, "corner").orThrow()
        val rounded = foot(corner, radius)
        val expected = foot(pad, radius)
        val pick = rounded.faces.single { it.name.value.startsWith("corner") }.name
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(40.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(rounded.faces + others.flatMap { it.faces })
        val before = RoundWork.mitreNeighbours
        val made = Rounds.remove(body, setOf(pick)).orThrow()
        val checks = RoundWork.mitreNeighbours - before
        val result = if (count == 0) checkedProperties(made) else made.properties
        val seam = made.edges.single { it.curve is Ellipse }
        assertTrue(made.facesOn(seam).all { it.surface is Cylinder })
        assertEquals(expected.faces.size + count * 6, made.faces.size)
        assertNear(expected.properties.volume + count, result.volume)
        assertNear(expected.properties.area + count * 6.0, result.area)
        return checks
    }

    @Test
    fun theFootMeetsInAMitreWhereTheUprightWas() {
        listOf(1.0, 2.0, 3.0).forEach { remove(it, 0) }
    }

    @Test
    fun onlyTheNeighboursOfTheUprightAreReadForTheMitre() {
        val small = remove(2.0, 10)
        assertTrue(small > 0)
        assertEquals(small, remove(2.0, 1000))
    }
}
