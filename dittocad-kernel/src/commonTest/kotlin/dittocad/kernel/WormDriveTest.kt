package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Gears
import dittocad.kernel.construct.WormTeeth
import dittocad.kernel.construct.Worms
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WormDriveTest {
    private val teeth = WormTeeth(1, PI, 5.0, PI / 9, 0.05)
    private val left = teeth.copy(starts = 2, lead = -2 * PI)
    private val length = 8.0
    private val count = 40
    private val width = 3.0
    private val pitchRadius = 20.0

    @Test
    fun theAxialFlanksSweepTheSameVolumeWithEitherHand() {
        val slope = tan(teeth.pressureAngle)
        val a = 3.75
        val b = 6.0
        val intercept = PI / 2 - teeth.backlash + 2 * teeth.pitchRadius * slope
        val integral = intercept * (b * b - a * a) / 2 - 2 * slope * (b * b * b - a * a * a) / 3
        val volume = length * (PI * a * a + 2 * integral)
        listOf(teeth, left).forEach { gear ->
            val shaft = Worms.worm(gear, length, "worm").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(shaft))
            assertEquals(volume, shaft.properties.volume, shaft.properties.area * Gears.FLANK_ACCURACY)
            val flank = samples(shaft).filter { hypot(it.x, it.y) in a..b }
            assertTrue(flank.isNotEmpty())
            for (p in flank) {
                val angle = atan2(-p.y, -p.x)
                val along = p.z - angle * gear.lead / TWO_PI
                val delta = distanceToFlank(gear, along, hypot(p.x, p.y))
                assertEquals(0.0, delta, Gears.FLANK_ACCURACY)
            }
        }
    }

    @Test
    fun theThroatFollowsTheHobAcrossTheWidth() {
        // Integrate the largest angle swept by the cutter at each radius and height, independently of the contact equations.
        listOf(teeth to 3768.379038, left to 3768.281576).forEach { (gear, volume) ->
            val wheel = Worms.wheel(gear, count, width, "wheel").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(wheel))
            assertEquals(volume, wheel.properties.volume, wheel.properties.area * Gears.FLANK_ACCURACY)
            val points = samples(wheel)
            val root = points.minOf { hypot(it.x, it.y) }
            val atEnd = points.filter { it.z == width / 2 }.minOf { hypot(it.x, it.y) }
            assertEquals(18.75, root, Gears.FLANK_ACCURACY)
            assertTrue(atEnd > root)
            assertEquals(6.25, hypot(25 - atEnd, width / 2), Gears.FLANK_ACCURACY)
        }
    }

    @Test
    fun thePairRunsClearAndHalfAPitchOutItInterferes() {
        listOf(teeth, left).forEach { gear ->
            val wheel = Worms.wheel(gear, count, width, "wheel").orThrow()
            val points = samples(wheel).filter { it.x > 0 && abs(it.y) <= length / 2 + gear.pitch }
            val phases = (0..32).map { TWO_PI * it / (32 * gear.starts) }
            val gap = phases.minOf { clearance(gear, points, it, 0.0) }
            assertEquals(gear.backlash / 2, gap, Gears.FLANK_ACCURACY)
            assertTrue(clearance(gear, points, 0.0, gear.pitch / 2) < 0)
        }
    }

    private fun samples(body: Body): List<Vec3> = body.faces.mapNotNull { it.surface as? BSplineSurface }.flatMap { side ->
        val u = side.knotsU.distinct()
        val v = side.knotsV.distinct()
        u.flatMap { s -> v.map { t -> side.point(Vec2(s, t)) } }
    }

    private fun clearance(gear: WormTeeth, points: List<Vec3>, turn: Double, error: Double): Double {
        val advance = gear.lead * turn / TWO_PI
        val spin = -advance / pitchRadius
        val c = cos(spin)
        val s = sin(spin)
        return points.mapNotNull { p ->
            val d = gear.pitchRadius + pitchRadius - (p.x * c - p.y * s)
            val y = p.x * s + p.y * c
            val radius = hypot(d, p.z)
            if (abs(y) > length / 2 || radius >= gear.tipRadius) return@mapNotNull null
            assertTrue(radius > gear.rootRadius)
            distanceToFlank(gear, y + advance + error - gear.lead * atan2(p.z, d) / TWO_PI, radius)
        }.min()
    }

    private fun distanceToFlank(gear: WormTeeth, axial: Double, radius: Double): Double {
        val centre = round(axial / gear.pitch) * gear.pitch
        return abs(axial - centre) - (gear.pitch / 4 - gear.backlash / 2 - (radius - gear.pitchRadius) * tan(gear.pressureAngle))
    }

    @Test
    fun theThreadNeedsACoreAndTheWheelNeedsACrest() {
        assertIs<Outcome.Failed>(Worms.worm(teeth.copy(pitchRadius = 1.0), length, "shaft"))
        assertIs<Outcome.Failed>(Worms.worm(teeth.copy(starts = 0), length, "shaft"))
        assertIs<Outcome.Failed>(Worms.wheel(teeth, count, 10.0, "wheel"))
        assertIs<Outcome.Failed>(Worms.wheel(teeth.copy(backlash = 2.0), count, width, "wheel"))
    }
}
