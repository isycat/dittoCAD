package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.PairedGroove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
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

class PairedGrooveTest {
    private val fit = Tolerance.DEFAULT
    private val half = 0.1
    private val radius = 0.5
    private val height = 8.0
    private val corner = height - radius - half * sqrt(3.0)

    private fun grooved(gap: Double, r: Double): Body {
        val stock = Solids.cylinder(10.0, 12.0, "bar", Frame(-Vec3.Z * 6.0, Vec3.X, Vec3.Y)).orThrow()
        val left = Vec2(-gap, corner + gap * sqrt(3.0) + 2 * r)
        val right = Vec2(gap, left.y)
        val top = Vec2((12.0 - corner) / sqrt(3.0), 12.0)
        val a = left - Vec2(sqrt(3.0), 1.0) * (r / 2)
        val b = right + Vec2(sqrt(3.0), -1.0) * (r / 2)
        val start = Vec2(-top.x, top.y)
        val path = buildList {
            add(Segment.LineTo(a))
            if (gap > 0.0) {
                add(Segment.ArcTo(left - Vec2(0.0, r), left, true))
                add(Segment.LineTo(right - Vec2(0.0, r)))
            }
            add(Segment.ArcTo(b, right, true))
            add(Segment.LineTo(top))
            add(Segment.LineTo(start))
        }
        val tool = Solids.extrude(Profile(ProfileLoop.Path(start, path)), Frame(Vec3.X * 12.0, Vec3.Z, Vec3.Y), 24.0, "cut").orThrow()
        return Booleans.subtract(stock, tool).orThrow()
    }

    @Test
    fun eitherFilletCanConsumeTheFloorAndTheOppositeRound() {
        val before = grooved(half, radius)
        val rise = height + radius - corner
        val expected = (2 * rise + sqrt(rise * rise - 3 * half * half)) / 3
        val reference = grooved(0.0, expected)
        val rounds = before.faces.filter { it.surface is Cylinder && !it.forward }
        assertEquals(2, rounds.size)
        rounds.forEach { round ->
            val after = Shells.moveFace(before, round.name, radius).orThrow()
            assertTrue(BodyCheck.findings(after).isEmpty())
            assertEquals(reference.faces.size, after.faces.size)
            val arc = after.faces.single { it.surface is Cylinder && !it.forward }
            assertTrue(rounds.all { it.name in arc.origins })
            val surface = arc.surface as Cylinder
            assertEquals(expected, surface.radius, fit.linear)
            assertEquals(0.0, surface.signedDistance((round.surface as Cylinder).frame.origin), fit.linear)
            assertEquals(MassProperties.of(reference).volume, MassProperties.of(after).volume, fit.linear)
        }
    }

    @Test
    fun onlyTheGrooveIsReadAndASmallMoveKeepsTheFloor() {
        val stock = grooved(half, radius)
        val round = stock.faces.first { it.surface is Cylinder && !it.forward }
        assertNull(PairedGroove(stock, fit).moved(round, 0.01))
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val change = PairedGroove(group, fit) { group.facesOn(it).also { faces -> read += faces.size } }
            assertNotNull(change.moved(round, radius))
            return read
        }
        val small = visits(10)
        assertTrue(small > 0)
        assertEquals(small, visits(1000))
    }
}
