package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.BevelPair
import dittocad.kernel.construct.GearTeeth
import dittocad.kernel.construct.Gears
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BevelGearTest {
    private val pinion = GearTeeth(2.0, 18, PI / 9, backlash = 0.1)
    private val wheel = pinion.copy(teeth = 24)
    private val width = 8.0
    private val bore = 3.0
    private val distance = hypot(pinion.pitchRadius, wheel.pitchRadius)
    private val scale = (distance - width) / distance

    private fun made(teeth: GearTeeth, other: GearTeeth, name: String) =
        Gears.bevel(BevelPair(teeth, other.teeth, PI / 2), width, bore, name).orThrow()

    @Test
    fun eachVolumeMatchesTheFrustumAndTheIntegratedTeeth() {
        for ((teeth, mate) in listOf(pinion to wheel, wheel to pinion)) {
            val gear = made(teeth, mate, "gear")
            assertEquals(emptyList(), BodyCheck.findings(gear))
            val properties = gear.properties
            val expected = integrated(teeth, mate)
            assertEquals(expected, properties.volume, properties.area * Gears.FLANK_ACCURACY)
        }
    }

    private fun integrated(teeth: GearTeeth, mate: GearTeeth): Double {
        val pitch = teeth.pitchRadius
        val angle = atan2(pitch, mate.pitchRadius)
        val depth = 1.25 * teeth.module
        val radius = pitch - depth * cos(angle)
        val height = mate.pitchRadius + depth * sin(angle)
        val taper = (1 - scale * scale * scale) / 3
        val core = PI * height * (radius * radius * taper - bore * bore * (1 - scale))
        val sine = sin(angle) * cos(teeth.pressureAngle)
        val cosine = sqrt(1 - sine * sine)
        fun involute(polar: Double): Double {
            if (cos(polar) >= cosine) return 0.0
            val roll = acos(cos(polar) / cosine)
            return roll / sine - atan2(sin(roll), sine * cos(roll))
        }
        val half = PI / (2 * teeth.teeth) - teeth.backlash / (2 * pitch) + involute(angle)

        // Each strip on the back cone sweeps a pyramid of height equal to the cone distance.
        fun strip(h: Double): Double {
            val polar = angle + atan(h / distance)
            return 2 * (pitch + h * cos(angle)) * (half - involute(polar))
        }
        val step = depth + teeth.module
        fun volume(n: Int): Double {
            val area = (0 until n).sumOf { strip(-depth + step * (it + 0.5) / n) } * (step / n)
            return core + teeth.teeth * area * distance * taper
        }
        val resolution = Tolerance.DEFAULT.linear * width * step
        return generateSequence(1) { it * 2 }.map(::volume).zipWithNext()
            .first { (previous, next) -> abs(previous - next) <= resolution }.second
    }

    @Test
    fun aPinionToothFitsTheWheelGapAtRightAngles() {
        val one = made(pinion, wheel, "pinion")
        val two = made(wheel, pinion, "wheel")
        val shafts = Transform(Vec3.Z, -Vec3.Y, Vec3.X, Vec3.ZERO)
        val mesh = shafts after Transform.rotation(Vec3.Z, PI / wheel.teeth)
        val other = two.transformed(mesh)
        val pitch = Vec3(pinion.pitchRadius, 0.0, wheel.pitchRadius) * ((1 + scale) / 2)
        assertEquals(Containment.INSIDE, one.locate(pitch, Tolerance.DEFAULT))
        assertEquals(Containment.INSIDE, two.locate(shafts.inverse().point(pitch), Tolerance.DEFAULT))
        assertEquals(Containment.OUTSIDE, other.locate(pitch, Tolerance.DEFAULT))
        assertTrue(Booleans.intersect(one, other).orThrow().isEmpty)
        val turning = one.transformed(Transform.rotation(Vec3.Z, PI / pinion.teeth))
        assertTrue(Booleans.intersect(turning, two.transformed(shafts)).orThrow().isEmpty)
    }

    @Test
    fun theSmallEndMustClearTheShaftAndTheApex() {
        val rim = pinion.pitchRadius - 1.25 * pinion.module * wheel.pitchRadius / distance
        fun invalid(width: Double, hole: Double) =
            Gears.bevel(BevelPair(pinion, wheel.teeth, PI / 2), width, hole, "pinion").orNull() == null
        assertTrue(invalid(distance, bore))
        assertTrue(invalid(width, scale * rim))
        assertTrue(invalid(width, -bore))
    }

    @Test
    fun aShaftWiderThanTheBoreMeetsOnlyTheSameLocalFaces() {
        val gear = made(pinion, wheel, "pinion")
        val shaftRadius = 4.0
        val shaft = cylinder(shaftRadius, distance, name = "shaft")
        val length = (wheel.pitchRadius + 1.25 * pinion.module * pinion.pitchRadius / distance) * (1 - scale)
        val overlap = PI * (shaftRadius * shaftRadius - bore * bore) * length
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (distance + 2.0 * it), "box$it").faces }
            val stock = Body(gear.faces + others)
            val before = BooleanWork.pairs
            val shared = Booleans.intersect(stock, shaft).orThrow()
            assertTrue(BodyCheck.findings(shared).isEmpty())
            assertEquals(overlap, shared.properties.volume, Tolerance.DEFAULT.linear * shared.properties.area)
            BooleanWork.pairs - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
