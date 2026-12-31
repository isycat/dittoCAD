// It sizes the part's own solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.Drive
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SolidShape
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import dittocad.model.document.withRadius
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.model.evaluation.makerOf
import dittocad.numbers.withoutFloatNoise
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.InPart
import dittocad.viewport.Scene
import kotlin.concurrent.Volatile
import kotlin.math.abs

/** The numbers of a volume's definition that are sizes on the model, each of its [dimension]. */
enum class SizeField(private val labelSaid: () -> String, val dimension: Dimension = Dimension.LENGTH) {
    WIDTH({ Language.spoken.width() }),
    HEIGHT({ Language.spoken.height() }),
    RADIUS({ Language.spoken.radius() }),
    DISTANCE({ Language.spoken.distance() }),
    SECOND_DISTANCE({ Language.spoken.secondDistance() }),
    ANGLE({ Language.spoken.angle() }, Dimension.ANGLE),
    SPACING({ Language.spoken.spacing() }),
    COUNT({ Language.spoken.count() }, Dimension.NONE),
    THICKNESS({ Language.spoken.thickness() }),
    PORTION({ Language.spoken.portion() }, Dimension.NONE),
    DIAMETER({ Language.spoken.diameter() }),
    SIDES({ Language.spoken.sides() }, Dimension.NONE),
    ;

    /** The words, in the language spoken now. */
    val label: String get() = labelSaid()
}

/**
 * A size a definition drives: which number it is, by its [label], its expression as written, and where it is drawn.
 * A [measured] one is what the geometry measures where nothing drives it yet; set, it becomes a dimension. One that can
 * be dragged to where it reads best has a [move]. Its number is of [dimension]: a length, or an angle. One a code
 * volume's script computes is set through the number of the script that [drive]s it. Its [key] tells it from the others shown, which a number that
 * drives two sizes shares its label with. One that is an item of a sketch, a dimension, [stands] for it, to be picked.
 */
class DrivenSize(
    val label: String,
    val expression: String,
    val annotation: Annotation,
    val measured: Boolean = false,
    val move: SizeMove? = null,
    val dimension: Dimension = Dimension.LENGTH,
    val drive: Drive? = null,
    val key: String = label,
    val stands: SketchItem? = null,
    /**
     * Whether the number is written negated whole, as `-50 mm` or `-thickness`, its sign the way it goes: [expression]
     * is then its magnitude, as the size reads and is typed, and the sign is kept when it is set (no "-50" on the model).
     */
    val negated: Boolean = false,
    /** The half of a blend a cut divided whose own size it is, by the wall of the cut that bounds it; null for the blend's. */
    val half: FaceReference? = null,
)

/** These sizes drawn where [motion] carries them; as they are without one. */
internal fun List<DrivenSize>.carried(motion: Transform?): List<DrivenSize> =
    if (motion == null || motion == Transform.IDENTITY) this else map { it.drawnAs(it.annotation.carried(motion)) }

/** This size drawn as [annotation]. */
internal fun DrivenSize.drawnAs(annotation: Annotation) =
    DrivenSize(label, expression, annotation, measured, move, dimension, drive, key, stands, negated, half)

/** [this] carried by [motion]: its points moved, its ways turned. */
internal fun Annotation.carried(motion: Transform): Annotation {
    fun at(point: Vec3) = motion.point(point)
    fun way(direction: Vec3) = motion.direction(direction)
    return when (this) {
        is Annotation.Span -> copy(
            from = at(from),
            to = at(to),
            away = away?.let(::way),
            normal = normal?.let(::way),
            label = label?.let(::at),
        )
        is Annotation.Radius -> copy(centre = at(centre), to = at(to), label = label?.let(::at), round = round?.let(::way))
        is Annotation.Note -> copy(at = at(at), along = along?.let(::way), normal = normal?.let(::way))
        is Annotation.Angle -> copy(
            vertex = at(vertex),
            from = way(from),
            to = way(to),
            label = label?.let(::at),
            about = about?.let(::way),
        )
    }
}

/**
 * Dragging a size's text: [start] as the drag starts, [to] each screen point it is dragged to, of an image of a size in
 * pixels seen through a camera, [end] as it ends.
 */
