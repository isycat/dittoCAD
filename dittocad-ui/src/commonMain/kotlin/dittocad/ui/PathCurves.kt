package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.loopPoints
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
    private val drawn: List<Drawn>,
) {
    /** Sketch [id]'s curves: found from [definition] as solved to [solved], each with its points, and a tree of their boxes. */
    private class Drawn(
        val id: FeatureId,
        val definition: SketchFeature,
        val solved: SolvedSketch,
        val curves: List<Pair<SketchCurveKey, List<Vec3>>>,
    ) {
        val boxes: List<Aabb?> = curves.map { (_, points) -> points.takeIf { it.isNotEmpty() }?.let(Aabb::of) }
        private val boxed: List<Int> = boxes.indices.filter { boxes[it] != null }
        val tree = BoxTree(boxed.map { checkNotNull(boxes[it]) })

        // Split regions need not sample a curve at the same points as its stroke.
        private val outlines = regionsOf(solved).map { region ->
            Aabb.of(loopPoints(region.profile.outer).map { lifted(solved.frame, it) })
        }
        private val points = solved.geometry.points.keys.toList()
        private val pointBoxes = points.indices.map { position(it).let { at -> Aabb(at, at) } }
        private val pointTree = BoxTree(pointBoxes)
        val box: Aabb? = (boxed.map { checkNotNull(boxes[it]) } + outlines).reduceOrNull(Aabb::union)

        private fun position(index: Int) = lifted(solved.frame, solved.geometry.points.getValue(points[index]))

        fun pointsNear(near: (Aabb) -> Boolean, seen: (Vec3) -> Boolean) =
            pointTree.where(near).filter { seen(position(it)) }.map { SketchPointAt(id, points[it]) }

        /** The places among [curves] of those whose boxes [near] holds for, in order. */
        fun near(near: (Aabb) -> Boolean): List<Int> = tree.where(near).map(boxed::get)
    }

    private val boxed: List<Int> = drawn.indices.filter { drawn[it].box != null }
    private val tree = BoxTree(boxed.map { checkNotNull(drawn[it].box) })

    private val byId by lazy { drawn.associateBy { it.id } }

    /** Whether these were found from [features] and the sketches solved as [sketches] says. */
    private fun isOf(features: List<Feature>, sketches: Map<FeatureId, SolvedSketch>) =
        features === this.features && sketches === this.sketches

    /** Every curve, each as the points it runs through, in the order of the sketches and their curves. */
    val all: List<Pair<SketchCurveKey, List<Vec3>>> get() = drawn.flatMap { it.curves }

    fun sketchesAt(camera: Camera, size: Pair<Int, Int>, at: Offset, shown: (FeatureId) -> Boolean): List<FeatureId> {
        val projector = Projector(camera, size.first, size.second)
        return tree.where { projectsWithin(projector, it, at, 0f) }.map { drawn[boxed[it]].id }.filter(shown)
    }

    private fun inView(camera: Camera, size: Pair<Int, Int>, shown: (FeatureId) -> Boolean): List<Drawn> {
        val projector = Projector(camera, size.first, size.second)
        val centre = Offset(size.first / 2f, size.second / 2f)
        return tree.where { projectsWithin(projector, it, centre, centre.getDistance()) }.map { drawn[boxed[it]] }.filter { shown(it.id) }
    }

    fun sketchesIn(camera: Camera, size: Pair<Int, Int>, shown: (FeatureId) -> Boolean): List<FeatureId> =
        inView(camera, size, shown).map { it.id }

    fun curvesIn(camera: Camera, size: Pair<Int, Int>, shown: (FeatureId) -> Boolean): List<Pair<SketchCurveKey, List<Vec3>>> =
        inView(camera, size, shown).flatMap { it.curves }

    /**
     * The curve drawn within [reach] pixels of [at], the nearest, as [camera] shows the view [size] pixels; the first of
     * those as near. Only the curves whose boxes project within reach are projected, and [projected] counts them;
     * only those of the sketches [shown].
     */
    fun at(camera: Camera, size: Pair<Int, Int>, at: Offset, reach: Float, shown: (FeatureId) -> Boolean = { true }): SketchCurveKey? {
        var best: Pair<SketchCurveKey, Float>? = null
        hits(Projector(camera, size.first, size.second), at, reach, shown) { key, distance ->
            if (distance < (best?.second ?: Float.POSITIVE_INFINITY)) best = key to distance
        }
        return best?.first
    }

    fun under(aim: Aim, at: Offset, reach: Float, shown: (FeatureId) -> Boolean): List<SketchCurveKey> =
        buildList<Pair<SketchCurveKey, Float>> {
            hits(aim.screen, at, reach, shown) { key, distance -> add(key to distance) }
        }.sortedBy { it.second }.map { it.first }

    fun pointsUnder(aim: Aim, at: Offset, reach: Float, selected: Set<FeatureId>): List<SketchPointAt> {
        val projector = aim.screen
        val near = { box: Aabb -> projectsWithin(projector, box, at, reach) }
        return selected.mapNotNull(byId::get).flatMap { sketch ->
            sketch.pointsNear(near) { point ->
                projector.project(point)?.pixel?.let { (Offset(it.x.toFloat(), it.y.toFloat()) - at).getDistance() <= reach } == true
            }
        }
    }

    private fun hits(
        projector: Projector,
        at: Offset,
        reach: Float,
        shown: (FeatureId) -> Boolean,
        found: (SketchCurveKey, Float) -> Unit,
    ) {
        val near = { box: Aabb -> projectsWithin(projector, box, at, reach) }
        for (sketch in tree.where(near).map(boxed::get).filter { shown(drawn[it].id) }) {
            val curves = drawn[sketch]
            for (curve in curves.near(near)) {
                val (key, points) = curves.curves[curve]
                projected++
                val screen = points.mapNotNull { point -> projector.project(point)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
                val distance = screen.zipWithNext().minOfOrNull { (a, b) -> distanceToSegment(at, a, b) } ?: continue
                if (distance <= reach) found(key, distance)
            }
        }
    }

    companion object {
        /** How many curves have been projected to find the one under the pointer ([at]): work, counted and never timed. */
        var projected = 0L
            private set

        /**
         * The curves of [part], solved as [sketches] says: [before] where it was found from those very
         * ones, else found again, each sketch [before] found from the same definition solved the same carried on.
         */
        fun of(part: Part, sketches: Map<FeatureId, SolvedSketch>, before: PathCurves?): PathCurves {
            if (before != null && before.isOf(part.features, sketches)) return before
            val kept = before?.drawn?.associateBy { it.id }.orEmpty()
            val drawn = sketches.keys.sortedBy { part.featurePlaces[it] }.mapNotNull { id ->
                val feature = part.featureOrNull(id)?.takeUnless { it.suppressed } ?: return@mapNotNull null
                val definition = feature.definition as? SketchFeature ?: return@mapNotNull null
                val solved = sketches.getValue(id)
                kept[id]?.takeIf { it.definition === definition && it.solved === solved }
                    ?: Drawn(id, definition, solved, curvesOf(id, definition, solved))
            }
            return PathCurves(part.features, sketches, drawn)
        }

        // The curves of sketch [id], [definition] solved as [solved], each with the points it runs through in the model:
        // a line with a free end from point to point in space, as solved.
        private fun curvesOf(id: FeatureId, definition: SketchFeature, solved: SolvedSketch): List<Pair<SketchCurveKey, List<Vec3>>> {
            val sketch = definition.sketch
            val free = sketch.points.filter { it.free }.mapTo(HashSet()) { it.id }
            return sketch.curves.filterNot { it.construction }.map { curve ->
                val points = if (curve is SketchCurve.Line && (curve.start in free || curve.end in free)) {
                    listOfNotNull(curve.start, curve.end).mapNotNull { solved.geometry.at(it)?.let(solved.frame::toWorld) }
                } else {
                    curvePoints(curve, solved).map { lifted(solved.frame, it) }
                }
                SketchCurveKey(id, curve.id) to points
            }
        }

        /**
         * Whether [box] may hold a point projecting within [reach] of [at]: its corners project to a rectangle within reach,
         * widened by the rounding of pixels to floats; a box reaching behind the eye may.
         */
        fun projectsWithin(projector: Projector, box: Aabb, at: Offset, reach: Float): Boolean {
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
internal fun Session.pathCurves(): PathCurves = PathCurves.of(part, evaluation.sketches, keptPathCurves).also { keptPathCurves = it }
