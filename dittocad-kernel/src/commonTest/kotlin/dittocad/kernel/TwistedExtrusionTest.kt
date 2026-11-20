package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.GearForm
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.Lean
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Twist
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A profile carried along its normal while turning about it: helical and herringbone gears, and any profile so twisted. */
class TwistedExtrusionTest {
    private val square = Profile.polygon(listOf(Vec2(-3.0, -3.0), Vec2(3.0, -3.0), Vec2(3.0, 3.0), Vec2(-3.0, 3.0)))

    @Test
    fun aSquareTwistedAQuarterTurnIsASoundSolidOfItsAreaTimesItsHeightAndEndsTurned() {
        val body = Solids.twisted(square, Frame.WORLD, listOf(Twist(10.0, PI / 2)), "bar").orThrow()
        val properties = checkedProperties(body)
        assertNear(36.0 * 10.0, properties.volume, 1e-8, "volume")
        // The corner at (3, -3) ends a quarter turn on, at (3, 3), 10 up.
        assertTrue(body.vertices.any { it.position.distanceTo(Vec3(3.0, 3.0, 10.0)) < 1e-9 }, "the top turned")
        assertEquals(6, body.faces.size)
    }

    @Test
    fun theEdgesACornerRunsAlongAreItsHelixWithinTheTolerance() {
        val turn = 0.7
        val body = Solids.twisted(square, Frame.WORLD, listOf(Twist(12.0, turn)), "bar").orThrow()
        val rails = body.edges.filter { abs(it.endVertex.position.z - it.startVertex.position.z) > 1.0 }
        assertEquals(4, rails.size)
        rails.forEach { edge ->
            (0..20).map { edge.start + (edge.end - edge.start) * it / 20 }.forEach { t ->
                val p = edge.curve.point(t)
                val start = edge.startVertex.position
                val angle = atan2(start.y, start.x) + turn * (p.z / 12.0)
                val radius = hypot(start.x, start.y)
                assertNear(Vec3(radius * cos(angle), radius * sin(angle), p.z), p, 1e-8, "on its helix")
            }
        }
    }

    @Test
    fun aHelicalGearIsItsSpurProfileTurnedAsItsHelixAngleSaysAndSound() {
        val teeth = GearTeeth(module = 2.0, teeth = 11, pressureAngle = 20.0 * PI / 180)
        val profile = Gears.profile(teeth, GearForm.External(bore = 4.0)).orThrow()
        val width = 10.0
        // A helix of 20° at the pitch circle turns the teeth its width times tan 20° along that circle.
        val turn = width * tan(20.0 * PI / 180) / teeth.pitchRadius
        val body = Solids.twisted(profile, Frame.WORLD, listOf(Twist(width, turn)), "gear").orThrow()
        val properties = soundProperties(body)
        assertNear(area(profile) * width, properties.volume, 1e-8, "volume")
    }

    @Test
    fun aHerringboneGearTurnsOneWayThenBackAndIsSound() {
        val teeth = GearTeeth(module = 1.5, teeth = 9, pressureAngle = 20.0 * PI / 180)
        val profile = Gears.profile(teeth, GearForm.External()).orThrow()
        val turn = 6.0 * tan(30.0 * PI / 180) / teeth.pitchRadius
        val body = Solids.twisted(profile, Frame.WORLD, listOf(Twist(6.0, turn), Twist(6.0, -turn)), "gear").orThrow()
        val properties = soundProperties(body)
        assertNear(area(profile) * 12.0, properties.volume, 1e-8, "volume")
        // Both ends stand as the profile does: it turns back.
        val bottom = body.vertices.filter { it.position.z < 1e-9 }.map { Vec2(it.position.x, it.position.y) }.toSet()
        val top = body.vertices.filter { it.position.z > 12.0 - 1e-9 }
        assertTrue(top.all { t -> bottom.any { it.distanceTo(Vec2(t.position.x, t.position.y)) < 1e-9 } }, "the top over the bottom")
    }

    @Test
    fun anInternalHelicalGearIsSound() {
        val teeth = GearTeeth(module = 1.0, teeth = 34, pressureAngle = 20.0 * PI / 180)
        val profile = Gears.profile(teeth, GearForm.Internal(rim = 22.0)).orThrow()
        val body = Solids.twisted(profile, Frame.WORLD, listOf(Twist(5.0, 0.1)), "ring").orThrow()
        assertNear(area(profile) * 5.0, soundProperties(body).volume, 1e-8, "volume")
    }

    @Test
    fun aDiscLeaningAsideIsASoundSlantedCylinderOfItsAreaTimesItsHeightAndEndsAside() {
        val disc = Profile.circle(2.0)
        val body = Solids.leaning(disc, Frame.WORLD, listOf(Lean(5.0, Vec2(3.0, 1.0)), Lean(5.0, Vec2(-1.0, 0.0))), "post").orThrow()
        assertNear(PI * 4.0 * 10.0, checkedProperties(body).volume, 1e-8, "volume")
        val top = body.vertices.filter { it.position.z > 10.0 - 1e-9 }
        assertTrue(top.isNotEmpty() && top.all { abs(Vec2(it.position.x - 2.0, it.position.y - 1.0).length - 2.0) < 1e-9 }, "the top aside")
    }

    @Test
    fun aStretchWithoutLengthIsRefused() {
        val failed = assertIs<Outcome.Failed>(Solids.twisted(square, Frame.WORLD, listOf(Twist(0.0, 1.0)), "bar"))
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
    }

    /** [body]'s mass properties, once it passes every check of a sound solid; quicker than [checkedProperties], which reflects it too. */
    private fun soundProperties(body: Body): MassProperties {
        val findings = BodyCheck.findings(body)
        assertTrue(findings.isEmpty(), "invalid body: ${findings.joinToString("; ")}")
        return MassProperties.of(body)
    }

    private fun area(profile: Profile): Double = MassProperties.of(Solids.extrude(profile, Frame.WORLD, 1.0, "flat").orThrow()).volume
}
