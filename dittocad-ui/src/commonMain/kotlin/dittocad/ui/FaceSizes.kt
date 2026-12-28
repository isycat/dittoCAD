// It works a face's main sizes out where its solid stands, then draws them where its key is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.runtime.snapshots.Snapshot
import dittocad.code.ControlValue
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.filletRunOf
import dittocad.model.evaluation.heldBy
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.planeReadBy
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnWith
import dittocad.viewport.standingAt
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs

/** Which sizes a picked face shows where no definition drives them: its main ones, or each edge's own. */
enum class FaceSizes { OVERALL, EVERY_EDGE }

/**
 * A face's main sizes, measured on its own edges, never a size of what it came from. Its straight edges are grouped by
 * the way they run and its arcs by their circle; each group counts for as much of the outline as it takes, a straight
 * group by its longest edge, a circle by its arcs' length. The two groups that count for most are its main sizes,
 * however much shorter the second is: a flat face's two ways across, one where it is round; a cylinder's radius and
 * height; a cone's two radii (regression case 372). A straight one is drawn on its longest edge, set off outwards in a
 * flat face's plane or off a curved face, where [over] ranks its line best, then higher on the screen, [up]. Null for
 * a face with no edges, as a whole sphere.
 */
fun mainSizes(key: FaceKey, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation>? =
    mainSizesPlaced(key, notation)?.let { it(over, up) }

/** [mainSizes], found once: only where each goes is chosen for what a view draws it over and which way is up. */
internal fun mainSizesPlaced(key: FaceKey, notation: Notation): ((over: (Vec3) -> Over, up: Vec3) -> List<Annotation>)? =
    mainGroups(key, notation).takeIf { it.isNotEmpty() }?.map { it.drawnWith(key) }?.let { groups ->
        { over, up -> groups.map { best(it.options, over, up, emptySet()) } }
    }

/**
 * Several picked faces' main sizes: each face's, but one for each size two of them share by an edge, which is then
 * drawn on that shared edge where the score allows.
 */
fun mainSizesOf(faces: List<FaceKey>, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation> =
    mainSizesOfPlaced(faces, notation)(over, up)

/** [mainSizesOf], found once: only where each goes is chosen for what a view draws it over and which way is up. */
internal fun mainSizesOfPlaced(faces: List<FaceKey>, notation: Notation): (over: (Vec3) -> Over, up: Vec3) -> List<Annotation> {
    val shared = faces.flatMap { it.face.edges.distinct() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val merged = mutableListOf<MainSize>()
    faces.flatMap { face -> mainGroups(face, notation).map { it.drawnWith(face) } }.forEach { group ->
        val same = merged.indexOfFirst { kept -> kept.options.any { (edge, _) -> edge != null && group.options.any { it.first === edge } } }
        if (same < 0) merged += group else merged[same] = MainSize(merged[same].counts, merged[same].options + group.options)
    }
    return { over, up -> merged.map { best(it.options, over, up, shared) } }
}

/** One of a face's main sizes: how much of its outline it counts for, and each edge it can be drawn on with its size there. */
internal class MainSize(val counts: Double, val options: List<Pair<Edge?, Annotation>>) {
    /** These sizes, worked out where [key]'s solid stands, drawn where [key] is. */
    fun drawnWith(key: FaceKey) = MainSize(counts, options.map { (edge, size) -> edge to size.drawnWith(key) })
}

/**
 * [key]'s main sizes, before each is given its place: the same whichever way the view looks, so the last few are kept
 * and a turning frame, or the inspector asking again, works none out anew.
 */
private fun mainGroups(key: FaceKey, notation: Notation): List<MainSize> = MainGroupsKept.of(key, notation) { groupsOf(key, notation) }

/** The last [KEPT] faces' main sizes, by the face and how sizes are written. */
internal object MainGroupsKept {
    private class Kept(val face: Face, val notation: Notation, val groups: List<MainSize>)

    private const val KEPT = 8
    private val kept = arrayOfNulls<Kept>(KEPT)

    @Volatile
    private var next = 0

    /** How many times sizes were worked out, over the run: what asking costs, counted. */
    @Volatile
    var made = 0
        private set

    fun of(key: FaceKey, notation: Notation, make: () -> List<MainSize>): List<MainSize> {
        for (answer in kept) if (answer != null && answer.face === key.face && answer.notation == notation) return answer.groups
        made++
        return make().also { kept[next++ % KEPT] = Kept(key.face, notation, it) }
    }
}

private fun groupsOf(key: FaceKey, notation: Notation): List<MainSize> {
    val face = key.face
    val plane = face.surface as? Plane
    val lines = face.edges.filter { it.curve is Line }
    val ways = lines.map { (it.endVertex.position - it.startVertex.position).normalized() }
    val straight = lines.indices.groupBy { index ->
        val along = ways[index]
        ways.first { abs(abs(it dot along) - 1) <= PARALLEL }.let { if (it.x + it.y + it.z < 0) -it else it }.rounded()
    }.values.map { indices -> indices.map(lines::get) }.map { group ->
        val longest = group.maxOf(::chordOf)
        val options = group.filter { abs(chordOf(it) - longest) <= longest * SAME }.map { edge ->
            edge to Annotation.Span(
                edge.startVertex.position,
                edge.endVertex.position,
                plane?.let { outward(face, it, edge) } ?: face.normalAt(edge.midpoint),
                notation.length(longest),
                normal = face.normalAt(edge.midpoint).takeIf { plane != null },
            )
        }
        MainSize(longest, options)
    }
    // Arcs of one size about one axis are one size: a cylinder's two rims, a flat face's arcs of one circle.
    val round = face.edges.filter { it.curve is Circle }.groupBy { (it.curve as Circle).let { c -> axisKey(c) to c.radius } }
        .values.map { arcs ->
            val circle = arcs.first().curve as Circle
            val sweep = arcs.sumOf { if (it.isClosed) 2 * PI else it.end - it.start }
            // Sized by its radius, whole circle or arc, as everything round is (regression case 485).
            val rim = if (arcs.any {
                    it.isClosed
                }
            ) {
                circle.frame.origin + circle.frame.x * circle.radius
            } else {
                arcs.maxBy { it.end - it.start }.midpoint
            }
            val whole = circle.frame.z.takeIf { arcs.any { it.isClosed } }
            val size: Annotation = Annotation.Radius(circle.frame.origin, rim, "R ${notation.length(circle.radius)}", round = whole)
            MainSize(circle.radius * sweep, listOf(null to size))
        }
    return (straight + round + listOfNotNull(heightOf(face, straight.isEmpty(), notation))).sortedByDescending { it.counts }.take(MOST)
}

/**
 * How far along its axis a round face runs, between its lowest and highest rims, where no straight edge already gives
 * it ([unmeasured]): a cylinder's height, or a cone's, with no seam. Drawn from a rim's middle along the axis, set off
 * out of the face.
 */
private fun heightOf(face: Face, unmeasured: Boolean, notation: Notation): MainSize? {
    val axis = when (val surface = face.surface) {
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        else -> null
    }?.takeIf { unmeasured } ?: return null
    val rims = face.edges.filter { it.curve is Circle }.ifEmpty { return null }
    val level = { edge: Edge -> ((edge.curve as Circle).frame.origin - axis.origin) dot axis.z }
    val (low, high) = rims.minBy(level) to rims.maxBy(level)
    val height = level(high) - level(low)
    if (height <= Tolerance.DEFAULT.linear) return null
    val from = low.midpoint
    return MainSize(
        height,
        listOf(null to Annotation.Span(from, from + axis.z * height, face.normalAt(from), notation.length(height))),
    )
}

/**
 * Of [options], the place a size goes: the highest score, made of what its line would be drawn over, as [over] ranks
 * it, counting most; whether its edge is one of [shared], picked faces' common edges, next; then how far up the screen,
 * [up], it is set off.
 */
private fun best(options: List<Pair<Edge?, Annotation>>, over: (Vec3) -> Over, up: Vec3, shared: Set<Edge>): Annotation {
    // What a place is drawn over is a ray cast through the model: asked only of the places that could still beat the best.
    val sharing = { edge: Edge? -> if (edge != null && edge in shared) SHARED_WEIGHT else 0.0 }
    return checkNotNull(
        bestScored(options, { (edge, size) -> placeScore(size, { Over.AIR }, up) + sharing(edge) }) { (edge, size) ->
            placeScore(size, over, up) + sharing(edge)
        },
    ).second
}

/** What a size's place is worth for what its line is drawn over and how far up the screen it is set off. */
private fun placeScore(size: Annotation, over: (Vec3) -> Over, up: Vec3): Double {
    val span = size as? Annotation.Span
    val away = span?.away ?: return 0.0
    val beyond = (span.from + span.to) * HALF + away * (span.from.distanceTo(span.to) * BEYOND_SHARE)
    return over(beyond).rank * OVER_WEIGHT + (away dot up)
}

/** The way out of flat [face] across [edge], in its [plane]. */
private fun outward(face: Face, plane: Plane, edge: Edge): Vec3 {
    val across = ((edge.endVertex.position - edge.startVertex.position) cross plane.frame.z).normalized()
    val probe = edge.midpoint + across * (chordOf(edge) * PROBE)
    return if (Located.on(face, probe) == Containment.OUTSIDE) across else -across
}

/** [circle]'s axis as a key: its direction, the same either way along it, and where it passes the plane square to it through the origin. */
private fun axisKey(circle: Circle): Pair<Vec3, Vec3> {
    val z = circle.frame.z.let { if ((listOf(it.x, it.y, it.z).firstOrNull { part -> abs(part) > KEY } ?: 0.0) < 0) -it else it }
    val origin = circle.frame.origin
    return z.rounded() to (origin - z * (origin dot z)).rounded()
}

private fun chordOf(edge: Edge) = edge.startVertex.position.distanceTo(edge.endVertex.position)

// A direction or a point rounded so that the same one, worked out twice, is one key.
private fun Vec3.rounded() = Vec3(round(x), round(y), round(z))

private fun round(value: Double) = kotlin.math.round(value / KEY) * KEY

private const val HALF = 0.5

// A size on an edge picked faces share is worth this much more: enough to outweigh one step of what it is drawn over.
private const val SHARED_WEIGHT = 15.0

// Edges this near parallel run one way; lengths this near, as a share, are one length.
private const val PARALLEL = 1e-9
private const val SAME = 1e-9

// A face has at most this many main sizes.
private const val MOST = 2

// How far across an edge, as a share of its length, its outside is looked for; how finely keys are rounded.
private const val PROBE = 1e-3
private const val KEY = 1e-6

/** Whether [drawn], a point where [face] is drawn, is on it: on its surface, and within its bounds, where its solid stands. */
internal fun onFaceOf(face: FaceKey): (Vec3) -> Boolean = { drawn ->
    val point = face.standingAt(drawn)
    abs(face.face.surface.signedDistance(point)) <= ON_FACE && Located.on(face.face, point) != Containment.OUTSIDE
}

/**
 * The number of [driven] that [size], a size of something picked (a face, an edge, two vertices), measures, drawn where
 * [size] is with that number's words, to be edited there; null where no number drives it. The one matcher every pick
 * goes through: a span by its length and direction, a radius by its length (regression case 485).
 */
internal fun drivenAt(size: Annotation, driven: List<DrivenSize>): DrivenSize? {
    val number = when (size) {
        is Annotation.Span -> driven.firstOrNull { sameSize(it.annotation, size) }
        is Annotation.Radius -> driven.firstOrNull { sameRadius(it.annotation, size) }
        else -> null
    } ?: return null
    val at = when (size) {
        is Annotation.Span -> size.copy(text = number.annotation.text)
        is Annotation.Radius -> size.copy(text = number.annotation.text)
        else -> return null
    }
    return DrivenSize(number.label, number.expression, at, dimension = number.dimension, drive = number.drive, negated = number.negated)
}

/** Whether size [a] measures what span [b] does: as long, the same way. */
internal fun sameSize(a: Annotation, b: Annotation.Span): Boolean {
    val span = a as? Annotation.Span ?: return false
    val (one, other) = (span.to - span.from) to (b.to - b.from)
    return abs(one.length - other.length) <= SAME * maxOf(1.0, other.length) && (one.normalized() cross other.normalized()).length <= SAME
}

/** Whether size [a] is a radius as long as [b]: the same round thing's, drawn wherever along its axis. */
internal fun sameRadius(a: Annotation, b: Annotation.Radius): Boolean {
    val radius = a as? Annotation.Radius ?: return false
    val (one, other) = (radius.to - radius.centre).length to (b.to - b.centre).length
    return abs(one - other) <= SAME * maxOf(1.0, other)
}

/**
 * Sets the number [size] stands for, of extrusion [feature], or the literal of code volume [feature]'s script, to
 * [expression], as written: what the box holds is what the number is (owner, 2026-11-24). An expression that reads a
 * parameter follows it; a plain value typed over one that did is the feature's own, the parameter left as it is, and
 * the heads-up place says the number no longer follows it. Dragging the size's handle sets the parameter instead. Set
 * [on] a picked fillet a file made, it is the size of that one's run, not of the others its element holds.
 */
internal fun Session.setDrivenSize(feature: FeatureId, size: DrivenSize, expression: String, on: FaceKey? = null) {
    size.drive?.let { drive ->
        drivenSetting(drive, expression)?.let { setControl(feature, drive.control.id, it) }
        return
    }
    val blend = part.featureOrNull(feature)?.definition as? BlendFeature
    if (blend != null && blend.shape == BlendShape.CHAMFER) {
        val distances = ChamferDistances(blend, size.half, evaluation.parameters.inScope)
        val changes = if (size.label == SizeField.SECOND_DISTANCE.label) {
            listOf(distances.edit(SizeField.SECOND_DISTANCE, expression))
        } else {
            distances.firstChanges(expression, SizeField.SECOND_DISTANCE)
        }
        return dragTo(feature, changes)
    }
    val parameters = part.parameters.map { it.name }.toSet()
    val followed = parseMaths(size.expression).valueOrNull()?.readNames().orEmpty().filter { it in parameters }
    val plain = parseMaths(expression).valueOrNull()?.readNames()?.isEmpty() == true
    if (followed.isNotEmpty() && plain) view.announce("${size.label} no longer follows ${followed.joinToString(" and ")}")
    val run = on?.takeIf { size.half == null }?.let { evaluation.filletRunOf(it.face) }
    if (run != null) return dragTo(feature, listOf(Change(Target.Run(run), expression)))
    update(feature) {
        val target = size.half?.let { Target.Half(it) } ?: HandleName.ORIGIN.indexOf(size.label).takeIf { it >= 0 }?.let(Target::Origin)
            ?: Target.Size(SizeField.entries.first { field -> field.label == size.label })
        it.copy(definition = it.definition.withNumber(target, if (size.negated) negating(expression) else expression))
    }
}

/**
 * What a picked face's inspector edits: its own main sizes, a face's width and height, each with the number of its
 * feature that drives it, where one does; measured, where none does. Its area is not one of them.
 */
fun Session.faceSizeFields(face: FaceKey): List<Pair<Annotation, DrivenSize?>> {
    PanelWork.seen(FACE_SIZE_FIELDS)
    // The feature as the result the face is from was made from it: a drag's step is the document's at once, its face the
    // engine's when it comes, and their sizes are matched only as they were made together (report 566).
    val feature = seenMakerOf(face)?.let(resultOf(active).part::featureOrNull)
    // The view as it stands, not watched: which sizes a face has and what they read is the same whichever way it is
    // seen, so turning the view never works them out again for the inspector (BenchFrameProbe 2026-11-17).
    val camera = Snapshot.withoutReadObservation { view.camera }
    val driven = feature?.let {
        drivenSizes(
            it,
            evaluation.parameters.inScope,
            camera,
            onFaceOf(face),
            scene = view.shown,
            scope = evaluation.frameOf(it.element),
            motion = ownMotionOf(it.id)?.carry,
            plane = evaluation.planeReadBy(part, it.id),
            held = evaluation.heldBy(it.id),
        )
    }.orEmpty()
    // A curved face's sizes are those of its feature that lie on it: a cylinder's radius and height.
    val own = face.takeIf { it.isOn(Plane::class) }?.let { mainSizes(view.shown.asDrawn(it), { Over.AIR }, camera.up, Units.shown) }
        ?: return driven.map { it.annotation to it }
    // A blend's face: the blend's size, then the face's own sizes it does not stand for.
    if (feature?.definition is BlendFeature) {
        return driven.map { it.annotation to it } +
            own.filterNot { size -> driven.any { standsFor(it.annotation, size) } }.map { it to null }
    }
    return own.map { size -> size to (size as? Annotation.Span)?.let { span -> driven.firstOrNull { sameSize(it.annotation, span) } } }
}

/** What [PanelWork] counts for each time a face's inspector sizes are worked out. */
internal const val FACE_SIZE_FIELDS = "FaceSizeFields"

// How near a face's surface a point must be to be on it.
private const val ON_FACE = 1e-6
