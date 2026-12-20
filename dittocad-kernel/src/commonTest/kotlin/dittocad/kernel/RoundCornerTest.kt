package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.RoundCorner
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class RoundCornerTest {
    private val radius = 0.3

    private fun corner(): Body {
        val blank = box(4.0, 4.0, 4.0, name = "block")
        val edges = blank.edges.filter { it.startVertex.position == Vec3.ZERO || it.endVertex.position == Vec3.ZERO }
        return Blends.fillet(blank, edges, radius, "round").orThrow()
    }

    @Test
    fun threeCylindersReplaceOneSphericalOctant() {
        val part = corner()
        val picked = part.faces.single { it.surface is Sphere }
        val move = RoundCorner(part, Tolerance.DEFAULT)
        val advance = if (picked.forward) -radius else radius
        assertNull(move.joined(picked, advance / 2))
        val joined = assertNotNull(move.joined(picked, advance))
        val volume = checkedProperties(joined).volume
        val before = checkedProperties(part).volume
        // One octant of the intersection of three equal cylinders, less the ball.
        val expected = radius * radius * radius * (2 - sqrt(2.0) - PI / 6)
        assertNear(expected, volume - before)
        assertEquals(part.faces.size - 1, joined.faces.size)
    }

    @Test
    fun onlyTheThreeRimsAreRead() {
        val part = corner()
        val picked = part.faces.single { it.surface is Sphere }
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val change = RoundCorner(group, Tolerance.DEFAULT) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(change.joined(picked, -radius))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(3, reads(10))
        assertEquals(3, reads(1000))
    }
}
