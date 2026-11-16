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
 * The sizes an extrusion of a sketch shows: every size its sketch shows, in the sketch's plane, each set and dragged in the sketch as an image [image] pixels shows it,
 * and its distance, along the sweep from the corner of what it sweeps furthest to the screen's right as [camera] sees
 * it, set in the extrusion. Null for any other feature.
 */
internal fun Session.sweptSketchSizes(feature: Feature, camera: Camera, image: Pair<Int, Int>): List<Pair<DrivenSize, (String) -> Unit>>? {
    val extrude = feature.definition as? ExtrudeFeature ?: return null
    val profile = extrude.profile as? ProfileDefinition.Sketched ?: return null
    val sketch = sketchOf(this, profile.sketch) ?: return emptyList()
    val solved = evaluation.sketches[profile.sketch] ?: return emptyList()
    val values = evaluation.parameters.inScope
    val swept = regionsOf(solved).swept(profile.regions)
    // Only the sizes of what the volume's edges draw: the sketch itself is not drawn once it is closed.
    val own = drawnOn(sketchSizesShown(sketch, solved, values), swept.flatMap { it.profile.loops }).map { size ->
        // Each dragged as it is in the open sketch (report 506).
        size.dragged(this, profile.sketch, camera, solved.frame, image) to
            { expression: String -> editSketch(profile.sketch) { size.set(it, expression) } }
    }
    val distance = evaluateExpression(extrude.distance, values).valueOrNull()?.takeIf { extrude.extent == Extent.Distance }
    val frame = solved.frame
    val corners = swept
        .flatMap { region -> cornersOf(region.profile.outer, frame.toLocal(frame.origin + camera.right).let { Vec2(it.x, it.y) }) }
        .map { frame.toWorld(Vec3(it.x, it.y, 0.0)) }
    val from = corners.maxByOrNull { it dot camera.right }
    val across = (camera.right - frame.z * (camera.right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
    val sweep = if (distance == null || from == null) {
        emptyList()
    } else {
        val span = Annotation.Span(from, from + frame.z * distance.value, across, sizeLabel(extrude.distance, distance))
        val size = DrivenSize(SizeField.DISTANCE.label, extrude.distance, span)
        listOf(size to { expression: String -> setDrivenSize(feature.id, size, expression) })
    }
    val all = own + sweep
    // Two sizes that read alike are told apart by their keys, for setting the one opened.
    return keyedApart(all.map { it.first }).zip(all) { size, (_, set) -> size to set }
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
