package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Annotation
import dittocad.viewport.Scene
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A sketch as drawn and as solved, by its feature's id; null for one that is not there or not solved. */
typealias SketchLookup = (FeatureId) -> Pair<SketchDefinition, SolvedSketch>?

/**
 * The angle [feature], a revolve, turns its profile, with [parameters]' values: an arc about its axis, from the plane
 * its profile is drawn in round to where it stops, the way it turns, through the point of what it made in [scene]
 * farthest from the axis in that plane; a whole turn a whole circle. None where its angle does not evaluate, its axis
 * cannot be found, or nothing it made is in the scene.
 */
internal fun turnSize(feature: Feature, parameters: Map<String, Quantity>, scene: Scene, sketches: SketchLookup): DrivenSize? {
    val revolve = feature.definition as? RevolveFeature ?: return null
    val angle = quantityOf(revolve.angle, parameters, Dimension.ANGLE) ?: return null
    val (frame, axis) = axisOf(revolve, sketches) ?: return null
    val made = MadeFaces.of(scene).of(feature.id).flatMap { it.mesh.positions }
    return arcRound(made, frame, axis, angle.value.coerceAtMost(FULL_TURN), sizeLabel(revolve.angle, angle))
        ?.let { DrivenSize(SizeField.ANGLE.label, revolve.angle, it, dimension = Dimension.ANGLE) }
}

/**
 * An arc [turn] round [axis], a point on it and its direction, written [text]: from where [made] lies in [frame]'s
 * plane farthest from the axis, round the way the rest of [made] lies from there; null where none of it is off the axis.
 */
private fun arcRound(made: List<Vec3>, frame: Frame, axis: Pair<Vec3, Vec3>, turn: Double, text: String): Annotation.Angle? {
    val reach = made.maxOfOrNull { outFrom(axis, it).length }?.takeIf { it > 0.0 } ?: return null
    // Of what it made, the point in its profile's plane farthest from the axis: where its arc starts.
    val start =
        made.filter { abs((it - frame.origin) dot frame.z) <= reach * IN_PLANE }.maxByOrNull { outFrom(axis, it).length } ?: return null
    val radius = outFrom(axis, start).length.takeIf { it > 0.0 } ?: return null
    val from = outFrom(axis, start) / radius
    // The way it turns: what it made lies round the axis from its start that way.
    val way = axis.second.let { along -> if (made.sumOf { (along cross from) dot outFrom(axis, it) } < 0.0) -along else along }
    val to = if (turn == FULL_TURN) from else from * cos(turn) + (way cross from) * sin(turn)
    return Annotation.Angle(start - outFrom(axis, start), from, to, radius, text, about = way)
}

/** The way out to [point] from [axis], a point on it and its direction, square to the axis. */
private fun outFrom(axis: Pair<Vec3, Vec3>, point: Vec3): Vec3 = (point - axis.first).let { it - axis.second * (it dot axis.second) }

/**
 * The plane [revolve]'s profile is drawn in, and its axis there in the model: a point on it and its direction, of
 * length one. From its sketch as [sketches] has it solved, or its frozen outline; null where neither gives it.
 */
private fun axisOf(revolve: RevolveFeature, sketches: SketchLookup): Pair<Frame, Pair<Vec3, Vec3>>? {
    val (frame, flat) = when (val profile = revolve.profile) {
        is ProfileDefinition.Sketched -> sketches(profile.sketch)?.let { (drawn, solved) ->
            solved.frame to
                axisIn(revolve.axis, drawn, solved)
        }
        is ProfileDefinition.Frozen -> {
            val (origin, x, normal) = listOf(profile.origin, profile.x, profile.normal).map { Vec3(it[0], it[1], it[2]) }
            Frame(origin, x, normal cross x) to axisIn(revolve.axis, null, null)
        }
        is ProfileDefinition.Rectangle, is ProfileDefinition.Circle, is ProfileDefinition.Face -> null
    } ?: return null
    val (point, direction) = flat ?: return null
    val along = frame.x * direction.x + frame.y * direction.y
    if (along.length == 0.0) return null
    return frame to ((frame.origin + frame.x * point.x + frame.y * point.y) to along.normalized())
}

/** Where [axis] lies in its sketch's plane: a point on it and its direction, in the plane's coordinates. */
private fun axisIn(axis: RevolveAxis, drawn: SketchDefinition?, solved: SolvedSketch?): Pair<Vec2, Vec2>? = when (axis) {
    is RevolveAxis.OfSketch -> Vec2(0.0, 0.0) to if (axis.direction == SketchDirection.X) Vec2(1.0, 0.0) else Vec2(0.0, 1.0)
    is RevolveAxis.Fixed -> Vec2(axis.point[0], axis.point[1]) to Vec2(axis.direction[0], axis.direction[1])
    is RevolveAxis.Line -> (drawn?.curves?.firstOrNull { it.id == axis.line } as? SketchCurve.Line)?.let { line ->
        val points = solved?.geometry?.points
        val start = points?.get(line.start)
        val end = points?.get(line.end)
        if (start == null || end == null) null else start to (end - start)
    }
    // A line of the model is placed where the model puts it, which the revolve's turn handle reads instead.
    is RevolveAxis.About -> null
}

private const val FULL_TURN = 2 * kotlin.math.PI

// How near its profile's plane, as a share of how far what it made reaches from its axis, a point is in that plane.
private const val IN_PLANE = 1e-9

/** Sketch [feature] of the part being edited, as drawn and as solved; null where it is not there or not solved. */
internal fun Session.solvedSketch(feature: FeatureId): Pair<SketchDefinition, SolvedSketch>? =
    sketchOf(this, feature)?.let { drawn -> evaluation.sketches[feature]?.let { drawn to it } }
