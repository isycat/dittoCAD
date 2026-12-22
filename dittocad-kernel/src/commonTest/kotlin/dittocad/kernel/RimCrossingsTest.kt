package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.ShiftMove
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.EdgeContacts
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RimCrossingsTest {
    private val fit = Tolerance.DEFAULT

    private fun plate(): Body {
        val start = Vec2(1.0, 0.5)
        val slot = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(3.3, 0.5)),
                Segment.LineTo(Vec2(3.3, 1.6)),
                Segment.ArcTo(Vec2(2.3, 2.6), Vec2(2.3, 1.6), true),
                Segment.LineTo(Vec2(1.0, 2.6)),
                Segment.LineTo(start),
            ),
        )
        val profile = Profile(Profile.circle(5.0).outer, listOf(slot))
        val blank = Solids.extrude(profile, Frame.WORLD, 5.0, "plate").orThrow()
        val rims = blank.edges.filter { it.isClosed }
        return Blends.fillet(blank, rims, 1.0, "rim").orThrow()
    }

    @Test
    fun onlyTheMovingSlotAndTheRimsNeedContacts() {
        val work = listOf(10, 1000).map { count ->
            val stock = plate()
            val flank = stock.faces.single { it.surface is Plane && abs(it.bounds.center.x - 3.3) < fit.linear }
            val roll = stock.faces.single { abs(((it.surface as? Cylinder)?.radius ?: 0.0) - 1.0) < fit.linear }
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (5.0 + it * 2.0), "away$it").faces }
            val body = Body(stock.faces + far)
            val move = ShiftMove(setOf(flank.name, roll.name), Vec3.X * 0.5, fit, body.bounds.size.length)
            val crossings = MoveWork.contacts
            val sought = EdgeContacts.sought
            val made = Resurfacing(body, move, fit).result()
            assertTrue(far.all { made.faceCalled(it.name) === it })
            assertEquals(2, made.faces.count { it.surface is Torus && it.edges.size > 2 })
            (MoveWork.contacts - crossings) to (EdgeContacts.sought - sought)
        }
        assertTrue(work.first().first > 0 && work.first().second > 0)
        assertEquals(work.first(), work.last())
    }

    @Test
    fun aRoundedSlotBreaksThroughTheRolledRimFromEitherSide() {
        val stock = plate()
        val flank = stock.faces.single { it.surface is Plane && abs(it.bounds.center.x - 3.3) < fit.linear }
        val roll = stock.faces.single { abs(((it.surface as? Cylinder)?.radius ?: 0.0) - 1.0) < fit.linear }
        val moved = setOf(flank.name, roll.name)
        for (first in listOf(flank, roll)) {
            val body = Body(listOf(first) + stock.faces.filterNot { it === first })
            val move = ShiftMove(moved, Vec3.X * 0.5, fit, body.bounds.size.length)
            val made = Resurfacing(body, move, fit).result()
            assertTrue(BodyCheck.findings(made).isEmpty())
            val rims = made.faces.filter { it.surface is Torus }
            assertEquals(2, rims.size)
            val past = sqrt(17.0) - 4.0
            val rise = sqrt(1.0 - past * past)
            for ((rim, z) in rims.sortedBy { it.bounds.center.z }.zip(listOf(1.0 - rise, 4.0 + rise))) {
                val tip = rim.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().single { vertex ->
                    made.facesAt.getValue(vertex).map { it.name }.containsAll(moved)
                }
                assertNear(Vec3(3.8, 1.6, z), tip.position, fit.linear)
            }
            for (height in listOf(0.0, 5.0)) {
                assertEquals(1, made.faces.single { it.surface is Plane && abs(it.bounds.center.z - height) < fit.linear }.loops.size)
            }
        }
    }
}
