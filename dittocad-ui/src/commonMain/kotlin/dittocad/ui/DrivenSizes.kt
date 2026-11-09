package dittocad.ui

import dittocad.code.ControlId
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.model.document.Extent
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.Scene

/** The numbers of an extrusion's definition that are sizes on the model. */
enum class SizeField(val label: String) { WIDTH("Width"), HEIGHT("Height"), RADIUS("Radius"), DISTANCE("Distance") }

/**
 * A size a definition drives: which number it is, by its [label], its expression as written, and where it is drawn.
 * A [measured] one is what the geometry measures where nothing drives it yet; set, it becomes a dimension. One that can
 * be dragged to where it reads best has a [move]. Its number is of [dimension]: a length, or an angle. One a code
 * volume's script writes is that script's [control]. Its [key] tells it from the others shown, which a number that
 * drives two sizes shares its label with.
 */
class DrivenSize(
    val label: String,
    val expression: String,
    val annotation: Annotation,
    val measured: Boolean = false,
    val move: SizeMove? = null,
    val dimension: Dimension = Dimension.LENGTH,
    val control: ControlId? = null,
    val key: String = label,
)

/** [sizes] each with a key of its own: where several share one, as two sizes one number drives, the second on numbered. */
internal fun keyedApart(sizes: List<DrivenSize>): List<DrivenSize> {
    val seen = HashMap<String, Int>()
    return sizes.map { size ->
        val count = (seen[size.key] ?: 0) + 1
        seen[size.key] = count
        if (count == 1) {
            size
        } else {
            with(size) { DrivenSize(label, expression, annotation, measured, move, dimension, control, "$key $count") }
        }
    }
}

/** Dragging a size's text: [start] as the drag starts, [to] each screen point it is dragged to, [end] as it ends. */
class SizeMove(val start: () -> Unit, val to: (androidx.compose.ui.geometry.Offset) -> Unit, val end: () -> Unit)

// What a size would be drawn over counts before all else; it is looked for this share of the edge beyond it.
internal const val OVER_WEIGHT = 10.0
internal const val BEYOND_SHARE = 0.05

/** What a size's line would be drawn over, worst first: the picked faces, another face of their body, another body, empty space. */
enum class Over {
    PICKED,
    SAME_BODY,
    OTHER_BODY,
    AIR,
    ;

    /** How good a place it is for a size: the higher the better. */
    val rank: Double get() = ordinal.toDouble()
}

/**
 * The sizes [feature]'s definition drives, at the geometry they size, with [parameters]' values, as [camera] sees the
 * part: each on the edge whose size would be drawn over what is least in the way, as [over] says, then on a seen edge
 * of the outline, set off outwards; a circle's radius from its centre on the end the viewer sees. Where [onFace] is
 * given, only the sizes of that face's own edges, set off in its plane, away from it. A blend's size, a fillet's radius
 * or a chamfer's distance, on a face it made in [scene], as [blendSizes] places it. None where a number does not
 * evaluate to a length: the feature's failure says why.
 */
fun drivenSizes(
    feature: Feature,
    parameters: Map<String, Quantity>,
    camera: Camera,
    onFace: ((Vec3) -> Boolean)? = null,
    visible: (Vec3) -> Boolean = { true },
    over: (Vec3) -> Over = { Over.AIR },
    scene: Scene? = null,
): List<DrivenSize> {
    if (feature.definition is FeatureDefinition.Blend) {
        return scene?.let { blendSizes(feature, parameters, it, SizeView(camera, onFace, visible, over)) }.orEmpty()
    }
    val extrude = feature.definition as? FeatureDefinition.Extrude ?: return emptyList()
    val profile = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> listOf(shape.width, shape.height)
        is ProfileDefinition.Circle -> listOf(shape.radius)
        // A sketch's sizes are its own, edited in the sketch; a face's outline has none.
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> return emptyList()
    }
    val lengths = (extrude.origin + extrude.distance + profile).associateWith { expression ->
        evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
    }
    val known = lengths.mapNotNull { (expression, value) -> value?.let { expression to it } }.toMap()
    if (known.size < lengths.size) return emptyList()
    return Placing(extrude, known::getValue, SizeView(camera, onFace, visible, over)) { labelOf(it, parameters) }.sizes()
}

