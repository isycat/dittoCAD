package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.joinedRims
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplitRimRemovalTest {
    private fun ring(turn: Double, lastRadius: Double = 2.0): Body {
        val start = Vec2(4.0, 0.0)
        val centre = Vec2(8.0, 6.0)
        val arcs = (1..2).map {
            val angle = it * PI / 6
            Segment.ArcTo(centre + Vec2(cos(angle), sin(angle)) * 2.0, centre, true)
        }
        val last = centre + (arcs.last().end - centre) * ((2.0 - lastRadius) / 2.0)
        val top = last + Vec2(0.0, lastRadius)
        val path = listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.LineTo(Vec2(10.0, 6.0))) +
            arcs + listOf(Segment.ArcTo(top, last, true), Segment.LineTo(Vec2(4.0, top.y)), Segment.LineTo(start))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile(ProfileLoop.Path(start, path)), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, turn, "ring").orThrow()
    }

    @Test
    fun aRimSplitAcrossItsSectionComesOffAsOneRound() {
        listOf(PI, 2 * PI).forEach { turn ->
            val ring = ring(turn)
            val patches = ring.faces.filter { it.surface is Torus }.map { it.name }.toSet()
            assertEquals(3, patches.size)
            (patches.map { setOf(it) } + listOf(patches)).forEach { pick ->
                val sharp = Rounds.remove(ring, pick).orThrow()
                assertTrue(sharp.faces.none { it.surface is Torus })
                assertNear(turn * (10.0 * 10.0 - 4.0 * 4.0) * 8.0 / 2, checkedProperties(sharp).volume)
            }
        }
    }

    @Test
    fun aTangentChangeOfRadiusStaysSeparate() {
        val ring = ring(PI, 1.0)
        val patches = ring.faces.filter { it.surface is Torus }
        val pick = patches.first { (it.surface as Torus).minor > 1.5 }
        val joined = assertNotNull(ring.joinedRims(setOf(pick.name), Tolerance.DEFAULT))
        val radii = joined.body.faces.mapNotNull { (it.surface as? Torus)?.minor }.sorted()
        assertEquals(2, radii.size)
        assertNear(1.0, radii.first())
        assertNear(2.0, radii.last())
        assertNear(ring.properties.volume, checkedProperties(joined.body).volume)
    }

    @Test
    fun joiningTheRimReadsOnlyItsPatches() {
        val ring = ring(PI)
        val patches = ring.faces.filter { it.surface is Torus }.map { it.name }
        fun reads(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0 + it * 2.0, 0.0, 0.0), "other$it") }
            val body = Body(ring.faces + others.flatMap { it.faces })
            val before = RoundWork.rimPatches
            val joined = assertNotNull(body.joinedRims(setOf(patches.first()), Tolerance.DEFAULT))
            val whole = joined.names.single()
            patches.forEach { assertEquals(whole, joined.body.facesAnswering(it).single().name) }
            return RoundWork.rimPatches - before
        }
        assertEquals(3L, reads(10))
        assertEquals(3L, reads(1000))
    }
}
