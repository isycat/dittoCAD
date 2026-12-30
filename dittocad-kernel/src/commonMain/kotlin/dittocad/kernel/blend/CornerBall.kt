package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.UPRIGHT
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.math.abs
import kotlin.math.sqrt

/** How many ways of turning a corner's ball are tried. */
private const val MAX_BALL_TURNS = 4

/** The sine of the angle a ball's band reaches either side of its middle: its caps start an eighth of a turn out. */
private val BALL_BAND = sqrt(0.5)

/**
 * The ball of radius [size] that rounds the corner of three flat faces with these outward [normals], its middle at [centre]
 * the radius within each.
 */
internal class CornerBall(
    private val centre: Vec3,
    private val size: Double,
    private val normals: List<Vec3>,
    private val tolerance: Tolerance,
) {
    /**
     * The region past the three planes through the ball's middle square to [towards], the ways along the corner's edges to
     * it, out to twice [reach], less the ball, whose face is named [corner].
     */
    fun cutter(reach: Double, towards: List<Vec3>, corner: FaceName): Body {
        val beyond = beyond(centre, reach, towards, corner, tolerance)
        val (a, b, c) = normals
        val middle = (a + b + c).normalized()
        val half = Profile(
            ProfileLoop.Path(
                Vec2(0.0, -size),
                listOf(Segment.ArcTo(Vec2(0.0, size), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -size))),
            ),
        )
        // The ball turns about an axis that leaves it outside the corner, so the face cut from it holds neither pole.
        // It is the same ball about any such axis; where the corner's planes pass through the very points one way of
        // turning it splits its faces at, another is taken.
        val balls = cornerBallAxes(normals, tolerance).take(MAX_BALL_TURNS).map { pole ->
            val away = -(middle - pole * (middle dot pole)).normalized()
            val turned = Solids.revolve(half, Frame(centre, away, pole), UPRIGHT, TWO_PI, corner.value, tolerance).orFail()
            turned.renamed { corner }
        }
        val cuts = balls.asSequence().map { Booleans.subtract(beyond, it, tolerance) }.iterator()
        val first = cuts.next()
        return first.orNull() ?: cuts.asSequence().firstNotNullOfOrNull { it.orNull() } ?: first.orFail()
    }
}

/**
 * The axes a corner's ball may turn about, between three faces with these outward [normals]: along the difference
 * of two of them no more than square apart, either way, which leaves each as far from the ball's middle as the
 * other, where the third is no farther; so the corner's face lies in the band a ball has between its caps. The
 * nearest two first. None where no two are that near, or the third lies beyond the band.
 */
internal fun cornerBallAxes(normals: List<Vec3>, tolerance: Tolerance): List<Vec3> =
    listOf(0 to 1, 1 to 2, 0 to 2).sortedByDescending { (i, j) -> normals[i] dot normals[j] }.flatMap { (i, j) ->
        val third = normals[CORNER_FACES - i - j]
        val apart = normals[i] - normals[j]
        val fits = (normals[i] dot normals[j]) >= -tolerance.angular && apart.length > tolerance.angular
        val pole = apart.takeIf { fits }?.normalized()?.takeIf { abs(third dot it) <= BALL_BAND - tolerance.angular }
        listOfNotNull(pole, pole?.let { -it })
    }
