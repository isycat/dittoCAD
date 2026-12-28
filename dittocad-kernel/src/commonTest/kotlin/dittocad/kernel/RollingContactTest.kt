package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.rolledOn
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
import kotlin.test.assertTrue

class RollingContactTest {
    private val inner = Vec2(4.0, 5.0)
    private val right = 5.25
    private val limit = right - inner.x
    private val fit = Tolerance.DEFAULT

    private fun rib(radius: Double): Body {
        val foot = Vec2(0.0, 0.0)
        val across = (limit - radius).coerceAtMost(0.0)
        val reach = 1.0 + radius
        val centre = Vec2(right - radius, inner.y - sqrt(reach * reach - across * across))
        val touch = if (radius < limit) Vec2(4.0, 4.0) else inner + (centre - inner) * (1.0 / reach)
        val outline = buildList {
            add(Segment.LineTo(Vec2(0.0, 8.0)))
            add(Segment.LineTo(Vec2(3.0, 8.0)))
            add(Segment.LineTo(Vec2(3.0, 5.0)))
            add(Segment.ArcTo(touch, inner, true))
            if (radius < limit) add(Segment.LineTo(Vec2(centre.x, 4.0)))
            add(Segment.ArcTo(Vec2(right, centre.y), centre, false))
            add(Segment.LineTo(Vec2(right, 0.0)))
            add(Segment.LineTo(foot))
        }
        return Solids.extrude(Profile(ProfileLoop.Path(foot, outline)), Frame.WORLD, 12.0, "rib").orThrow()
    }

    private val source = rib(1.0)
    private val pick = source.faces.single { it.surface is Cylinder && it.forward }.name

    @Test
    fun rollingPastTheStripKeepsBothRadiiAndTheirCommonTangent() {
        for (size in listOf(1.2, limit, 1.3, 1.4)) {
            val expected = rib(size)
            val made = Rounds.resize(source, setOf(pick), size).orThrow()
            assertSolid(made, expected.properties.volume, expected.properties.area, expected.faces.size)
            assertEquals(size, assertNotNull(Rounds.roundOf(made, pick)).radius, fit.linear)
            if (size <= limit) continue
            val rim = assertNotNull(made.faceNamed(pick))
            val cove = made.faces.single { it.surface is Cylinder && !it.forward }
            val at = rim.edges.single { it in cove.edges }.midpoint
            assertEquals(1.0, (cove.surface as Cylinder).radius, fit.linear)
            assertTrue(rim.normalAt(at).distanceTo(cove.normalAt(at)) < fit.angular)
        }
    }

    @Test
    fun onlyFacesMeetingTheMovingRoundAreRebuilt() {
        val rounds = listOf(assertNotNull(Rounds.roundOf(source, pick)))
        val bare = Rounds.remove(source, setOf(pick)).orThrow()
        val base = Rounds.resize(source, setOf(pick), limit).orThrow()
        val expected = rib(1.4)
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (20.0 * it), "box$it").faces }
            val before = RoundWork.contactFaces
            val result = Body(bare.faces + boxes).rolledOn(rounds, 1.4, fit) { at ->
                assertEquals(limit, at, fit.linear)
                Body(base.faces + boxes)
            }
            val made = assertNotNull(result)
            assertEquals(5L, RoundWork.contactFaces - before)
            assertTrue(boxes.all { made.faceOfName(it.name) === it })
            assertEquals(expected.properties.volume + count, made.properties.volume, fit.linear)
        }
    }
}
