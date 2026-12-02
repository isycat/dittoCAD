// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.ControlValue
import dittocad.code.Drive
import dittocad.code.Plane
import dittocad.code.Script
import dittocad.code.Size
import dittocad.code.Solid
import dittocad.code.driving
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.parts
import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import kotlin.math.abs

/**
 * [size], one of [face]'s own, as a number of its code volume's script drives it: where it runs the whole width, depth
 * or height of a box the script made, or is a cylinder's radius, and the script computes that size from one number in
 * proportion to it (`size`, `size * 2`, `size + 2.mm`). Its value to edit is the size; set, it writes that number. Null
 * for any other size, a face of no code volume, and a box the script turns, whose sides no longer run along the axes it
 * was drawn on.
 */
internal fun Session.codeDriven(face: FaceKey, size: Annotation): DrivenSize? {
    val feature = seenMakerOf(face) ?: return null
    val script = evaluation.scripts[feature] ?: return null
    val extrusion = extrusionOf(face, feature, script)
    val measured = extrusion?.let { measureOf(size, axesOf(it.plane)) }
    val drive = measured?.let { script.driving(extrusion.name, it.first) }
    val value = drive?.value(evaluation.parameters.exact::get)?.takeIf { it.dimension == Dimension.LENGTH }
    // Where the face is cut short of the box's whole size, its own size is not the number's.
    val whole = value != null && abs(abs(value.quantity.value) - measured.second) <= SAME_LENGTH * maxOf(1.0, measured.second)
    return drive?.takeIf { whole }?.let {
        val shown = if (it.isDirect) it.control.value.toString() else checkNotNull(value).written(Units.shown)
        DrivenSize(it.control.label, shown, size, drive = it)
    }
}

/** The extrusion of [feature]'s [script] that made [face], where no rotation turns it. */
private fun extrusionOf(face: FaceKey, feature: FeatureId, script: Script): Solid.Extrusion? {
    val primitive = PRIMITIVE.matchEntire(face.name.value.removePrefix("${feature.value}/"))?.groupValues?.get(1)
    return primitive?.let { name -> script.declarations.bodies.firstNotNullOfOrNull { it.solid.unturned(name) } }
}

/**
 * What [drive]'s number is to be written as for its size to be [expression], a number with its unit; null for anything
 * else, which would put a number in place of what was typed, and where no number gives it exactly.
 */
internal fun Session.drivenSetting(drive: Drive, expression: String): ControlValue.Number? {
    val exact = evaluation.parameters.exact
    return ControlValue.parse(expression)?.let {
        parseMaths(expression).valueOrNull()?.exactly(exact::get)
    }?.let { drive.setting(it, exact::get) }
}

/** Checks what is typed as a size [drive] sets: a length as a number, which a number in place of the script's gives exactly. */
internal fun Session.driveCheck(drive: Drive): (String) -> FieldCheck = { text ->
    val definition = definitionOf(text, Dimension.LENGTH)
    when {
        ControlValue.parse(definition)?.dimension != Dimension.LENGTH ->
            FieldCheck.Invalid("a length as the script writes it, with its unit: ${drive.control.value}")
        drivenSetting(
            drive,
            definition,
        ) == null -> FieldCheck.Invalid("no number in place of ${drive.control.value} gives $definition exactly")
        else -> FieldCheck.Valid(null, definition)
    }
}

/**
 * The handles that drag the faces of [feature], a code volume, by the numbers of its script that drive them (report
 * 281: what already defines a face edits it): a box's top and its sides that face along its width and depth, a
 * cylinder's top and its round side, where the script computes that size from one number in proportion to it. A drag
 * writes that number. None for a number a parameter's own handle drags already.
 */
