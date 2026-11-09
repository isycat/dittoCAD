package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.sqrt

/** A mirror of [curves] across [axis]: the line picked last, the curves picked before it. */
class Mirror(val axis: SketchCurve.Line, val curves: List<SketchCurve>)

/** The mirror [picked] asks for: some curves, then the line to mirror them across; null for anything else. */
fun mirrorOf(sketch: SketchDefinition, picked: List<SketchItem>): Mirror? {
    val curves = picked.filterIsInstance<SketchItem.Curve>().mapNotNull { item -> sketch.curves.firstOrNull { it.id == item.id } }
    val axis = curves.lastOrNull() as? SketchCurve.Line ?: return null
    return Mirror(axis, curves.dropLast(1)).takeIf { it.curves.isNotEmpty() }
}

/**
 * [this] sketch with [mirror]'s curves drawn again across its axis, as [solved] has them: each point mirrored to a new
 * one held symmetric to it about the axis, but for a point on the axis, which the copy shares; each circle and arc the
 * same radius as the one it mirrors. An arc runs the other way round mirrored, so its ends swap.
 */
fun SketchDefinition.mirrored(solved: SolvedSketch, mirror: Mirror): SketchDefinition {
    val points = solved.geometry.points
    val (a, b) = (points[mirror.axis.start] ?: return this) to (points[mirror.axis.end] ?: return this)
    val along = (b - a).let { it * (1 / sqrt(it dot it)) }
    val size = sqrt((b - a) dot (b - a))
    fun across(p: Vec2): Vec2 = (p - a).let { d -> a + along * (2 * (d dot along)) - d }
    val used = mirror.curves.flatMap(::pointsOf).distinct()
    val (withPoints, twins) = used.fold(this to emptyMap<SketchPointId, SketchPointId>()) { (sketch, made), id ->
        val at = points[id] ?: return@fold sketch to made
        val mirrored = across(at)
        if (mirrored.distanceTo(at) <= size * ON_AXIS) {
            sketch to made + (id to id)
        } else {
            sketch.addingPoint(mirrored.x, mirrored.y).let { (next, twin) ->
                next.constrained(SketchConstraint.Symmetric(id, twin, mirror.axis.id)) to made + (id to twin)
            }
        }
    }
    return mirror.curves.fold(withPoints) { sketch, curve ->
        val copy = { id: dittocad.model.document.SketchCurveId ->
            when (curve) {
                is SketchCurve.Line -> SketchCurve.Line(id, twins.getValue(curve.start), twins.getValue(curve.end))
                is SketchCurve.Circle -> SketchCurve.Circle(id, twins.getValue(curve.centre), curve.radius)
                is SketchCurve.Arc -> SketchCurve.Arc(
                    id,
                    twins.getValue(curve.centre),
                    twins.getValue(curve.end),
                    twins.getValue(curve.start),
                    curve.radius,
                )
            }
        }
        sketch.addingCurve(copy).let { (next, id) ->
            if (curve is SketchCurve.Line) next else next.constrained(SketchConstraint.Equal(curve.id, id))
        }
    }
}

// A point this near the axis, as a share of the axis's length, is on it, and its mirror is itself.
private const val ON_AXIS = 1e-9