/** An edge a size can be drawn on, from [from] along [along], between faces whose outward normals are [one] and [other]. */
private class Candidate(val from: Vec3, val along: Vec3, val one: Vec3, val other: Vec3)

/**
 * How sizes are placed for a view: by [camera], on the picked face [onFace] keeps, preferring sizes drawn over what
 * [over] ranks best, then edges [visible] says are seen.
 */
internal class SizeView(val camera: Camera, val onFace: ((Vec3) -> Boolean)?, val visible: (Vec3) -> Boolean, val over: (Vec3) -> Over)

/** Places an extrusion's sizes: each number's value given by [length], each label by [label], as [view] sees it. */
private class Placing(
    val extrude: FeatureDefinition.Extrude,
    val length: (String) -> Double,
    val view: SizeView,
    val label: (String) -> String,
) {
    private val camera = view.camera
    private val onFace = view.onFace

    private val start = extrude.origin.map(length).let { (x, y, z) -> Vec3(x, y, z) }
    private val frame = frameOn(extrude.plane, start)
    private val distance = length(extrude.distance)

    // Its distance is a size only where it runs its distance: without end, or up to a plane or a face, it has none.
    private val runsItsDistance = extrude.extent == Extent.Distance
    private val sweep = frame.z * distance

    // The end cap's outward normal, and the start's.
    private val out = frame.z * (if (distance < 0) -1.0 else 1.0)

    fun sizes(): List<DrivenSize> = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> box(shape, length(shape.width), length(shape.height))
        is ProfileDefinition.Circle -> cylinder(shape, length(shape.radius))
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> emptyList()
    }

    private fun box(shape: ProfileDefinition.Rectangle, width: Double, height: Double): List<DrivenSize> {
        val (x, y) = frame.x to frame.y
        val ys = listOf(0.0 to -y, height to y)
        val xs = listOf(0.0 to -x, width to x)
        val zs = listOf(Vec3.ZERO to -out, sweep to out)
        val widths = ys.flatMap { (at, side) -> zs.map { (z, cap) -> Candidate(start + y * at + z, x * width, side, cap) } }
        val heights = xs.flatMap { (at, side) -> zs.map { (z, cap) -> Candidate(start + x * at + z, y * height, side, cap) } }
        val lengths = xs.flatMap { (ax, sx) -> ys.map { (ay, sy) -> Candidate(start + x * ax + y * ay, sweep, sx, sy) } }
        return listOfNotNull(
            size(SizeField.WIDTH, shape.width, widths),
            size(SizeField.HEIGHT, shape.height, heights),
            size(SizeField.DISTANCE, extrude.distance, lengths).takeIf { runsItsDistance },
        )
    }

    private fun cylinder(shape: ProfileDefinition.Circle, radius: Double): List<DrivenSize> {
        val cap = if ((out dot camera.facing) > 0) start + sweep else start
        // The side of the circle across the view, its outline as seen; on a picked face, the side of it on the face.
        val right = camera.right
        val across = (right - frame.z * (right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
        val around = (0 until AROUND).map { step ->
            val turn = 2 * kotlin.math.PI * step / AROUND
            frame.x * kotlin.math.cos(turn) + frame.y * kotlin.math.sin(turn)
        }
        val seen = (listOf(across) + around).filter { onFace?.invoke(start + it * radius + sweep * HALF) != false }
            .maxByOrNull { it dot right } ?: return emptyList()
        val rim = cap + seen * radius
        val side = start + seen * radius
        val radiusSize = DrivenSize(SizeField.RADIUS.label, shape.radius, Annotation.Radius(cap, rim, label(shape.radius)))
        val distanceSize =
            DrivenSize(SizeField.DISTANCE.label, extrude.distance, Annotation.Span(side, side + sweep, seen, label(extrude.distance)))
        return listOfNotNull(radiusSize, distanceSize.takeIf { runsItsDistance })
    }

    /**
     * [field]'s size on the best of [candidates]: the one whose line would be drawn over what is least in the way, as
     * the view's [SizeView.over] ranks it; then one seen; then one on the outline as seen, one face towards the viewer and
     * the other away; of those, the one set off most upwards on the screen, above or beside the part as drawings are.
     */
    private fun size(field: SizeField, expression: String, candidates: List<Candidate>): DrivenSize? {
        val facing = camera.facing
        fun seen(normal: Vec3) = (normal dot facing) > 0
        val kept = candidates.filter { onFace?.invoke(it.from + it.along * HALF) != false }
        val best = kept.maxByOrNull { edge ->
            val shown = listOf(edge.one, edge.other).count(::seen)
            val rank = when (shown) {
                1 -> OUTLINE
                2 -> INSIDE
                else -> HIDDEN
            }
            val middle = edge.from + edge.along * HALF
            val away = awayOf(edge)
            val beyond = middle + away * (edge.along.length * BEYOND_SHARE)
            // An edge hidden behind another body is no place for a size the viewer has to read.
            view.over(beyond).rank * OVER_WEIGHT + (if (view.visible(middle)) SEEN else 0.0) + rank + (away dot camera.up)
        } ?: return null
        val away = awayOf(best)
        // Set off along one of its faces' normals, it lies in the other face, out of which that one's normal points.
        val normal = if (away == best.other) best.one else best.other
        return DrivenSize(field.label, expression, Annotation.Span(best.from, best.from + best.along, away, label(expression), normal))
    }

    /**
     * Where a size on [edge] is set off to: on a picked face, in the face's own plane, away from it, along the other
     * face's normal; otherwise along the face turned away, where one face is seen and the other not.
     */
    private fun awayOf(edge: Candidate): Vec3 {
        val middle = edge.from + edge.along * HALF
        val step = edge.along.length * BEYOND_SHARE
        return when {
            onFace?.invoke(middle - edge.other * step) == true -> edge.other
            onFace?.invoke(middle - edge.one * step) == true -> edge.one
            (edge.one dot camera.facing) > 0 && (edge.other dot camera.facing) <= 0 -> edge.other
            else -> edge.one
        }
    }

    private companion object {
        const val HALF = 0.5

        // How many sides of a circle are tried for a picked face's sizes, where its side across the view is not on it.
        const val AROUND = 24
        const val SIDE_ON = 1e-6

        // How an edge ranks: on the outline as seen best, between two seen faces next, behind the part last.
        const val OUTLINE = 4.0
        const val INSIDE = 2.0
        const val HIDDEN = 0.0
        const val SEEN = 3.0
    }
}

/** How a driven size reads: its value, after the expression that gives it where that is more than the value. */
private fun labelOf(expression: String, parameters: Map<String, Quantity>): String =
    evaluateExpression(expression, parameters).valueOrNull()?.let { sizeLabel(expression, it) } ?: expression

/**
 * How a size reads on the model: its [value], after the [expression] that gives it where that is more than the
 * number itself, as a parameter's name or a formula is.
 */
internal fun sizeLabel(expression: String, value: Quantity): String {
    val typed = expression.trim()
    val shown = value.written(Units.onModel)
    return if (typed == shown || typed == value.written(Units.shown)) shown else "$typed = $shown"
}

/** [definition] with the number [field] stands for written as [expression]. */
fun FeatureDefinition.Extrude.withSize(field: SizeField, expression: String): FeatureDefinition.Extrude = when (field) {
    SizeField.DISTANCE -> copy(distance = expression)
    SizeField.WIDTH -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(width = expression))
    SizeField.HEIGHT -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(height = expression))
    SizeField.RADIUS -> copy(profile = (profile as ProfileDefinition.Circle).copy(radius = expression))
}
