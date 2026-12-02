package dittocad.kernel

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val MAJOR = 24.3
private const val MINOR = 0.7
private const val CUT = 0.5
private const val BEND = 100.0
private const val HALVINGS = 60

/**
 * The curve two faces meet along between two ends a blend is about to be laid between, the ends many times the blend's
 * size apart: a face that cuts a small round aslant cuts it along a curve far longer than the round is wide (Wabeco
 * Boitier's Fillet 5, a 0.7 rim round on a boss whose top is cut lower by a facet and a broad round). The curve runs all
 * the way from one end to the other, not only as far as a few of the round's sizes round the first.
 */
class SectionThroughFarEndsTest {
    /** The rim round: a tube of radius 0.7 round the boss's axis z, 24.3 out. */
    private val round = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), MAJOR, MINOR)

    /** A broad round along x, its top 0.5 up over the x axis, falling away along y: it cuts the tube along its length. */
    private val cutter = Cylinder(Frame(Vec3(0.0, 0.0, CUT - BEND), Vec3.Y, Vec3.Z), BEND)

    /** Where the cutter crosses the round's outer upper quarter at angle [angle] round the axis. */
    private fun onBoth(angle: Double): Vec3 {
        val at = { across: Double ->
            Vec3(cos(angle), sin(angle), 0.0) * (MAJOR + MINOR * cos(across)) + Vec3(0.0, 0.0, MINOR * sin(across))
        }
        val inside = cutter.signedDistance(at(0.0)) < 0.0
        var (low, high) = 0.0 to PI / 2
        repeat(HALVINGS) {
            val middle = (low + high) / 2
            if ((cutter.signedDistance(at(middle)) < 0.0) == inside) low = middle else high = middle
        }
        return at((low + high) / 2)
    }

    @Test
    fun theMeetingRunsThroughBothEndsHoweverFarApart() {
        // Nearly 8 mm apart along the round, many times its size.
        val ends = listOf(onBoth(0.0), onBoth(asin(8.0 / MAJOR)))
        ends.forEach { assertTrue(abs(cutter.signedDistance(it)) < 1e-9 && abs(round.signedDistance(it)) < 1e-9, "$it is on both") }
        val curve = sectionNear(round, cutter, ends[0], MINOR, Tolerance.DEFAULT, ends)
        ends.forEach { end ->
            val off = curve.point(curve.parameter(end)).distanceTo(end)
            assertTrue(off <= Tolerance.DEFAULT.linear, "the meeting runs through $end, it passes $off off")
        }
    }
}
