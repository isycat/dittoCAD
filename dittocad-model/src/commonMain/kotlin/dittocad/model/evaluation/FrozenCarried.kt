package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.model.document.FrozenLoop
import dittocad.model.document.FrozenSegment
import dittocad.model.document.ProfileDefinition

/**
 * This outline, frozen where [on]'s solid stands, carried into the part: its plane carried keeping its normal, and under a
 * mirror every point of it reflected across its x axis, which a mirror turns its y axis round about.
 */
internal fun ProfileDefinition.Frozen.carried(on: StandingSolid): ProfileDefinition.Frozen {
    val point = { p: List<Double> -> on.point(Vec3(p[0], p[1], p[2])).let { listOf(it.x, it.y, it.z) } }
    val along = { d: List<Double> -> on.direction(Vec3(d[0], d[1], d[2])).let { listOf(it.x, it.y, it.z) } }
    val moved = copy(origin = point(origin), x = along(x), normal = along(normal))
    return if (on.reflects) moved.copy(regions = regions.map { loops -> loops.map(FrozenLoop::mirrored) }) else moved
}

/** This loop reflected across its plane's x axis: each point's y turned round, and so each turn's way. */
private fun FrozenLoop.mirrored(): FrozenLoop {
    val mirrored = { point: List<Double> -> listOf(point[0], -point[1]) }
    return when (this) {
        is FrozenLoop.Round -> FrozenLoop.Round(mirrored(centre), radius, !counterclockwise)
        is FrozenLoop.Path -> FrozenLoop.Path(
            mirrored(start),
            segments.map { segment ->
                when (segment) {
                    is FrozenSegment.Line -> FrozenSegment.Line(mirrored(segment.to))
                    is FrozenSegment.Arc -> FrozenSegment.Arc(mirrored(segment.to), mirrored(segment.centre), !segment.counterclockwise)
                    is FrozenSegment.Curve -> segment.copy(to = mirrored(segment.to), points = segment.points.map(mirrored))
                }
            },
        )
    }
}
