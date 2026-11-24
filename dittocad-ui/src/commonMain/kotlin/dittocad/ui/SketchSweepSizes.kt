package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.swept
import dittocad.viewport.Annotation
import dittocad.viewport.Camera

/**
 * The sizes an extrusion of a sketch shows: every size its sketch shows, in the sketch's plane, each set and dragged in
 * the sketch as an image [image] pixels shows it, and its distance, along the sweep from the corner of what it sweeps
 * furthest to the screen's right as [camera] sees it, set in the extrusion. Null for any other feature.
 */
internal fun Session.sweptSketchSizes(feature: Feature, camera: Camera, image: Pair<Int, Int>): List<Pair<DrivenSize, (String) -> Unit>>? =
    sweptSketchSlots(feature)?.let { swept ->
        swept.sizes.at(SizeView(camera, image)).map { size -> size to { expression: String -> swept.set(size, expression) } }
    }

/** The sizes an extrusion of a sketch shows, found once, each placed for a view, with what setting one, by its key, does. */
internal class SweptSizes(val sizes: ByView<List<DrivenSize>>, val set: (DrivenSize, String) -> Unit)

/** [sweptSketchSizes], found once for what is made: only where its distance stands follows the view. */
internal fun Session.sweptSketchSlots(feature: Feature): SweptSizes? {
    val extrude = feature.definition as? ExtrudeFeature ?: return null
    val profile = extrude.profile as? ProfileDefinition.Sketched ?: return null
    val none = SweptSizes(unturned(emptyList())) { _, _ -> }
    val sketch = sketchOf(this, profile.sketch) ?: return none
    val solved = evaluation.sketches[profile.sketch] ?: return none
    val values = evaluation.parameters.inScope
    val swept = regionsOf(solved).swept(profile.regions)
    // Only the sizes of what the volume's edges draw: the sketch itself is not drawn once it is closed.
    val shown = drawnOn(sketchSizesShown(sketch, solved, values), swept.flatMap { it.profile.loops })
    // Each dragged as it is in the open sketch (report 506).
    val own = shown.map { it.dragged(this, profile.sketch, solved.frame) }
    val distance = evaluateExpression(extrude.distance, values).valueOrNull()?.takeIf { extrude.extent == Extent.Distance }
    val frame = solved.frame
    val loops = swept.map { it.profile.outer }
    // Two sizes that read alike are told apart by their keys, for setting the one opened.
    val keys = keysApart(own.map { it.key } + listOfNotNull(SizeField.DISTANCE.label.takeIf { distance != null && loops.isNotEmpty() }))
    val keyed = own.zip(keys) { size, key -> size.keyed(key) }
    val sweep = distance?.takeIf { loops.isNotEmpty() }?.let { value ->
        val text = sizeLabel(extrude.distance, value)
        ByView { view ->
            val right = view.camera.right
            val corners = loops.flatMap { cornersOf(it, frame.toLocal(frame.origin + right).let { Vec2(it.x, it.y) }) }
                .map { frame.toWorld(Vec3(it.x, it.y, 0.0)) }
            val from = corners.maxBy { it dot right }
            val across = (right - frame.z * (right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
            val span = Annotation.Span(from, from + frame.z * value.value, across, text)
            DrivenSize(SizeField.DISTANCE.label, extrude.distance, span, key = keys.last())
        }
    }
    val sizes = if (sweep == null) unturned(keyed) else sweep.map { keyed + it }
    return SweptSizes(sizes) { size, expression ->
        val index = keys.indexOf(size.key)
        when {
            index < 0 -> Unit
            index < own.size -> editSketch(profile.sketch) { shown[index].set(it, expression) }
            else -> setDrivenSize(feature.id, size, expression)
        }
    }
}

/** [loop]'s corners, and a round loop's point the furthest along [right]. */
private fun cornersOf(loop: ProfileLoop, right: Vec2): List<Vec2> = when (loop) {
    is ProfileLoop.Path -> listOf(loop.start) + loop.segments.map { it.end }
    is ProfileLoop.Round -> {
        val length = kotlin.math.sqrt(right dot right)
        listOf(if (length == 0.0) loop.centre else loop.centre + right * (loop.radius / length))
    }
}

private const val SIDE_ON = 1e-6
