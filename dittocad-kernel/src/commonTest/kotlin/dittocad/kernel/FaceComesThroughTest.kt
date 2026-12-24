package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.rimsPast
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A ball on a neck, the two run together by a round, with a slot milled across it whose curved wall cuts into the round. */
class FaceComesThroughTest {
    private val ballRadius = 4.5
    private val cutter = 8.5

    private fun ballOnNeck(): Body {
        val round = 1.0
        val neck = 2.0
        val centre = Vec2(-sqrt((ballRadius + round) * (ballRadius + round) - (neck + round) * (neck + round)), neck + round)
        val outline = listOf(
            Segment.ArcTo(centre * (ballRadius / (ballRadius + round)), Vec2(0.0, 0.0), counterclockwise = true),
            Segment.ArcTo(Vec2(centre.x, neck), centre, counterclockwise = false),
            Segment.LineTo(Vec2(-12.0, neck)),
            Segment.LineTo(Vec2(-12.0, 0.0)),
            Segment.LineTo(Vec2(ballRadius, 0.0)),
        )
        val profile = Profile(ProfileLoop.Path(Vec2(ballRadius, 0.0), outline))
        return Solids.revolve(profile, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2.0 * PI, "ball").orThrow()
    }

    private fun milled(radius: Double): Body {
        val at = Frame.fromZ(Vec3(-1.0, -1.0, -10.435), Vec3.Y)
        return Booleans.subtract(ballOnNeck(), Solids.cylinder(radius, 2.0, "slot", at).orThrow()).orThrow()
    }

    private fun Body.wall(): Face = faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius) > cutter - 1.0 } == true }

    @Test
    fun aWallThatLeavesTheRoundItCutRunsOnAcrossTheBall() {
        val before = milled(cutter)
        val wall = before.wall()
        val round = before.faces.single { it.surface is Torus }
        val cut = Blends.edgesBetween(before, wall.name, round.name).single()
        val by = 0.5
        val moved = Shells.moveFace(before, wall.name, by).orThrow()
        val fresh = milled(cutter - by)
        assertTrue(BodyCheck.findings(moved).isEmpty())
        assertEquals(before.faces.size, moved.faces.size)
        assertEquals(MassProperties.of(fresh).volume, MassProperties.of(moved).volume, 1e-6)
        assertTrue(Blends.edgesBetween(moved, wall.name, round.name).isEmpty())

        val (foot, top) = rimsPast(before, moved, wall, moved.wall()).getValue(round.name).single()
        assertEquals(cut, foot)
        assertTrue(moved.facesOn(top).any { it.surface is Sphere })
    }

    @Test
    fun aWallStillInTheRoundKeepsMeetingIt() {
        val before = milled(cutter)
        val wall = before.wall()
        val by = 0.02
        val moved = Shells.moveFace(before, wall.name, by).orThrow()
        assertEquals(MassProperties.of(milled(cutter - by)).volume, MassProperties.of(moved).volume, 1e-6)
        assertTrue(rimsPast(before, moved, wall, moved.wall()).isEmpty())
    }
}
