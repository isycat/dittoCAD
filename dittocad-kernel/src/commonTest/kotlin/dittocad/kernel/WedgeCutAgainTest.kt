package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WedgeCutAgainTest {
    private val fit = Tolerance.DEFAULT
    private val floor = Solids.box(Vec3(30.0, 30.0, 5.0), "floor", frame(-10.0, 0.0, -5.0)).orThrow()
    private val wall = Solids.box(Vec3(10.0, 30.0, 8.0), "wall", frame(-10.0, 0.0, 0.0)).orThrow()
    private val step = Booleans.union(floor, wall).orThrow()
    private val bore = Solids.cylinder(5.0, 12.0, "hole", frame(6.0, 15.0, -7.0)).orThrow()
    private val drilled = Booleans.subtract(step, bore).orThrow()
    private val was = Booleans.subtract(rounded(step, 2.5, "old"), bore).orThrow()
    private val rounds = Rounds.of(was).filter { it.face.value.startsWith("old") }

    private fun frame(x: Double, y: Double, z: Double) = Frame(Vec3(x, y, z), Vec3.X, Vec3.Y)

    private fun rounded(body: Body, radius: Double, name: String): Body {
        val foot = body.edges.single { edge ->
            val line = edge.curve as? Line
            line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < fit.linear && abs(edge.midpoint.z) < fit.linear
        }
        return Blends.fillet(body, listOf(foot), radius, name).orThrow()
    }

    @Test
    fun aSmallerFilletClearsTheOldBoreWithoutReadingOtherSolids() {
        assertTrue(Wedges.crossing(was, rounds, strict = false).any { it.second })
        val small = rounded(drilled, 0.5, "small")
        assertSame(small, Wedges.cutAgain(small, drilled, was, rounds, fit))
        fun reads(count: Int): Long {
            val boxes = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", frame(50.0 + it * 2.0, 0.0, 0.0)).orThrow().faces
            }
            val base = Body(boxes)
            val sharp = carriedBody(base, emptyMap(), drilled.faces)
            val blended = carriedBody(base, emptyMap(), small.faces)
            val before = FaceReads.faces
            val result = Wedges.cutAgain(blended, sharp, was, rounds, fit)
            val read = FaceReads.faces - before
            assertSame(blended, result)
            assertEquals(boxes + small.faces, result.faces)
            assertTrue(read in 1..small.faces.size.toLong())
            return read
        }
        assertEquals(reads(10), reads(1000))
    }

    @Test
    fun theBoreCutsThroughTheNewFilletAndKeepsTheOldRoundName() {
        val large = rounded(step, 2.5, "new")
        val cut = Wedges.cutAgain(large, drilled, was, rounds, fit)
        val expected = MassProperties.of(was)
        assertTrue(cut !== large)
        assertEquals(emptyList(), BodyCheck.findings(cut))
        assertEquals(expected.volume, MassProperties.of(cut).volume, fit.linear * expected.area)
        assertTrue(rounds.all { cut.faceCalled(it.face) != null })
    }
}
