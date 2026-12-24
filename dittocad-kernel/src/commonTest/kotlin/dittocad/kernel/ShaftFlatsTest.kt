package dittocad.kernel

import dittocad.kernel.construct.CoveredRound
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.ShaftFlats
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShaftFlatsTest {
    private val radius = 5.0
    private val round = 0.2
    private val height = 3.2
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT
    private val shaft = Solids.extrude(profile(), Frame.WORLD, 4.0, "shaft").orThrow()

    private fun profile(): Profile {
        val inner = radius - round
        val y = height - round
        val x = sqrt(inner * inner - y * y)
        val start = Vec2(x, height)
        val centre = Vec2(0.0, 0.0)
        val upper = Vec2(-x, y)
        val lower = Vec2(-x, -y)
        val scale = radius / inner
        return Profile(
            ProfileLoop.Path(
                start,
                listOf(
                    Segment.LineTo(Vec2(-x, height)),
                    Segment.ArcTo(upper * scale, upper, true),
                    Segment.ArcTo(lower * scale, centre, true),
                    Segment.ArcTo(Vec2(-x, -height), lower, true),
                    Segment.LineTo(Vec2(x, -height)),
                    Segment.ArcTo(upper * -scale, upper * -1.0, true),
                    Segment.ArcTo(lower * -scale, centre, true),
                    Segment.ArcTo(start, lower * -1.0, true),
                ),
            ),
        )
    }

    @Test
    fun bothTangentRailsCoverEachSmallBlend() {
        val corners = shaft.faces.filter { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - round) <= fit.linear } == true }
        assertEquals(4, corners.size)
        val closed = CoveredRound(wall, fit, shaft::facesOn)
        assertTrue(corners.all(closed::covers))
    }

    @Test
    fun theOffsetFlatsMeetTheOffsetCylinderWithoutReadingOtherShafts() {
        val end = shaft.faces.single { it.bounds.minZ > 0.0 }
        val loop = end.loops.single().reversed()
        val path = Prisms.outline(end).orThrow().second.outer.reversed() as ProfileLoop.Path
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(shaft.faces + far)
            var seen = 0
            val form = ShaftFlats(wall, fit) { group.facesOn(it).also { seen++ } }
            val inset = assertNotNull(form.inset(end, loop, path)) as ProfileLoop.Path
            val arcs = inset.segments.filterIsInstance<Segment.ArcTo>()
            assertEquals(2, arcs.size)
            val centre = arcs.first().centre
            val flats = inset.segments.filterIsInstance<Segment.LineTo>()
            assertEquals(2, flats.size)
            inset.segments.forEach { assertNear(radius - wall, it.end.distanceTo(centre)) }
            val half = sqrt((radius - wall) * (radius - wall) - (height - wall) * (height - wall))
            inset.pieces.filter { it.second is Segment.LineTo }.forEach { (start, line) ->
                assertNear(2 * half, line.end.distanceTo(start))
            }
            seen
        }
        assertEquals(listOf(loop.coedges.size, loop.coedges.size), counts)
    }
}
