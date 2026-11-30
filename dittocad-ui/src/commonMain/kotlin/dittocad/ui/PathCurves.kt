package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.SolvedSpaceSketch
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera
import dittocad.viewport.Projector
import kotlin.math.abs
import kotlin.math.max

/**
 * Every sketch's curves that can be a path, each as the points it runs through in the model, with a tree of the
 * sketches' boxes and, in each sketch, a tree of its curves' boxes: the curves near the pointer are found by going down
 * the boxes that project near it, never by projecting every curve. Kept for the features and solved sketches it was
 * found from; found again for an edit only for the sketches it changed, each other sketch's carried on.
 */
internal class PathCurves private constructor(
    private val features: List<Feature>,
    private val sketches: Map<FeatureId, SolvedSketch>,
    private val spaces: Map<FeatureId, SolvedSpaceSketch>,
    private val drawn: List<Drawn>,
) {
    /** Sketch [id]'s curves: found from [definition] as solved to [solved], each with its points, and a tree of their boxes. */
    private class Drawn(
        val id: FeatureId,
        val definition: SketchFeature,
        val solved: SolvedSketch?,
        val inSpace: SolvedSpaceSketch?,
        val curves: List<Pair<SketchCurveKey, List<Vec3>>>,
    ) {
        val boxes: List<Aabb?> = curves.map { (_, points) -> points.takeIf { it.isNotEmpty() }?.let(Aabb::of) }
        private val boxed: List<Int> = boxes.indices.filter { boxes[it] != null }
        val tree = BoxTree(boxed.map { checkNotNull(boxes[it]) })
        val box: Aabb? = boxed.map { checkNotNull(boxes[it]) }.reduceOrNull(Aabb::union)

        /** The places among [curves] of those whose boxes [near] holds for, in order. */
        fun near(near: (Aabb) -> Boolean): List<Int> = tree.where(near).map(boxed::get)
    }

    private val boxed: List<Int> = drawn.indices.filter { drawn[it].box != null }
    private val tree = BoxTree(boxed.map { checkNotNull(drawn[it].box) })

    /** Whether these were found from [features] and the sketches solved as [sketches] and [spaces] say. */
    private fun isOf(features: List<Feature>, sketches: Map<FeatureId, SolvedSketch>, spaces: Map<FeatureId, SolvedSpaceSketch>) =
        features === this.features && sketches === this.sketches && spaces === this.spaces

    /** Every curve, each as the points it runs through, in the order of the sketches and their curves. */
    val all: List<Pair<SketchCurveKey, List<Vec3>>> get() = drawn.flatMap { it.curves }

    /**
     * The curve drawn within [reach] pixels of [at], the nearest, as [camera] shows the view [size] pixels; the first of
     * those as near. Only the curves whose boxes project within reach are projected, and [projected] counts them.
     */
    fun at(camera: Camera, size: Pair<Int, Int>, at: Offset, reach: Float): SketchCurveKey? {
        val projector = Projector(camera, size.first, size.second)
        val near = { box: Aabb -> projectsWithin(projector, box, at, reach) }
        var best: Pair<SketchCurveKey, Float>? = null
        for (sketch in tree.where(near).map(boxed::get)) {
            val curves = drawn[sketch]
            for (curve in curves.near(near)) {
                val (key, points) = curves.curves[curve]
                projected++
                val screen = points.mapNotNull { point -> projector.project(point)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
                val distance = screen.zipWithNext().minOfOrNull { (a, b) -> distanceToSegment(at, a, b) } ?: continue
                if (distance <= reach && (best == null || distance < best.second)) best = key to distance
            }
        }
        return best?.first
    }

    companion object {
        /** How many curves have been projected to find the one under the pointer ([at]): work, counted and never timed. */
        var projected = 0L
            private set

        /**
         * The curves of [features], solved as [sketches] and [spaces] say: [before] where it was found from those very
         * ones, else found again, each sketch [before] found from the same definition solved the same carried on.
         */
        fun of(
            features: List<Feature>,
            sketches: Map<FeatureId, SolvedSketch>,
            spaces: Map<FeatureId, SolvedSpaceSketch>,
            before: PathCurves?,
        ): PathCurves {
            if (before != null && before.isOf(features, sketches, spaces)) return before
            val kept = before?.drawn?.associateBy { it.id }.orEmpty()
            val drawn = features.filter { !it.suppressed && it.definition is SketchFeature }.mapNotNull { feature ->
                val definition = feature.definition as SketchFeature
                val plane = sketches[feature.id]
                val space = spaces[feature.id]
                if (plane == null && space == null) return@mapNotNull null
                kept[feature.id]?.takeIf { it.definition === definition && it.solved === plane && it.inSpace === space }
                    ?: Drawn(feature.id, definition, plane, space, curvesOf(feature.id, definition, plane, space))
            }
            return PathCurves(features, sketches, spaces, drawn)
        }

        // The curves of sketch [id], [definition] solved as [plane] and [space], each with the points it runs through in the model.
        private fun curvesOf(
            id: FeatureId,
            definition: SketchFeature,
            plane: SolvedSketch?,
            space: SolvedSpaceSketch?,
        ): List<Pair<SketchCurveKey, List<Vec3>>> {
            val sketch = definition.sketch
            val flat = plane?.let { solved ->
                sketch.curves.filterNot { it.construction }.map { curve ->
                    SketchCurveKey(id, curve.id) to curvePoints(curve, solved).map { lifted(solved.frame, it) }
                }
            }.orEmpty()
            // Its 3D lines, from point to point as solved.
            val lines = space?.let { solved ->
                sketch.space?.lines.orEmpty().filterNot { it.construction }.map { line ->
                    SketchCurveKey(id, line.id) to listOfNotNull(solved.points[line.start], solved.points[line.end])
                }
            }.orEmpty()
            return flat + lines
        }

        /**
         * Whether [box] may hold a point projecting within [reach] of [at]: its corners project to a rectangle within reach,
         * widened by the rounding of pixels to floats; a box reaching behind the eye may.
         */
        private fun projectsWithin(projector: Projector, box: Aabb, at: Offset, reach: Float): Boolean {
            val corners = box.corners.map { projector.project(it)?.pixel ?: return true }
            val (left, right) = corners.minOf { it.x } to corners.maxOf { it.x }
            val (top, bottom) = corners.minOf { it.y } to corners.maxOf { it.y }
            val rounding = 2 * floatStep(max(max(abs(left), abs(right)), max(abs(top), abs(bottom)))) +
                floatStep(at.x.toDouble()) + floatStep(at.y.toDouble())
            val x = maxOf(0.0, left - at.x, at.x - right)
            val y = maxOf(0.0, top - at.y, at.y - bottom)
            return x * x + y * y <= (reach + rounding).let { it * it }
        }

        // The step between [value] as a float and the next float up from it: how far a pixel rounded to a float may move.
        private fun floatStep(value: Double): Double = abs(value).toFloat().let { Float.fromBits(it.toBits() + 1).toDouble() - it }
    }
}

// The least distance on the screen from [point] to the segment from [a] to [b].
private fun distanceToSegment(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

/** The curves of every sketch of the part edited that can be a path, kept from the last time they were asked for. */
internal fun Session.pathCurves(): PathCurves =
    PathCurves.of(part.features, evaluation.sketches, evaluation.spaceSketches, keptPathCurves).also { keptPathCurves = it }
