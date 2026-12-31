package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RingRounds
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TwoFaceEndsTest {
    private fun rounded(start: Vec2, turn: Vec2, centre: Vec2, frame: Frame, name: String): Body {
        val rim = listOf(
            Segment.LineTo(Vec2(turn.x, start.y)),
            Segment.LineTo(turn),
            Segment.ArcTo(Vec2(centre.x, 10.0), centre, true),
            Segment.LineTo(Vec2(start.x, 10.0)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, rim)), frame, 12.0, name).orThrow()
    }

    private fun solids(): Pair<Body, Body> {
        val column = rounded(Vec2(0.0, 0.0), Vec2(10.0, 8.0), Vec2(8.0, 8.0), Frame.WORLD, "column")
        val across = Frame(Vec3(0.0, 11.0, 0.0), Vec3.X, Vec3.Z)
        val roof = rounded(Vec2(-1.0, -1.0), Vec2(12.0, 7.0), Vec2(9.0, 7.0), across, "roof")
        return Booleans.intersect(column, roof).orThrow() to roof
    }

    private fun sharpen(stock: Body): Body {
        val picked = stock.faces.single { (it.surface as? Cylinder)?.radius == 2.0 }
        assertEquals(5, stock.facesBeside(picked).size)
        val round = assertNotNull(Rounds.roundOf(stock, picked.name))
        return assertNotNull(RingRounds.removed(stock, setOf(picked.name), listOf(round), Tolerance.DEFAULT))
    }

    @Test
    fun aRoundEndingOnAFlatAndAnotherRoundLeavesBothRunningToTheSharpSide() {
        val (stock, roof) = solids()
        val made = sharpen(stock)
        val sharp = Booleans.intersect(box(10.0, 10.0, 12.0), roof).orThrow()
        val expected = checkedProperties(sharp)
        val actual = checkedProperties(made)
        assertNear(expected.volume, actual.volume)
        assertNear(expected.area, actual.area)
        assertEquals(sharp.faces.size, made.faces.size)
        val retained = made.faces.single { it.surface is Cylinder }
        val seam = Vec3(9.0, 10.0, 10.0)
        val ridge = Vec3(10.0, 10.0, 7.0 + sqrt(8.0))
        val corners = retained.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        listOf(seam, ridge).forEach { point ->
            assertTrue(corners.any { it.distanceTo(point) <= Tolerance.DEFAULT.linear }, "$point")
        }
    }

    @Test
    fun onlyTheFacesOfTheRunAndItsNeighboursAreChecked() {
        fun measured(count: Int): Long {
            val part = solids().first
            val picked = part.faces.single { (it.surface as? Cylinder)?.radius == 2.0 }
            val round = assertNotNull(Rounds.roundOf(part, picked.name))
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            val before = CheckWork.faces
            val made = assertNotNull(RingRounds.removed(group, setOf(picked.name), listOf(round), Tolerance.DEFAULT))
            val reads = CheckWork.faces - before
            assertSame(others.last(), made.faceCalled(others.last().name))
            return reads
        }
        val small = measured(10)
        assertTrue(small > 0)
        assertEquals(small, measured(1000))
    }
}
