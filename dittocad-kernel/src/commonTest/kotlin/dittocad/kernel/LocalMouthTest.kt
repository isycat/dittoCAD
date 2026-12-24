package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.localMouth
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.facesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalMouthTest {
    @Test
    fun theTwoCutsOverlapAndRemoveExactlyTheCavity() {
        val fit = Tolerance.DEFAULT
        val stock = box(6.0, 6.0, 6.0)
        val cavity = box(2.0, 2.0, 5.25, Vec3(2.0, 2.0, 1.0), "void")
        val pad = box(2.0, 2.0, 1.0, Vec3(2.0, 2.0, 5.0), "pad")
        val opening = pad.faces.maxBy { it.bounds.minZ }
        val expected = Booleans.subtract(stock, cavity, fit).orThrow()
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(cavity.faces + far)
            var seen = 0
            val cuts = localMouth(opening, 0.5, "shell", fit) { bounds ->
                group.facesMeeting(bounds, fit.linear).also { seen += it.size }.isNotEmpty()
            }
            val (inside, outside) = assertNotNull(cuts)
            val core = Booleans.subtract(cavity, inside, fit).orThrow()
            val mouth = Booleans.intersect(cavity, outside, fit).orThrow()
            val closed = Booleans.subtract(stock, core, fit).orThrow()
            val cut = Booleans.subtract(closed, mouth, fit).orThrow()
            assertNear(expected.properties.volume, checkedProperties(cut).volume)
            assertNear(expected.properties.area, cut.properties.area)
            assertEquals(1, cut.shells.size)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