class SizeMove(val start: () -> Unit, val to: (androidx.compose.ui.geometry.Offset, Camera, Pair<Int, Int>) -> Unit, val end: () -> Unit)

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
 * or a chamfer's distance, on a face it made in [scene] or [held] there of a file's solid, as [blendSizes] places it. A draft's angle stands on its neutral
 * plane: [plane], where it follows a plane or a flat face. None where a number does not evaluate to a length: the
 * feature's failure says why.
 */
fun drivenSizes(
    feature: Feature,
    parameters: Map<String, Quantity>,
    camera: Camera,
    onFace: ((Vec3) -> Boolean)? = null,
    visible: (Vec3) -> Boolean = { true },
    over: (Vec3) -> Over = { Over.AIR },
    scene: Scene? = null,
    sketches: SketchLookup = { null },
    tool: Body? = null,
    scope: Transform = Transform.IDENTITY,
    motion: Transform? = null,
    plane: Frame? = null,
    held: Set<FaceName> = emptySet(),
): List<DrivenSize> = drivenSlots(feature, parameters, onFace, scene, sketches, tool, scope, motion, plane, held)
    .at(SizeView(camera, visible = visible, over = over))

/**
 * [drivenSizes], found once for what is made and selected: what each size is, and every place it could go; only which
 * place it goes to, and which way it reads there, is chosen for each view.
 */
internal fun drivenSlots(
    feature: Feature,
    parameters: Map<String, Quantity>,
    onFace: ((Vec3) -> Boolean)? = null,
    scene: Scene? = null,
    sketches: SketchLookup = { null },
    tool: Body? = null,
    scope: Transform = Transform.IDENTITY,
    motion: Transform? = null,
    plane: Frame? = null,
    held: Set<FaceName> = emptySet(),
): ByView<List<DrivenSize>> {
    val choosing = Choosing(onFace) { labelOf(it, parameters) }
    // What sizes stand on: the part's bodies the scene draws, and the prism the feature adds or takes away; never another
    // part's, whose features share the part's ids (regression case 571). Listed only for the sizes that ask: a blend's,
    // each frame its sizes follow the view, listed every body of the RC buggy for none (2026-11-20).
    val bodies by lazy { scene?.own?.filterNot { ofAnotherPart(it.id) }?.map { it.body }.orEmpty() + listOfNotNull(tool) }
    val sizes = when (val definition = feature.definition) {
        // What its numbers place, as it is made, stands where its own location and rotation take what it makes.
        is ExtrudeFeature -> extrusionSizes(feature, parameters, bodies, choosing, scope).let { sizes ->
            if (definition.profile is ProfileDefinition.Drawn) {
                sizes.map { it.carried(motion) }
            } else {
                sizes
            }
        }
        is ImportedFeature -> definition.sphere?.let { ballRadius(definition, it, parameters, scope) }
            ?.map { listOf(it).carried(motion) } ?: unturned(emptyList())
        is FaceMoveFeature -> listOf(movedDistance(definition, parameters, bodies, choosing)).each()
        is BlendFeature -> scene?.let { blendSizes(feature, parameters, it, onFace, held) } ?: unturned(emptyList())
        is RevolveFeature -> unturned(listOfNotNull(scene?.let { turnSize(feature, parameters, it, sketches) }))
        is PatternFeature -> scene?.let { repeatSizes(feature, parameters, it) } ?: unturned(emptyList())
        is ShellFeature -> listOfNotNull(scene?.let { wallSize(feature, parameters, it) }).each()
        is DraftFeature -> listOfNotNull(scene?.let { draftSize(feature, parameters, it, plane) }).each()
        // A code volume's sizes are its script's numbers' (codeSizes); a mirror and a cut by a plane have only a plane;
        // a sketch's sizes are its own, construction geometry has a place, not a size, and an import is as its file gives it.
        is CodeFeature, is MirrorFeature, is PlaneCutFeature, is SketchFeature,
        // A sweep's and a loft's sizes are their sketches'.
        is ConstructionFeature, is SweepFeature, is LoftFeature, is FaceDeleteFeature,
        // A face constraint is only read from an older file, and made a link as it opens.
        is FaceConstraintFeature,
        // An image is sized in the inspector, or by a line drawn on it.
        is ImageFeature,
        -> unturned(emptyList())
    }
    val magnitudes = Magnitudes(parameters)
    return sizes.map { placed -> placed.map { it.asMagnitude(magnitudes) } }
}

