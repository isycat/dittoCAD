package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.GrooveEnds
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class GrooveEndsTest {
    private val depth = 0.25
    private val frame = Frame(-Vec3.X * 12.0, Vec3.Y, Vec3.Z)

    private fun stock(d: Double): Body {
        val radius = 10.0 - d
        val tip = 10.0 - d
        val intercept = 16.0 - sqrt(2.0) * d
        val section = listOf(
            Vec2(0.0, d),
            Vec2(radius, d),
            Vec2(radius, intercept - radius),
            Vec2(intercept - tip, tip),
            Vec2(0.0, tip),
        )
        return Solids.revolve(
            Profile.polygon(section),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "stock",
        ).orThrow()
    }

    private fun rounded(d: Double): Profile {
        val centre = Vec2(8.5, 6.98)
        val r = 0.5 + d
        val base = Vec2(12.0, 6.5 - d)
        return Profile(
            ProfileLoop.Path(
                base,
                listOf(
                    Segment.LineTo(Vec2(base.x, centre.y + r)),
                    Segment.LineTo(Vec2(centre.x, centre.y + r)),
                    Segment.ArcTo(Vec2(centre.x - r, centre.y), centre, true),
                    Segment.LineTo(Vec2(centre.x - r, base.y)),
                    Segment.LineTo(base),
                ),
            ),
        )
    }

    private fun slanted(d: Double): Profile {
        val end = 0.9 + sqrt(1.25) * d
        val low = 8.0 - d
        return Profile.polygon(
            listOf(Vec2(low, 3.0 - d), Vec2(12.0, 3.0 - d), Vec2(12.0, 6.0 + end), Vec2(low, low / 2 + end)),
        )
    }

    private fun grooved(d: Double, tool: (Double) -> Profile): Body {
        val solid = stock(d)
        val cutter = Solids.extrude(tool(d), frame, 24.0, "cut").orThrow()
        return Booleans.subtract(solid, cutter).orThrow()
    }

    private fun checkOffset(tool: (Double) -> Profile, d: Double) {
        val before = grooved(0.0, tool)
        val after = Shells.offset(before, -d).orThrow()
        val expected = grooved(d, tool)
        assertEquals(expected.faces.size, after.faces.size)
        assertNear(checkedProperties(expected).volume, checkedProperties(after).volume, Tolerance.DEFAULT.linear)
    }

    @Test
    fun aShallowOffsetLeavesBothFlanks() {
        checkOffset(::rounded, 0.005)
        checkOffset(::slanted, 0.05)
    }

    @Test
    fun onlyLostCornersAreQueried() {
        val stock = grooved(0.0, ::rounded)
        val round = stock.faces.single { it.surface is Cylinder && !it.forward }
        val flank = stock.facesBeside(round).single { it.surface is Plane && it.edges.size == 2 }
        val corners = flank.loops.single().coedges.map { it.startVertex }.toSet()
        val tolerance = Tolerance.DEFAULT
        val move = OffsetMove({ -depth }, tolerance, closing = true)
        val shallow = OffsetMove({ -0.005 }, tolerance, closing = true)
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            val ends = GrooveEnds(group, tolerance)
            assertNull(ends.joined(shallow, corners, group.facesAt::getValue))
            var visits = 0
            val (changed, made) = assertNotNull(
                ends.joined(move, corners) {
                    visits++
                    group.facesAt.getValue(it)
                },
            )
            val distant = others.last().faces.last()
            assertSame(distant, changed.faceCalled(distant.name))
            assertNull(changed.faceCalled(flank.name))
            assertEquals(2, changed.facesOn(made.single()).size)
            return visits
        }
        assertEquals(1, visits(10))
        assertEquals(1, visits(1000))
    }

    @Test
    fun aFlankEndsWhereItsRoundMeetsTheCone() {
        checkOffset(::rounded, depth)
    }

    @Test
    fun aFlankReachesTheBevelAcrossTheCylindricalWall() {
        checkOffset(::slanted, depth)
    }
}