internal fun Session.codeFaceHandlesOf(feature: FeatureId): List<Handle> {
    val script = evaluation.scripts[feature] ?: return emptyList()
    val dragged = evaluation.scriptHandles[feature].orEmpty().mapNotNull { it.control }.toSet()
    val exact = evaluation.parameters.exact
    return MadeFaces.of(view.shown).of(feature).map { it.key }.filter { toolOf(it.body) == null }.mapNotNull { face ->
        val extrusion = extrusionOf(face, feature, script)
        val middle = view.shown.meshOf(face)?.let { middleOf(face.face, it) } ?: return@mapNotNull null
        val (size, axis) = extrusion?.let { sizeMovedBy(face, it.plane, face.face.normalAt(middle)) } ?: return@mapNotNull null
        val drive = script.driving(extrusion.name, size)?.takeIf { it.control.id !in dragged } ?: return@mapNotNull null
        val length = drive.value(exact::get)?.takeIf { it.dimension == Dimension.LENGTH }?.quantity?.value?.takeIf { it > 0.0 }
        val rate = drive.rate(exact::get)
        val number = drive.control.value as? ControlValue.Number
        val millimetres = number?.unit?.let { number.number.toDouble() * it.size * (if (number.negative) -1.0 else 1.0) }
        if (length == null || rate == null || millimetres == null) return@mapNotNull null
        Handle(
            drive.control.label,
            middle,
            face.face.normalAt(middle),
            length,
            Moves.Numbers(listOf(Term(Target.Control(drive.control.id), millimetres, 1.0 / rate))),
            axis = axis,
        )
    }
}

/**
 * Which size of an extrusion drawn on [plane] moving [face] sets, and for a round side its axis: the top and the far
 * sides of a box, those facing along the plane's normal and its axes; a cylinder's round side its radius.
 */
private fun sizeMovedBy(face: FaceKey, plane: Plane, normal: Vec3): Pair<Size, Pair<Vec3, Vec3>?>? =
    when (val surface = face.face.surface) {
        is Cylinder -> (Size.RADIUS to (surface.frame.origin to surface.frame.z)).takeIf {
            (surface.frame.z cross axesOf(plane).third).length <=
                ALONG
        }
        is dittocad.kernel.geometry.Plane -> {
            val (width, depth, height) = axesOf(plane)
            listOf(width to Size.WIDTH, depth to Size.DEPTH, height to Size.HEIGHT)
                .firstOrNull { (axis, _) -> (normal - axis).length <= ALONG }?.let { it.second to null }
        }
        else -> null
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

/**
 * The sizes of [feature], a code volume, that numbers of its script drive, each once: of the faces it made in the view,
 * each face's own as [ownOf] gives them for a view, on one the view sees, the face it sees most squarely.
 */
internal fun Session.codeSizes(feature: FeatureId, ownOf: (FaceKey) -> ByView<List<Annotation>>): ByView<List<DrivenSize>> {
    if (evaluation.scripts[feature] == null) return unturned(emptyList())
    val faces = MadeFaces.of(view.shown).of(feature).map { it.key }.filter { toolOf(it.body) == null }
    // Which number drives a size is the same wherever the view puts it: each place asked once, of the few a face has.
    val own = faces.map { face ->
        val driven = Answers<Annotation, DrivenSize>()
        val sizes = ownOf(face)
        ByView { view -> sizes.at(view).mapNotNull { size -> driven.of(size) { codeDriven(face, size) }?.let { it to face } } }
    }
    return ByView { view ->
        val towards = view.camera.facing
        own.flatMap { it.at(view) }.groupBy { it.first.drive }.values.mapNotNull { sizes ->
            // Whether a size's middle is seen is a ray cast through the model: asked only of those that could still win.
            bestScored(sizes, { (size, face) -> SEEN + (face.face.normalAt(middleOf(size.annotation)) dot towards) }) { (size, face) ->
                val middle = middleOf(size.annotation)
                (if (view.visible(middle)) SEEN else 0.0) + (face.face.normalAt(middle) dot towards)
            }?.first
        }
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