/** How sizes written negated whole read as magnitudes, with [parameters]' values: each written once, however often drawn. */
private class Magnitudes(private val parameters: Map<String, Quantity>) {
    private val written = HashMap<String, String>()
    private val texts = HashMap<String, String>()

    fun of(expression: String): String = written.getOrPut(expression) { magnitudeOf(expression) }

    fun textOf(magnitude: String): String = texts.getOrPut(magnitude) { labelOf(magnitude, parameters) }
}

/**
 * [this] as the magnitude it measures where its number is negated whole: a length on the model is never negative, its
 * way shown by where it is drawn. A coordinate keeps its sign.
 */
private fun DrivenSize.asMagnitude(magnitudes: Magnitudes): DrivenSize {
    if (dimension != Dimension.LENGTH || label in HandleName.ORIGIN) return this
    val magnitude = magnitudes.of(expression)
    if (magnitude == expression.trim()) return this
    val text = magnitudes.textOf(magnitude)
    val drawn = when (annotation) {
        is Annotation.Span -> annotation.copy(text = text)
        is Annotation.Radius -> annotation.copy(text = text)
        else -> return this
    }
    return DrivenSize(label, magnitude, drawn, measured, move, dimension, drive, key, stands, negated = true)
}

/** [expression] without the minus that negates it whole, `-50 mm` as `50 mm`, `-(a + b)` as `a + b`; else as it is. */
internal fun magnitudeOf(expression: String): String {
    val written = expression.trim()
    if (!written.startsWith("-")) return written
    val rest = written.drop(1).trim()
    if (rest.startsWith("(") && rest.endsWith(")") && closesAtEnd(rest)) return rest.substring(1, rest.length - 1).trim()
    // A single term alone: a number with its unit, or a name; anything more would change what the minus applies to.
    return if (SINGLE_TERM.matches(rest)) rest else written
}

/** [typed], a magnitude, negated whole, as a size written negated is set. */
internal fun negating(typed: String): String {
    val written = typed.trim()
    return when {
        written.startsWith("-") -> magnitudeOf(written).takeIf { it != written } ?: "-($written)"
        SINGLE_TERM.matches(written) -> "-$written"
        else -> "-($written)"
    }
}

// Whether the bracket opening [text] is the one that closes at its end.
private fun closesAtEnd(text: String): Boolean {
    var depth = 0
    text.forEachIndexed { index, char ->
        if (char == '(') depth++
        if (char == ')') depth--
        if (depth == 0 && index < text.length - 1) return false
    }
    return depth == 0
}

// A number with its unit, or a name: what a minus before it negates whole.
private val SINGLE_TERM = Regex("""^(\d+(\.\d+)?\s*[\p{L}°µ]*|[\p{L}_][\p{L}\d_]*)$""")

/**
 * The sizes of [feature], an extrusion, with [parameters]' values: a rectangle's or a circle's own and its distance, as
 * [Placing] places them; an extrusion of a sketch or a face its distance, on [bodies] as [sweptDistance] finds it.
 */
