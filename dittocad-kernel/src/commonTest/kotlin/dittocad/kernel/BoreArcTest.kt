package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BoreArcTest {
    private val base = box(40.0, 40.0, 6.0, Vec3(-10.0, -10.0, -6.0), "base")
    private val pad = box(20.0, 20.0, 10.0, name = "pad")
    private val upright = pad.edges.single { it.midpoint == Vec3(0.0, 0.0, 5.0) }
    private val corner = Blends.fillet(pad, listOf(upright), 3.0, "corner").orThrow()
    private val block = Booleans.union(base, corner).orThrow()
    private val foot = block.edges.filter { edge ->
        val p = edge.midpoint
        p.z == 0.0 && p.x in 0.0..<20.0 && p.y in 0.0..<20.0
    }
    private val rolled = Blends.fillet(block, foot, 2.0, "roll").orThrow()

    private fun drill(radius: Double, count: Int): Long {
        val bore = cylinder(radius, 20.0, Frame(Vec3(3.0, 3.0, -8.0), Vec3.X, Vec3.Y), "hole")
        val expected = Booleans.subtract(block, bore).orThrow()
        val drilled = Booleans.subtract(rolled, bore).orThrow()
        val picks = drilled.faces.filter { it.name.value.startsWith("roll") }.map { it.name }.toSet()
        assertEquals(3, picks.size)
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(40.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(drilled.faces + others.flatMap { it.faces })
        val before = MoveWork.arcChecks
        val made = Rounds.remove(body, picks).orThrow()
        val checks = MoveWork.arcChecks - before
        val result = if (count == 0) checkedProperties(made) else made.properties
        assertEquals(expected.faces.size + count * 6, made.faces.size)
        assertNear(expected.properties.volume + count, result.volume)
        assertNear(expected.properties.area + count * 6.0, result.area)
        return checks
    }

    @Test
    fun theBoreKeepsItsBoundaryEitherSideOfHalfATurn() {
        drill(3.8, 0)
        drill(4.25, 0)
        drill(4.9, 0)
    }

    @Test
    fun onlyTheCutWallNeedsItsTurnChecked() {
        val small = drill(4.25, 10)
        assertTrue(small > 0)
        assertEquals(small, drill(4.25, 1000))
    }
}
