package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ElementId
import dittocad.model.document.Part

/**
 * Where each scope of a part stands in the document: the part at its origin, under null, and each element at its own
 * origin from where what holds it stands. Everything a scope places by its own numbers, an origin, a principal plane, a
 * sketch on one, construction geometry, is placed from there; what follows a face follows it wherever it went.
 */
internal class Placements(
    val offsets: Map<ElementId?, Vec3>,
    val problems: List<Problem>,
    private val links: Map<ElementId, Transform> = emptyMap(),
) {
    /** Where the scope [element] stands; null for the part. */
    fun of(element: ElementId?): Vec3 = offsets[element] ?: Vec3.ZERO

    /** What carries what instance [element]'s source makes to where the instance stands it, turned; null for no instance. */
    fun linkOf(element: ElementId): Transform? = links[element]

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
            return Placements(offsets, problems, linksOf(part, parameters, offsets, problems))
        }

        /**
         * What carries each instance's source's volumes to the instance: from where the source stands, turned through the
         * instance's origin, and stood there.
         */
        private fun linksOf(
            part: Part,
            parameters: Map<String, Quantity>,
            offsets: Map<ElementId?, Vec3>,
            problems: MutableList<Problem>,
        ): Map<ElementId, Transform> {
            fun angle(expression: String, whose: String): Double =
                evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value
                    ?: 0.0.also {
                        problems += Problem("the angle '$expression' of $whose is not an angle", remedy = "give it an angle, as 90 deg")
                    }
            // An instance takes its source's volumes from where the source stands, turns them through its own origin, and
            // stands them there.
            return part.elements.mapNotNull { element ->
                val link = element.link?.takeIf { it.source in part.elementsById } ?: return@mapNotNull null
                val at = offsets.getValue(element.id)
                val turned = link.angles.zip(listOf(Vec3.X, Vec3.Y, Vec3.Z)) { written, axis ->
                    Transform.rotation(axis, angle(written, element.name))
                }.reduce { first, then -> then after first }
                element.id to
                    (Transform.translation(at) after turned after Transform.translation(Vec3.ZERO - offsets.getValue(link.source)))
            }.toMap()
        }
    }
}

/** [this] construction geometry moved by [transform], turned or reflected. */
fun DatumGeometry.transformedBy(transform: Transform): DatumGeometry = when (this) {
    is DatumGeometry.Plane -> DatumGeometry.Plane(frame.transformed(transform))
    is DatumGeometry.Line -> DatumGeometry.Line(transform.point(origin), transform.direction(direction).normalized(), ray)
    is DatumGeometry.Point -> DatumGeometry.Point(transform.point(at))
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