private fun extrusionSizes(
    feature: Feature,
    parameters: Map<String, Quantity>,
    bodies: List<Body>,
    choosing: Choosing,
    scope: Transform,
): ByView<List<DrivenSize>> {
    val extrude = feature.definition as ExtrudeFeature
    // Its distance is a size only where it runs its distance: without end, or up to a plane or a face, it has none.
    val runs = extrude.extent == Extent.Distance
    val profile = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> listOf(shape.width, shape.height)
        is ProfileDefinition.Circle -> listOf(shape.radius)
        is ProfileDefinition.Polygon -> listOf(shape.radius)
        // A sketch's sizes are its own, edited in the sketch; a face's outline has none. Its distance is the extrusion's.
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen ->
            return listOfNotNull(sweptDistance(feature, extrude.distance, parameters, bodies, choosing).takeIf { runs }).each()
    }
    val lengths = (extrude.origin + extrude.distance + profile).associateWith { lengthOf(it, parameters) }
    val known = lengths.mapNotNull { (expression, value) -> value?.let { expression to it } }.toMap()
    // A polygon's corners stand where its sides and its angle turn them.
    val corners = (extrude.profile as? ProfileDefinition.Polygon)?.let { cornersOf(it, parameters) ?: return unturned(emptyList()) }
    return if (known.size < lengths.size) unturned(emptyList()) else Placing(extrude, known::getValue, choosing, scope, corners).sizes()
}

/** A ball's radius, from its centre out across the view, where its radius and centre evaluate. */
private fun ballRadius(
    definition: ImportedFeature,
    ball: SolidShape.Sphere,
    parameters: Map<String, Quantity>,
    scope: Transform,
): ByView<DrivenSize>? {
    val radius = lengthOf(ball.radius, parameters) ?: return null
    val (x, y, z) = definition.origin.map { lengthOf(it, parameters) ?: return null }
    val centre = scope.point(Vec3(x, y, z))
    val text = labelOf(ball.radius, parameters)
    return ByView { view ->
        DrivenSize(SizeField.RADIUS.label, ball.radius, Annotation.Radius(centre, centre + view.camera.right * radius, text))
    }
}

/** What [expression] comes to with [parameters]' values, where it is of [dimension]; null where it is not, or fails. */
internal fun quantityOf(expression: String, parameters: Map<String, Quantity>, dimension: Dimension): Quantity? =
    evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == dimension }

/**
 * How far [definition] moved its face, with [parameters]' values: from where the face was to where it is, on a straight
 * edge of it, over the face round it that stretched or shrank to meet it, in [bodies], chosen as [choosing] chooses;
 * none where its distance does not evaluate or the face is not there.
 */
private fun movedDistance(
    definition: FaceMoveFeature,
    parameters: Map<String, Quantity>,
    bodies: List<Body>,
    choosing: Choosing,
): ByView<DrivenSize?> {
    val distance = lengthOf(definition.distance, parameters)?.takeIf { abs(it) > 0.0 } ?: return unturned(null)
    val candidates = bodies.flatMap { body ->
        listOfNotNull(body.faceOfName(FaceName(definition.face.value))).flatMap { moved ->
            moved.edges.filter { it.curve is Line }.mapNotNull { edge ->
                val round = body.facesOn(edge).firstOrNull { it !== moved } ?: return@mapNotNull null
                val normal = moved.normalAt(edge.midpoint)
                Candidate(edge.midpoint - normal * distance, normal * distance, round.normalAt(edge.midpoint), normal)
            }
        }
    }
    return choosing.size(SizeField.DISTANCE, definition.distance, candidates)
}

/**
 * The [distance] [feature] sweeps a profile, an extrusion's of a sketch or a face, with
 * [parameters]' values: on a straight edge two of its sides meet along, swept the whole way, in [bodies], those drawn
 * and the prism it adds or takes away, chosen as [choosing] chooses; none where its distance does not evaluate or no
 * such edge is left whole.
 */
private fun sweptDistance(
    feature: Feature,
    distance: String,
    parameters: Map<String, Quantity>,
    bodies: List<Body>,
    choosing: Choosing,
): ByView<DrivenSize?> {
    val length = lengthOf(distance, parameters)?.let(::abs)?.takeIf { it > 0.0 } ?: return unturned(null)
    return choosing.size(SizeField.DISTANCE, distance, KeptSides.of(feature, length, bodies))
}

/**
 * The edges an extrusion's distance can be drawn on, of the last extrusion asked about, one entry: every face picked
 * and every frame its sizes follow the view asks again, and finding them walks every side the extrusion made (a
 * 727-sided prism's pick, PickGarbageTest). The same bodies are the same objects: an edit makes new ones.
 */
