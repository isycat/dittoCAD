package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** DIN 3975 form ZA. Lead is signed, positive for a right hand. The pressure angle and backlash are axial. */
data class WormTeeth(val starts: Int, val lead: Double, val pitchRadius: Double, val pressureAngle: Double, val backlash: Double = 0.0) {
    val pitch: Double get() = abs(lead) / starts
    val module: Double get() = pitch / PI
    val rootRadius: Double get() = pitchRadius - Gears.DEDENDUM * module
    val tipRadius: Double get() = pitchRadius + Gears.ADDENDUM * module

    internal fun halfThickness(radius: Double): Double {
        val half = pitch / 4
        return half - (radius - pitchRadius) * tan(pressureAngle)
    }
}

/** Both axes are Z and both faces straddle the origin. Put the worm on +X at the sum of the pitch radii, its axis along +Y. */
object Worms {
    fun worm(teeth: WormTeeth, length: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        check(teeth, length, tolerance)
        val frame = Frame.WORLD.copy(origin = Vec3.Z * (-length / 2))
        val turn = TWO_PI * (length / teeth.lead)
        if (!turn.isFinite()) badWorm("the worm length and lead give no finite turn")
        Solids.twisted(profile(teeth, PI - turn / 2), frame, listOf(Twist(length, turn)), name, tolerance).orFail()
    }

    fun wheel(teeth: WormTeeth, count: Int, width: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            check(teeth, width, tolerance)
            if (count < Gears.LEAST_TEETH || !(count * teeth.module).isFinite()) {
                badWorm("the wheel needs a finite pitch diameter and at least three teeth")
            }
            WormWheel(teeth, count, width, tolerance).body(name)
        }

    private fun check(teeth: WormTeeth, span: Double, tolerance: Tolerance) {
        val sizes = listOf(teeth.lead, teeth.pitchRadius, teeth.pressureAngle, teeth.backlash, span)
        if (sizes.any { !it.isFinite() }) badWorm("the worm gear sizes must be finite")
        if (teeth.starts < 1 || teeth.pitch <= tolerance.linear) badWorm("the worm needs a start and a nonzero lead")
        if (span <= tolerance.linear || teeth.rootRadius <= tolerance.linear || !teeth.tipRadius.isFinite()) {
            badWorm("the worm gear needs a positive span and core and a finite tip radius")
        }
        if (teeth.pressureAngle <= tolerance.angular || teeth.pressureAngle >= PI / 2) {
            badWorm("the worm's pressure angle must be between zero and a right angle")
        }
        if (teeth.backlash < 0.0 || 2 * teeth.halfThickness(teeth.tipRadius) <= teeth.backlash + tolerance.linear) {
            badWorm("the backlash must leave a crest on the worm")
        }
        if (teeth.pitch - 2 * teeth.halfThickness(teeth.rootRadius) <= tolerance.linear) {
            badWorm("the worm's flanks meet before they reach the root")
        }
    }

    private fun profile(teeth: WormTeeth, phase: Double): Profile {
        val base = flank(teeth)
        val starts = List(teeth.starts) { start ->
            val angle = phase + TWO_PI * start / teeth.starts
            val out = base.copy(points = base.points.map { it.aroundZ(angle) })
            val back = base.copy(points = base.points.map { Vec3(it.x, -it.y, 0.0).aroundZ(angle) }).reversed()
            out to back
        }
        val centre = Vec2(0.0, 0.0)
        val outline = starts.flatMapIndexed { i, (out, back) ->
            val next = starts[(i + 1) % starts.size].first
            listOf(
                Segment.CurveTo(out.points.last().xy(), out),
                Segment.ArcTo(back.points.first().xy(), centre, true),
                Segment.CurveTo(back.points.last().xy(), back),
                Segment.ArcTo(next.points.first().xy(), centre, true),
            )
        }
        return Profile(ProfileLoop.Path(outline.last().end, outline))
    }

    // A straight axial flank cuts the transverse plane in an Archimedean spiral.
    private fun flank(teeth: WormTeeth): BSplineCurve {
        val rate = TWO_PI / abs(teeth.lead)
        val twist = rate * tan(teeth.pressureAngle)
        fun angle(r: Double) = rate * (teeth.backlash / 2 - teeth.halfThickness(r))
        return hermiteThrough(
            { r -> Vec3(r, 0.0, 0.0).aroundZ(angle(r)) },
            { r -> Vec3(1.0, r * twist, 0.0).aroundZ(angle(r)) },
            teeth.rootRadius,
            teeth.tipRadius,
            Gears.FLANK_ACCURACY,
        )
    }

    private fun Vec3.xy() = Vec2(x, y)
}

internal fun Vec3.aroundZ(angle: Double) = Vec3(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle), z)

internal fun badWorm(message: String): Nothing =
    fail(FailureKind.INVALID_INPUT, message, remedy = "check the worm and wheel sizes, lead and axial pressure angle")
