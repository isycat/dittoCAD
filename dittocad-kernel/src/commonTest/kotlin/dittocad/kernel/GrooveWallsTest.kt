package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.GrooveWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GrooveWallsTest {
    private val wall = 0.5
    private val depth = 1.25
    private val length = 4.0
    private val plate = box(8.0, 8.0, 4.0)
    private val frame = Frame(Vec3(4.0, 6.0, 4.0), Vec3.X, Vec3.Z)
    private val half = depth + wall
    private val section = Profile.polygon(listOf(Vec2(-half, wall), Vec2(0.0, -depth), Vec2(half, wall)))
    private val prism = Solids.extrude(section, frame, length, "slot").orThrow()
    private val body = Booleans.subtract(plate, prism).orThrow()
    private val ends = body.faces.filter { it.edges.size == 3 }
    private val fit = Tolerance.DEFAULT

    @Test
    fun bothWallsMeetAtTheirOffsetIntersectionAndReachTheOffsetEnds() {
        val groove = GrooveWalls(emptySet(), fit, body::facesOn)
        val (group, cut) = assertNotNull(groove.wall(body, ends.first(), wall))
        assertEquals(4, group.size)
        assertTrue(group.containsAll(ends))
        val height = depth + wall * sqrt(2.0)
        val volume = (length + 2.0 * wall) * height * height
        assertNear(volume, checkedProperties(cut).volume)
        for (face in group) {
            val (others, tool) = assertNotNull(groove.wall(body, face, wall))
            assertEquals(group.toSet(), others.toSet())
            assertNear(volume, checkedProperties(tool).volume)
        }
    }

    @Test
    fun anOpenedEndCannotCloseTheGroove() {
        val groove = GrooveWalls(setOf(ends.first().name), fit, body::facesOn)
        assertNull(groove.wall(body, ends.last(), wall))
    }

    @Test
    fun theEndReadsOnlyItsOwnGroove() {
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val groove = GrooveWalls(emptySet(), fit) { group.facesOn(it).also { seen++ } }
            assertNotNull(groove.wall(group, ends.first(), wall))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