private object KeptSides {
    private class Kept(val feature: FeatureId, val length: Double, val bodies: List<Body>, val candidates: List<Candidate>)

    @Volatile
    private var last: Kept? = null

    fun of(feature: Feature, length: Double, bodies: List<Body>): List<Candidate> {
        last?.takeIf { kept ->
            kept.feature == feature.id && kept.length == length && kept.bodies.size == bodies.size &&
                kept.bodies.indices.all { kept.bodies[it] === bodies[it] }
        }?.let { return it.candidates }
        return sidesOf(feature, length, bodies).also { last = Kept(feature.id, length, bodies.toList(), it) }
    }
}

private fun sidesOf(feature: Feature, length: Double, bodies: List<Body>): List<Candidate> {
    val sides = bodies.flatMap { it.faces }
        .filter { makerOf(it.name) == feature.id && it.name.value.contains(SIDE) }
    return sides.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        .mapNotNull { (edge, faces) ->
            val (from, to) = edge.startVertex.position to edge.endVertex.position
            val along = to - from
            val (one, other) = faces.takeIf { it.size == 2 && edge.curve is Line && abs(along.length - length) <= length * WHOLE }
                ?: return@mapNotNull null
            Candidate(from, along, one.normalAt(edge.midpoint), other.normalAt(edge.midpoint))
        }
}

// What names an extrusion's side; an edge as long as its distance to this share of it was swept the whole way.
private const val SIDE = "side"
private const val WHOLE = 1e-9

/** An edge a size can be drawn on, from [from] along [along], between faces whose outward normals are [one] and [other]. */
private class Candidate(val from: Vec3, val along: Vec3, val one: Vec3, val other: Vec3)

