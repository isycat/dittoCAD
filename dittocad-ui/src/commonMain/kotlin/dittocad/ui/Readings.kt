package dittocad.ui

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.SketchFeature
import dittocad.numbers.Notation
import dittocad.numbers.coordinates
import kotlin.math.abs
import kotlin.math.acos

/** [point] written as its three coordinates in [notation]. */
fun pointText(point: Vec3, notation: Notation): String = notation.coordinates(point.x, point.y, point.z)

/**
 * Which way [direction] runs, as the angle it makes with each of the model's axes, X, Y and Z, written in [notation]:
 * a line's angles, either way along it, so none is more than a right angle.
 */
fun axisAnglesText(direction: Vec3, notation: Notation): String = axisAnglesText(direction, MODEL_AXES, notation)

/** Which way [direction] runs, as the angle it makes with each of [axes]' X, Y and Z, written in [notation]. */
fun axisAnglesText(direction: Vec3, axes: Frame, notation: Notation): String {
    val unit = direction.normalized()
    return listOf("X" to (unit dot axes.x), "Y" to (unit dot axes.y), "Z" to (unit dot axes.z))
        .joinToString("  ") { (axis, along) -> "$axis ${notation.angle(acos(abs(along).coerceIn(0.0, 1.0)))}" }
}

/**
 * The local axes of what [maker] makes, where they are not the model's: those of the sketch it is drawn in, as a sketch on a
 * leaning face or plane has them; null where it is drawn in none, or each of the sketch's axes runs along one of the model's.
 */
internal fun Session.localAxesOf(maker: Feature): Frame? =
    (listOf(maker.id).takeIf { maker.definition is SketchFeature } ?: maker.definition.sketchesRead)
        .firstNotNullOfOrNull { evaluation.sketches[it]?.frame }
        ?.takeIf { frame -> listOf(frame.x, frame.y, frame.z).any { !alongModelAxis(it) } }

private fun alongModelAxis(direction: Vec3) = listOf(direction.x, direction.y, direction.z).any { abs(abs(it) - 1.0) <= ALONG }

// The model's own axes, and how near one a direction runs to run along it.
private val MODEL_AXES = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
private const val ALONG = 1e-9
