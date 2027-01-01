package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ElementId
import dittocad.model.document.Part

/**
 * Where each scope of a part stands in the part: the part's own, under null, and each element where its location and
 * rotation put it in what holds it ([Locating]). Everything a scope places by its own numbers, a principal plane, a
 * sketch on one, construction geometry, a script's volume, is placed from there; what follows a face follows it
 * wherever it went.
 */
internal class Placements(
    val frames: Map<ElementId?, Transform>,
    val problems: List<Problem>,
    private val links: Map<ElementId, Transform> = emptyMap(),
) {
    /** Where the scope [element] stands; null for the part. */
    fun of(element: ElementId?): Transform = frames[element] ?: Transform.IDENTITY

    /** What carries what instance [element]'s source makes to where the instance stands it; null for no instance. */
    fun linkOf(element: ElementId): Transform? = links[element]

    companion object {
        fun of(part: Part, parameters: Map<String, Quantity>): Placements {
            val problems = mutableListOf<Problem>()
            val frames = LinkedHashMap<ElementId?, Transform>()
            frames[null] = Transform.IDENTITY
            // Each element from where what holds it stands, once; the part holds the outermost.
            fun place(element: ElementId?): Transform = frames[element] ?: part.element(checkNotNull(element)).let { held ->
                val own = Locating.transformOf(held, parameters) { said ->
                    problems += Problem("$said, where ${held.name} stands", remedy = "give it a number with its unit, as 10 mm or 90 deg")
                }
                (place(held.parent) after own).also { frames[element] = it }
            }
            part.elements.forEach { place(it.id) }
            // An instance takes its source's volumes from where the source stands and stands them where it stands itself.
            val links = part.elements.mapNotNull { element ->
                val link = element.link?.takeIf { it.source in part.elementsById } ?: return@mapNotNull null
                element.id to (frames.getValue(element.id) after frames.getValue(link.source).inverse())
            }.toMap()
            return Placements(frames, problems, links)
        }
    }
}

/** [this] construction geometry moved by [transform], turned or reflected. */
fun DatumGeometry.transformedBy(transform: Transform): DatumGeometry = when (this) {
    is DatumGeometry.Plane -> if (image == null) DatumGeometry.Plane(frame.transformed(transform)) else imageMoved(image, transform)
    is DatumGeometry.Line -> DatumGeometry.Line(transform.point(origin), transform.direction(direction).normalized(), ray)
    is DatumGeometry.Point -> DatumGeometry.Point(transform.point(at))
}

// An image grows with what moves it, its plane's axes staying of length one.
private fun DatumGeometry.Plane.imageMoved(image: LaidImage, transform: Transform): DatumGeometry.Plane {
    val x = transform.direction(frame.x)
    return DatumGeometry.Plane(
        Frame(transform.point(frame.origin), x.normalized(), transform.direction(frame.y).normalized()),
        image.copy(width = image.width * x.length, height = image.height * x.length),
    )
}

/** [this] construction geometry moved by [transform], unless that moves nothing. */
internal fun DatumGeometry.movedBy(transform: Transform): DatumGeometry = if (transform ==
    Transform.IDENTITY
) {
    this
} else {
    transformedBy(transform)
}
