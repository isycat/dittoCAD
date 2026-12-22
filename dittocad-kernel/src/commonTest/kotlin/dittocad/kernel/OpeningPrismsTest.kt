package dittocad.kernel

import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.OpeningPrisms
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.facesMeeting
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OpeningPrismsTest {
    private val t = 0.5
    private val fit = Tolerance(linear = 0.0008)

    private fun ledge(slope: Double): Body {
        val points = listOf(
            Vec2(0.0, 0.0),
            Vec2(12.0, 0.0),
            Vec2(12.0, 4.0),
            Vec2(8.0, 4.0),
            Vec2(8.0 + 4 * slope, 8.0),
            Vec2(0.0, 8.0),
        )
        return Prisms.of(Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Profile.polygon(points), 6.0, "bar").orThrow()
    }

    private fun opening(body: Body) = setOf(body.faces.single { it.bounds.min.z == 8.0 }.name)

    private fun wall(body: Body) = body.faces.single { it.bounds.min.z == 4.0 && it.bounds.max.z == 8.0 }

    @Test
    fun bothOffsetsMeetAtTheRecessAndTheMouthEndsInItsPlane() {
        for (slope in listOf(-0.001, 0.0, 0.001)) {
            val part = ledge(slope)
            val open = opening(part)
            val primary = Shells.shell(part, t, open, "shell", fit).orThrow()
            val fallback = assertNotNull(DeMorganShell.hollow(part, t, open, "inside", fit))
            val stock = 6 * (12 * 4 + 8 * 4 + 8 * slope)
            val shift = t * hypot(1.0, slope)
            val above = 4.5 * (7.5 - shift + 1.75 * slope)
            val expected = stock - 5 * (3 * 11 + above)
            for (made in listOf(primary, fallback)) {
                assertNear(expected, checkedProperties(made).volume)
                val corner = Vec3(8.0 - t * slope - shift, -t, 4.0 - t)
                assertNear(corner, made.vertices.minBy { it.position.distanceTo(corner) }.position)
            }
        }
    }

    @Test
    fun theCutterDoesNotReachThroughOtherStock() {
        val part = ledge(0.001)
        val block = box(0.1, 0.1, 0.1, Vec3(7.6, -2.0, 8.1), "block")
        val obstructed = Body(part.faces + block.faces)
        val prisms = OpeningPrisms(obstructed, opening(part), t, fit)
        assertNull(prisms.extended(wall(part), "wall"))
    }

    @Test
    fun theTwoLocalQueriesSkipUnrelatedSolids() {
        val part = ledge(0.001)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + others)
            val prisms = OpeningPrisms(body, opening(part), t, fit)
            val seen = mutableListOf<Int>()
            val tool = prisms.extended(wall(part), "wall") { box, margin ->
                body.facesMeeting(box, margin).also { seen += it.size }
            }
            checkedProperties(assertNotNull(tool))
            seen
        }
        assertEquals(listOf(4, 4), counts.first())
        assertEquals(counts.first(), counts.last())
    }
}
