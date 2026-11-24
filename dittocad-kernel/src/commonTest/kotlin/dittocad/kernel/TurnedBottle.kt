package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI

/**
 * A bottle turned about its axis, as a beer bottle's file writes its bands: a floor of radius [RADIUS], a cylinder up to [SHOULDER], a cubic band that leaves the cylinder upright
 * and runs into the cone at [NECK] along the cone's own slope, the cone up to the flat top.
 */
fun turnedBottle(): Body {
    val (foot, neck, top) = listOf(Vec2(RADIUS, SHOULDER), Vec2(NECK_RADIUS, NECK), Vec2(TOP_RADIUS, HEIGHT))
    val slope = (top - neck).let { it * (1.0 / it.length) }
    val band = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(foot, foot + Vec2(0.0, REACH), neck - slope * REACH, neck).map { Vec3(it.x, it.y, 0.0) },
    )
    val outline = listOf(
        Segment.LineTo(Vec2(RADIUS, 0.0)),
        Segment.LineTo(foot),
        Segment.CurveTo(neck, band),
        Segment.LineTo(top),
        Segment.LineTo(Vec2(0.0, HEIGHT)),
        Segment.LineTo(Vec2(0.0, 0.0)),
    )
    return Solids.revolve(
        Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)),
        Frame.WORLD,
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "bottle",
    )
        .orThrow()
}

private const val RADIUS = 30.0
private const val SHOULDER = 20.0
private const val NECK_RADIUS = 20.0
private const val NECK = 35.0
private const val TOP_RADIUS = 14.0
private const val HEIGHT = 60.0
private const val REACH = 5.0
