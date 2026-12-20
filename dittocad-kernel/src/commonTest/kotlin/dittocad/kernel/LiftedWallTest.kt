package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LiftedWall
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LiftedWallTest {
    private val fit = Tolerance.DEFAULT
    private val axis = Frame(Vec3(-1.0, 0.0, 0.0), Vec3.Y, Vec3.Z)
    private val normal = (Vec3.Z - Vec3.Y).normalized()
    private val start = 0.5
    private val rise = 0.75
    private val width = 3.0

    private fun block(): Body {
        val zero = Vec2(0.0, -1.0)
        val sides = listOf(
            Segment.LineTo(Vec2(width, -1.0)),
            Segment.LineTo(Vec2(width, 0.0)),
            Segment.ArcTo(Vec2(width + 1.0, 1.0), Vec2(width + 1.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, 1.0)),
            Segment.LineTo(zero),
        )
        val frame = Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -3.0))
        return Solids.extrude(Profile(ProfileLoop.Path(zero, sides)), frame, 3.0, "block").orThrow()
    }

    private fun roof(height: Double): Body {
        val points = listOf(Vec2(-2.0, -4.0), Vec2(2.0, -4.0), Vec2(2.0, 2.0 + height), Vec2(-2.0, -2.0 + height))
        return Solids.extrude(Profile.polygon(points), axis, 6.0, "roof").orThrow()
    }

    private fun cap(body: Body) = body.faces.single { it.surface is Plane && it.normalAt(Vec3.ZERO).distanceTo(normal) < fit.angular }

    // Above y = 0 the width gains 1 - sqrt(1 - y²), for a height of start - y.
    private fun extra(): Double {
        val c = sqrt(1 - start * start)
        val arc = (start * c + asin(start)) / 2
        return start * start / 2 - start * arc + (1 - c * c * c) / 3
    }

    @Test
    fun theSearchFollowsOnlyTheOpeningAndItsCorners() {
        val core = Booleans.intersect(block(), roof(-start), fit).orThrow()
        val floor = cap(core)
        val upper = cap(roof(rise - start))
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val body = Body(core.faces + far)
            var seen = 0
            val lift = LiftedWall(floor, body, upper, "lift", fit) { body.facesOn(it).also { seen++ } }
            val volume = width * rise * (1 + start - rise / 2) + extra()
            assertEquals(volume, checkedProperties(assertNotNull(lift.tool())).volume, fit.linear)
            return seen
        }
        val small = visits(10)
        assertTrue(small >= floor.edges.size)
        assertEquals(small, visits(1000))
    }

    @Test
    fun aRoundThatEndsBelowTheLipStopsAtItsTangent() {
        val core = Booleans.intersect(block(), roof(-start), fit).orThrow()
        val floor = cap(core)
        val upper = cap(roof(rise - start))
        val tool = assertNotNull(LiftedWall(floor, core, upper, "lift", fit).tool())
        assertTrue(BodyCheck.findings(tool, fit).isEmpty())
        val volume = width * rise * (1 + start - rise / 2) + extra()
        assertEquals(volume, MassProperties.of(tool).volume, fit.linear)
        val round = tool.faces.single { it.surface is Cylinder }
        assertEquals(3, round.edges.size)
        val tip = Vec3(width, 0.0, 0.0)
        assertTrue(round.edges.any { it.distanceTo(tip) < fit.linear })
    }
}