/** Places an extrusion's sizes: each number's value given by [length], each on what [choosing] chooses for a view. */
private class Placing(
    val extrude: ExtrudeFeature,
    val length: (String) -> Double,
    val choosing: Choosing,
    val scope: Transform,
    val corners: Corners? = null,
) {
    private val onFace = choosing.onFace
    private val label = choosing.label

    // Drawn at its origin on its plane, carried where its scope stands, turned with it, as the engine places it.
    private val frame = frameOn(extrude.plane, extrude.origin.map(length).let { (x, y, z) -> Vec3(x, y, z) }).transformed(scope)
    private val start = frame.origin
    private val distance = length(extrude.distance)

    // Its distance is a size only where it runs its distance: without end, or up to a plane or a face, it has none.
    private val runsItsDistance = extrude.extent == Extent.Distance
    private val sweep = frame.z * distance

    // The end cap's outward normal, and the start's.
    private val out = frame.z * (if (distance < 0) -1.0 else 1.0)

    fun sizes(): ByView<List<DrivenSize>> = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> box(shape, length(shape.width), length(shape.height))
        is ProfileDefinition.Circle -> cylinder(shape, length(shape.radius))
        is ProfileDefinition.Polygon -> corners?.let { prism(shape, length(shape.radius), it) } ?: unturned(emptyList())
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> unturned(emptyList())
    }

    private fun box(shape: ProfileDefinition.Rectangle, width: Double, height: Double): ByView<List<DrivenSize>> {
        val (x, y) = frame.x to frame.y
        val ys = listOf(0.0 to -y, height to y)
        val xs = listOf(0.0 to -x, width to x)
        val zs = listOf(Vec3.ZERO to -out, sweep to out)
        val widths = ys.flatMap { (at, side) -> zs.map { (z, cap) -> Candidate(start + y * at + z, x * width, side, cap) } }
        val heights = xs.flatMap { (at, side) -> zs.map { (z, cap) -> Candidate(start + x * at + z, y * height, side, cap) } }
        val lengths = xs.flatMap { (ax, sx) -> ys.map { (ay, sy) -> Candidate(start + x * ax + y * ay, sweep, sx, sy) } }
        return listOfNotNull(
            choosing.size(SizeField.WIDTH, shape.width, widths),
            choosing.size(SizeField.HEIGHT, shape.height, heights),
            choosing.size(SizeField.DISTANCE, extrude.distance, lengths).takeIf { runsItsDistance },
        ).each()
    }

    private fun cylinder(shape: ProfileDefinition.Circle, radius: Double): ByView<List<DrivenSize>> {
        // Whether the circle's side the way [way] lies on the picked face, where one is: every side, where none is.
        fun onTheFace(way: Vec3) = onFace?.invoke(start + way * radius + sweep * HALF) != false
        val around = (0 until AROUND).map { step ->
            val turn = 2 * kotlin.math.PI * step / AROUND
            frame.x * kotlin.math.cos(turn) + frame.y * kotlin.math.sin(turn)
        }.filter(::onTheFace)
        val (radiusText, distanceText) = label(shape.radius) to label(extrude.distance)
        return ByView { view ->
            val camera = view.camera
            val cap = if ((out dot camera.facing) > 0) start + sweep else start
            // The side of the circle across the view, its outline as seen; on a picked face, the side of it on the face.
            val right = camera.right
            val across = (right - frame.z * (right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
            val seen = (listOf(across).filter(::onTheFace) + around).maxByOrNull { it dot right } ?: return@ByView emptyList()
            val rim = cap + seen * radius
            val side = start + seen * radius
            val radiusSize = DrivenSize(SizeField.RADIUS.label, shape.radius, Annotation.Radius(cap, rim, radiusText))
            val distanceSize =
                DrivenSize(SizeField.DISTANCE.label, extrude.distance, Annotation.Span(side, side + sweep, seen, distanceText))
            listOfNotNull(radiusSize, distanceSize.takeIf { runsItsDistance })
        }
    }

    /**
     * A prism's radius, from the middle of the cap facing the view to its corner furthest to the view's right, and its
     * distance along one of its side edges, chosen as a box's are.
     */
    private fun prism(shape: ProfileDefinition.Polygon, radius: Double, corners: Corners): ByView<List<DrivenSize>> {
        fun way(turn: Double) = frame.x * kotlin.math.cos(turn) + frame.y * kotlin.math.sin(turn)
        val half = kotlin.math.PI / corners.sides
        val ways = corners.turns.map(::way)
        val edges = corners.turns.map { turn -> Candidate(start + way(turn) * radius, sweep, way(turn - half), way(turn + half)) }
        val distance = choosing.size(SizeField.DISTANCE, extrude.distance, edges).takeIf { runsItsDistance }
        val radiusText = label(shape.radius)
        val radiusSize = ByView { view ->
            val cap = if ((out dot view.camera.facing) > 0) start + sweep else start
            val seen = ways.maxBy { it dot view.camera.right }
            DrivenSize(SizeField.RADIUS.label, shape.radius, Annotation.Radius(cap, cap + seen * radius, radiusText))
        }
        val sizes = listOfNotNull(distance)
        return ByView { view -> listOf(radiusSize.at(view)) + sizes.mapNotNull { it.at(view) } }
    }

    private companion object {
        const val HALF = 0.5

        // How many sides of a circle are tried for a picked face's sizes, where its side across the view is not on it.
        const val AROUND = 24
        const val SIDE_ON = 1e-6
    }
}

/**
 * Chooses where a size goes among edges it could be drawn on, those on the picked face [onFace] keeps where one is
 * picked, each read as [label] writes it.
 */
private class Choosing(val onFace: ((Vec3) -> Boolean)?, val label: (String) -> String) {
    /**
     * [field]'s size on the best of [candidates] for each view: the one whose line would be drawn over what is least in
     * the way, as the view's [SizeView.over] ranks it; then one seen; then one on the outline as seen, one face towards
     * the viewer and the other away; of those, the one set off most upwards on the screen, above or beside the part as
     * drawings are.
     */
    fun size(field: SizeField, expression: String, candidates: List<Candidate>): ByView<DrivenSize?> {
        // Which of its faces' normals an edge on a picked face is set off along is the face's, whichever way the view looks.
        val kept = candidates.filter { onFace?.invoke(it.from + it.along * HALF) != false }.map { it to onFaceAway(it) }
        if (kept.isEmpty()) return unturned(null)
        val text = label(expression)
        // The size drawn on each edge, set off each way: made once, however often the view turns back to it.
        val drawn = Answers<Pair<Candidate, Vec3>, DrivenSize>()
        return ByView { view ->
            val camera = view.camera
            val facing = camera.facing
            // What an edge's size is drawn over and whether it is seen are rays cast through the model: asked only of the
            // edges that could still beat the best found.
            val (best, faceAway) = bestScoring(kept, { (edge, faceAway) ->
                Over.AIR.rank * OVER_WEIGHT + SEEN + rankOf(edge, facing) + (awayOf(edge, faceAway, facing) dot camera.up)
            }) { (edge, faceAway), beat ->
                val rank = rankOf(edge, facing)
                val middle = edge.from + edge.along * HALF
                val away = awayOf(edge, faceAway, facing)
                val beyond = middle + away * (edge.along.length * BEYOND_SHARE)
                // An edge hidden behind another body is no place for a size the viewer has to read.
                val over = view.over(beyond).rank * OVER_WEIGHT
                val atMost = over + SEEN + rank + (away dot camera.up)
                if (beaten(atMost, beat)) return@bestScoring atMost
                over + (if (view.visible(middle)) SEEN else 0.0) + rank + (away dot camera.up)
            } ?: return@ByView null
            val away = awayOf(best, faceAway, facing)
            drawn.of(best to away) {
                // Set off along one of its faces' normals, it lies in the other face, out of which that one's normal points.
                val normal = if (away == best.other) best.one else best.other
                DrivenSize(field.label, expression, Annotation.Span(best.from, best.from + best.along, away, text, normal))
            }
        }
    }

    /** How [edge] ranks as seen looking [facing]: on the outline best, between two seen faces next, behind the part last. */
    private fun rankOf(edge: Candidate, facing: Vec3): Double {
        val seen = (if ((edge.one dot facing) > 0) 1 else 0) + (if ((edge.other dot facing) > 0) 1 else 0)
        return when (seen) {
            1 -> OUTLINE
            2 -> INSIDE
            else -> HIDDEN
        }
    }

    /** Where a size on [edge] is set off to: on a picked face, [onFaceAway]; else along the face turned away looking [facing]. */
    private fun awayOf(edge: Candidate, onFaceAway: Vec3?, facing: Vec3): Vec3 = onFaceAway
        ?: if ((edge.one dot facing) > 0 && (edge.other dot facing) <= 0) edge.other else edge.one

    /** Where a size on [edge] is set off to on a picked face: in the face's own plane, away from it, along the other face's normal. */
    private fun onFaceAway(edge: Candidate): Vec3? {
        val middle = edge.from + edge.along * HALF
        val step = edge.along.length * BEYOND_SHARE
        return when {
            onFace?.invoke(middle - edge.other * step) == true -> edge.other
            onFace?.invoke(middle - edge.one * step) == true -> edge.one
            else -> null
        }
    }

    private companion object {
        const val HALF = 0.5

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
    val typed = withoutFloatNoise(expression.trim())
    val shown = value.written(Units.onModel)
    // A plain number reads as itself, however its unit was typed: 90 deg as 90°.
    val plain = typed == shown || typed == value.written(Units.shown) || isPlainAsShown(typed)
    return if (plain) shown else "$typed = $shown"
}

/** [definition] with the number [field] stands for written as [expression]. */
fun ExtrudeFeature.withSize(field: SizeField, expression: String): ExtrudeFeature = when (field) {
    SizeField.DISTANCE -> copy(distance = expression)
    SizeField.WIDTH -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(width = expression))
    SizeField.HEIGHT -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(height = expression))
    SizeField.RADIUS -> copy(profile = withRadius(profile, expression))
    SizeField.SIDES -> (profile as? ProfileDefinition.Polygon)?.let { copy(profile = it.copy(sides = expression)) } ?: this
    SizeField.ANGLE -> (profile as? ProfileDefinition.Polygon)?.let { copy(profile = it.copy(angle = expression)) } ?: this
    SizeField.SECOND_DISTANCE, SizeField.SPACING, SizeField.COUNT, SizeField.THICKNESS, SizeField.PORTION, SizeField.DIAMETER,
    -> this
}
