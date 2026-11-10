package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.model.document.ElementId
import dittocad.model.document.Part

/**
 * Where each scope of a part stands in the document: the part at its origin, under null, and each element at its own
 * origin from where what holds it stands. Everything a scope places by its own numbers, an origin, a principal plane, a
 * sketch on one, construction geometry, is placed from there; what follows a face follows it wherever it went.
 */
internal class Placements(val offsets: Map<ElementId?, Vec3>, val problems: List<Problem>) {
    /** Where the scope [element] stands; null for the part. */
    fun of(element: ElementId?): Vec3 = offsets[element] ?: Vec3.ZERO

    companion object {
        fun of(part: Part, parameters: Map<String, Quantity>): Placements {
            val problems = mutableListOf<Problem>()
            fun origin(written: List<String>, whose: String): Vec3 {
                val axes = written.zip(listOf("x", "y", "z")) { expression, axis ->
                    evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
                        ?: null.also {
                            problems += Problem(
                                "the origin $axis '$expression' of $whose is not a length",
                                remedy = "give it a length, as 10 mm",
                            )
                        }
                }
                return Vec3(axes[0] ?: 0.0, axes[1] ?: 0.0, axes[2] ?: 0.0)
            }
            val offsets = HashMap<ElementId?, Vec3>()
            offsets[null] = origin(part.origin, part.name)
            // Each element from where what holds it stands, once; the part holds the outermost.
            fun place(element: ElementId?): Vec3 = offsets[element] ?: part.element(checkNotNull(element)).let { held ->
                (place(held.parent) + origin(held.origin, held.name)).also { offsets[element] = it }
            }
            part.elements.forEach { place(it.id) }
            return Placements(offsets, problems)
        }
    }
}

/** [this] construction geometry moved by [offset]. */
internal fun DatumGeometry.movedBy(offset: Vec3): DatumGeometry = if (offset == Vec3.ZERO) {
    this
} else {
    when (this) {
        is DatumGeometry.Plane -> copy(frame = frame.copy(origin = frame.origin + offset))
        is DatumGeometry.Line -> copy(origin = origin + offset)
        is DatumGeometry.Point -> copy(at = at + offset)
    }
}
