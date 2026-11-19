package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.SizeAt
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.abs

/**
 * [size] of [feature] as the viewport shows it in [aim]'s view: where it was dragged to, where it was, and dragged on by
 * its text to wherever it reads best, which [feature] keeps by the size's key, so it stays there.
 */
internal fun Session.movable(feature: Feature, size: DrivenSize, aim: Aim): DrivenSize {
    val anchor = anchorOf(size.annotation) ?: return size
    val annotation = feature.sizesAt[size.key]?.let { labelledAt(size.annotation, anchor + Vec3(it.x, it.y, it.z)) } ?: size.annotation
    val move = SizeMove(start = ::beginGesture, end = ::endGesture, to = { pixel ->
        onPlaneFacing(aim.camera, anchor, pixel, aim.size)?.let { point ->
            val off = point - anchor
            update(feature.id) { it.copy(sizesAt = it.sizesAt + (size.key to SizeAt(off.x, off.y, off.z))) }
        }
    })
    return with(size) { DrivenSize(label, expression, annotation, measured, move, dimension, drive, key, stands, negated, half) }
}

/** The point a size's place is kept from: the middle of what a span measures, a radius's centre, an angle's vertex. */
private fun anchorOf(size: Annotation): Vec3? = when (size) {
    is Annotation.Span -> (size.from + size.to) * HALF
    is Annotation.Radius -> size.centre
    is Annotation.Angle -> size.vertex
    is Annotation.Note -> null
}

/** [size] with its text at [at], its lines drawn on to it. */
private fun labelledAt(size: Annotation, at: Vec3): Annotation = when (size) {
    is Annotation.Span -> size.copy(label = at)
    is Annotation.Radius -> size.copy(label = at)
    is Annotation.Angle -> size.copy(label = at)
    is Annotation.Note -> size
}

/** Where the ray through [pixel] of a [size] image meets the plane through [through] square to [camera]'s view; null along it. */
private fun onPlaneFacing(camera: Camera, through: Vec3, pixel: Offset, size: Pair<Int, Int>): Vec3? {
    val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
    val facing = camera.facing
    val along = ray.direction dot facing
    return if (abs(along) < PARALLEL) null else ray.origin + ray.direction * (((through - ray.origin) dot facing) / along)
}

private const val HALF = 0.5

// A view this nearly along the plane meets it nowhere it can be read.
private const val PARALLEL = 1e-6
