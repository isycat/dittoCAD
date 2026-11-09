package dittocad.ui

import dittocad.code.Control
import dittocad.code.ControlValue
import dittocad.code.Plane
import dittocad.code.Size
import dittocad.code.Solid
import dittocad.code.controlDriving
import dittocad.code.parts
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.abs

/**
 * [size], one of [face]'s own, as a number of its code volume's script drives it: where it runs the whole width, depth
 * or height of a box the script made, or is a cylinder's radius, and the script writes that size as a number, or names
 * a parameter it declares as one. Its value to edit is that number, as the script writes it. Null for any other size,
 * a face of no code volume, and a box the script turns, whose sides no longer run along the axes it was drawn on.
 */
internal fun Session.codeDriven(face: FaceKey, size: Annotation): DrivenSize? {
    val feature = makerOf(face.face.name)
    val script = evaluation.scripts[feature] ?: return null
    val primitive = PRIMITIVE.matchEntire(face.face.name.value.removePrefix("${feature.value}/"))?.groupValues?.get(1)
    val extrusion = primitive?.let { name -> script.declarations.bodies.firstNotNullOfOrNull { it.solid.unturned(name) } }
    val measured = extrusion?.let { measureOf(size, axesOf(it.plane)) }
    val control = measured?.let { (which, _) -> script.controlDriving(extrusion.name, which) }
    val millimetres = control?.let(::millimetresOf)
    // Where the face is cut short of the box's whole size, its own size is not the number.
    val whole = millimetres != null && abs(abs(millimetres) - measured.second) <= SAME_LENGTH * maxOf(1.0, measured.second)
    return control?.takeIf { whole }?.let { DrivenSize(it.label, it.value.toString(), size, control = it.id) }
}

/** Which size of a box or a cylinder drawn along [axes] [size] is, and how long; null for one along none of them. */
private fun measureOf(size: Annotation, axes: Triple<Vec3, Vec3, Vec3>): Pair<Size, Double>? = when (size) {
    is Annotation.Span -> {
        val along = size.to - size.from
        val direction = along.normalized()
        listOf(axes.first to Size.WIDTH, axes.second to Size.DEPTH, axes.third to Size.HEIGHT)
            .firstOrNull { (axis, _) -> (direction cross axis).length <= ALONG }?.let { it.second to along.length }
    }
    is Annotation.Radius -> Size.RADIUS to (size.to - size.centre).length
    else -> null
}

/** What [control] holds in millimetres, where it is a length. */
private fun millimetresOf(control: Control): Double? {
    val number = control.value as? ControlValue.Number
    return number?.unit?.takeIf { it.dimension == Dimension.LENGTH }?.let { number.number.toDouble() * it.size }
}

/** The control a size [size] of [feature] stands for sets, where a code volume's number drives it. */
internal fun Session.controlOf(feature: FeatureId, size: DrivenSize) =
    size.control?.let { id -> evaluation.scripts[feature]?.controls?.firstOrNull { it.id == id } }

/**
 * The sizes of [feature], a code volume, that numbers of its script drive, each once: of the faces it made in the view,
 * each face's own as [ownOf] gives them, on one where [visible] says it is seen, the face the viewer sees most squarely.
 */
internal fun Session.codeSizes(feature: FeatureId, ownOf: (FaceKey) -> List<Annotation>, visible: (Vec3) -> Boolean): List<DrivenSize> {
    if (evaluation.scripts[feature] == null) return emptyList()
    val towards = view.camera.facing
    val faces = view.shown.faces.filter { makerOf(it.face.name) == feature && toolOf(it.body) == null }
    val found = faces.flatMap { face ->
        ownOf(face).mapNotNull { size -> codeDriven(face, size)?.let { it to face } }
    }
    return found.groupBy { it.first.control }.values.mapNotNull { sizes ->
        sizes.maxByOrNull { (size, face) ->
            val middle = middleOf(size.annotation)
            (if (visible(middle)) SEEN else 0.0) + (face.face.normalAt(middle) dot towards)
        }?.first
    }
}

private fun middleOf(size: Annotation): Vec3 = when (size) {
    is Annotation.Span -> (size.from + size.to) * HALF
    is Annotation.Radius -> size.to
    else -> Vec3.ZERO
}

/** The extrusion named [name] in this instruction, where no rotation turns it; null where it is not here, or is turned. */
private fun Solid.unturned(name: String): Solid.Extrusion? = when (this) {
    is Solid.Extrusion -> takeIf { it.name == name }
    is Solid.Rotated -> null
    else -> parts.firstNotNullOfOrNull { it.unturned(name) }
}

/** The directions an extrusion drawn on [plane] runs: its profile's width, then its depth, then its own distance. */
private fun axesOf(plane: Plane): Triple<Vec3, Vec3, Vec3> = when (plane) {
    Plane.XY -> Triple(Vec3.X, Vec3.Y, Vec3.Z)
    Plane.XZ -> Triple(Vec3.X, Vec3.Z, -Vec3.Y)
    Plane.YZ -> Triple(Vec3.Y, Vec3.Z, Vec3.X)
}

// A code volume's face: its feature's id, a slash, the primitive that made it, then the face's role in it.
private val PRIMITIVE = Regex("""(.+?)\.(?:top|bottom|(?:hole\d+\.)?side\d+)(?:\W.*)?""")

// How nearly a size must run along an axis, and match a number, to be that number's.
private const val ALONG = 1e-9
private const val SAME_LENGTH = 1e-9
private const val HALF = 0.5

// Seen counts before how squarely: a face's facing adds at most one.
private const val SEEN = 2.0
