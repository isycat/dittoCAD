package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.code.units.Dimension
import dittocad.kernel.blend.BlendRoom
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.locatingFace
import dittocad.model.document.locationOf
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Locating
import kotlin.math.max
import kotlin.math.min

/**
 * How far a picked face can be pressed or pulled before a fillet or chamfer made after it, on one of its edges, no
 * longer holds: the drag stops there, the blend as it was made, and nothing is added to go further.
 *
 * Where two fillets meet across a flat face, how far the face goes is worked out from the geometry alone
 * ([BlendRoom]), nothing made, as the pointer comes onto the face's handle, and kept while the handle is held. Any other
 * stop the drag finds itself ([DragStop]): nothing is made for it before a step of the drag fails.
 */
internal class BlendStops(private val evaluations: () -> Evaluations) {
    /** What a stop is asked for: [face] as [document] has it, compared by the document's identity. */
    class Asked(val document: Document, val face: FaceName) {
        override fun equals(other: Any?) = other is Asked && other.document === document && other.face == face

        // Two documents are told apart by equals alone: what a document hashes to would mean hashing all of it.
        override fun hashCode() = face.hashCode()
    }

    /** The face a handle shown moves alone, [on] its body, by the extension or cut [moving] where one moves it. */
    class Moved(val face: FaceName, val on: BodyId?, val moving: Feature?)

    private val stops = mutableStateMapOf<Asked, ClosedFloatingPointRange<Double>>()

    private var asked: Asked? = null

    // The stop last given while no handle was held: the one a drag keeps.
    private var pressed: Pair<FaceName, ClosedFloatingPointRange<Double>?>? = null

    // The faces the handles shown move alone, by each handle's key, and the document they were shown for.
    private val shown = LinkedHashMap<String, Moved>()
    private var shownFor: Document? = null

    /**
     * The lengths its handle can be dragged to before two fillets after the face no longer fit, worked out from the
     * geometry by [finding]'s work, aside; null while worked out, and while not [wanted]. While [held], as it was when
     * the handle was pressed.
     */
    fun of(
        asked: Asked,
        held: Boolean,
        wanted: Boolean,
        finding: () -> (() -> ClosedFloatingPointRange<Double>)?,
    ): ClosedFloatingPointRange<Double>? {
        if (held) pressed?.takeIf { it.first == asked.face }?.let { return it.second }
        if ((wanted || held) && asked != this.asked) {
            stops.clear()
            this.asked = asked
            // Where nothing can stop the face, nothing is worked out aside.
            val work = finding()
            if (work == null) stops[asked] = UNSTOPPED else aside(work) { if (this.asked == asked) stops[asked] = it }
        }
        return stops[asked].also { if (!held) pressed = asked.face to it }
    }

    /** Keeps that the handle called [key], shown for [document], moves [moved]: what a drag of it reads its blends from. */
    fun shows(document: Document, key: String, moved: Moved) {
        if (document !== shownFor) shown.clear()
        shownFor = document
        shown[key] = moved
    }

    /** What the handle called [key] moves, as last shown. */
    fun moved(key: String): Moved? = shown[key]

    /** Runs [work] aside, [done] given what it found on the window's thread. */
    fun <T : Any> aside(work: () -> T, done: (T) -> Unit) = evaluations().runAside(work, done)
}

/** No end either way. */
internal val UNSTOPPED = Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY

/**
 * The stop a drag of a face's handle finds for itself: the face goes where the pointer takes it until a step fails
 * because a blend made after the face no longer holds. From then on it is held at the last step at which the blends
 * held, and the stop is sought aside between that step and the one that failed, to the micrometre, making only the
 * blends and what they are made from ([SizeSearch]); once found, the face goes up to it. Taken back past the last step
 * that held, the drag drops what it found and goes where it is taken again. Distances are from where the handle was
 * pressed, at [from].
 */
internal class DragStop(
    private val from: Double,
    private val blends: Set<FeatureId>,
    private val distanceIn: (Part) -> Double?,
    private val searching: () -> SizeSearch,
    private val stops: BlendStops,
) {
    // The last step at which the blends held, the nearest step past it at which one failed, and where they stop between.
    private var held = 0.0
    private var failed: Double? = null
    private var found: Double? = null
    private var search: SizeSearch? = null

    /** What one search found: the furthest distance at which the blends hold, where any. */
    private class Found(val at: Double?)

    /** How many searches it has begun, all told. */
    var searches = 0
        private set

    /**
     * The length the handle is to stand at, asked to go to [length], once what [session] last made of the part is taken
     * in: as made, not as shown, which keeps the last that built while a step fails.
     */
    fun kept(session: Session, length: Double): Double {
        saw(session.evaluated.made[session.active] ?: session.resultOf(session.active))
        val change = length - from
        val failing = failed
        val back = failing != null && (change - held) * (failing - held) < 0.0
        // Taken back past the last step that held: nothing stops it there.
        if (back) forget()
        val stop = found ?: held
        return when {
            failing == null || back -> length
            failing > held -> from + min(change, stop)
            else -> from + max(change, stop)
        }
    }

    /** Stops the search under way, if any: the drag is over. */
    fun drop() {
        search?.drop()
        search = null
    }

    private fun forget() {
        drop()
        failed = null
        found = null
    }

    private fun saw(result: Session.PartResult) {
        val at = distanceIn(result.part)
        val outcomes = result.evaluation.outcomes
        // A step that left a blend out, as a step of a drag may, says nothing of where it stops.
        if (at == null || blends.any { it !in outcomes }) return
        val fails = blends.any { outcomes[it] is FeatureOutcome.Failed }
        val failing = failed
        val nearer = failing == null || (at - held) * (failing - at) > 0.0
        if (nearer && !fails) held = at
        if (nearer && fails && at != held) sought(at)
    }

    /** Seeks where the blends stop between where they last held and [failing], where a step failed. */
    private fun sought(failing: Double) {
        forget()
        failed = failing
        val start = held
        val next = searching()
        search = next
        searches++
        stops.aside({ Found(next.between(start, failing)) }) { if (search === next) found = it.at ?: start }
    }
}

/**
 * The lengths [handle], the one that moves [face] alone, can be dragged to before two fillets made after its place, one
 * on each side of a flat face beside it, no longer fit across it ([BlendRoom]); without end where none such stop it.
 * Null while worked out. What it reads, the blends and [before], the face's body as the move finds it, is read once for
 * each document, when the stop is first wanted. Kept too, for a drag of [handle], is the face it moves ([dragStopOf]).
 */
internal fun Session.blendStop(
    face: FaceName,
    on: BodyId?,
    moving: Feature?,
    handle: Handle,
    before: () -> Body?,
): ClosedFloatingPointRange<Double>? {
    val held = view.dragging != null
    if (!held) view.blendStops.shows(document, handle.key, BlendStops.Moved(face, on, moving))
    return view.blendStops.of(BlendStops.Asked(document, face), held, wanted = held || view.overHandle != null) {
        roomFinding(face, on, moving, handle, before)
    }
}

/**
 * The stop a drag of [pressed], as it was pressed, finds as it goes ([DragStop]): null where it moves no face alone, or
 * no blend after the face's place rounds one of its edges. Read as the drag begins, from the document as it was pressed:
 * the features of the part once, and nothing made.
 */
internal fun Session.dragStopOf(pressed: Handle): DragStop? {
    val moved = view.blendStops.moved(pressed.key) ?: return null
    val reference = FaceReference(moved.face.value)
    val holder = moved.moving ?: locationHolder(reference, moved.on) ?: return null
    val blends = blendsAfter(reference, holder)
    val carried = if (blends.isEmpty()) null else carriedOf(holder, moved.moving, reference, moved.on, pressed)
    if (carried == null) return null
    val order = evaluation.order
    val upTo = order.subList(0, blends.maxOf { order.indexOf(it.id) } + 1).toSet()
    val holding = blends.mapTo(LinkedHashSet()) { it.id }
    val start = document
    val files = evaluator.takeIf { !evaluating }
    val search = { SizeSearch(start, active, holder.id, LENGTH_STEP, 1, upTo, files, carried.made, holding) }
    return DragStop(pressed.length, holding, carried.distanceIn, search, view.blendStops)
}

/** What finds the stop of [face] from the geometry: null where no two fillets after its place round its edges. */
private fun Session.roomFinding(
    face: FaceName,
    on: BodyId?,
    moving: Feature?,
    handle: Handle,
    before: () -> Body?,
): (() -> ClosedFloatingPointRange<Double>)? {
    val reference = FaceReference(face.value)
    val holder = moving ?: locationHolder(reference, on) ?: return null
    val values = evaluation.parameters.inScope
    val rounded = blendsAfter(reference, holder).flatMap { feature ->
        val blend = feature.definition as BlendFeature
        val radius = quantityOf(blend.size, values, Dimension.LENGTH)?.value?.takeIf { blend.shape == BlendShape.FILLET && it > 0.0 }
        radius?.let { size -> blend.edges.map { BlendRoom.Rounded(FaceName(it.first.value), FaceName(it.second.value), size) } }.orEmpty()
    }
    val body = if (rounded.size < 2) null else before()
    // Kept as lengths of the handle as it stands now, so a drag, which moves the handle, keeps where it stops.
    return body?.let {
        { BlendRoom.of(it, face, rounded).let { room -> (handle.length + room.start)..(handle.length + room.endInclusive) } }
    }
}

/** The blends made after [holder], the feature that holds the face called [reference] where it is, that round one of its edges and hold now. */
private fun Session.blendsAfter(reference: FaceReference, holder: Feature): List<Feature> {
    val order = evaluation.order
    val from = order.indexOf(holder.id)
    return part.features.filter { feature ->
        val blend = feature.definition as? BlendFeature
        from >= 0 && blend != null && blend.edges.any { reference == it.first || reference == it.second } &&
            order.indexOf(feature.id) > from && evaluation.outcomes[feature.id] !is FeatureOutcome.Failed
    }
}

/**
 * How a drag moves its face a distance from where it was pressed: [made] makes the document with the face moved that
 * distance, as dragging the handle there sets it, and [distanceIn] reads how far a part has it moved.
 */
private class FaceCarried(val made: (Document, Double) -> Document, val distanceIn: (Part) -> Double?)

/**
 * How [handle] moves its face: by the distance of the extension or cut [moving], or by the face's own place, held by
 * [holder], carried along the handle.
 */
private fun Session.carriedOf(holder: Feature, moving: Feature?, reference: FaceReference, on: BodyId?, handle: Handle): FaceCarried? {
    val pressing = moving?.definition as? FaceMoveFeature
    return when {
        moving != null && pressing != null -> pressedBy(moving, pressing)
        holder.definition is FaceMoveFeature -> null
        else -> placedBy(holder, reference, on, handle)
    }
}

/** The distance of the extension or cut [moving], of definition [pressing], longer by each distance. */
private fun Session.pressedBy(moving: Feature, pressing: FaceMoveFeature): FaceCarried? {
    val values = evaluation.parameters.inScope
    val written = lengthOf(pressing.distance, values) ?: return null
    val made = { document: Document, by: Double ->
        document.updatingPart(active) { part ->
            part.updating(moving.id) { it.copy(definition = pressing.copy(distance = startingSize(written + by))) }
        }
    }
    val distanceIn = { part: Part ->
        (part.featureOrNull(moving.id)?.definition as? FaceMoveFeature)?.let { lengthOf(it.distance, values) }?.minus(written)
    }
    return FaceCarried(made, distanceIn)
}

/** The face called [reference] placed, as [holder] holds it, as far along [handle] as each distance. */
private fun Session.placedBy(holder: Feature, reference: FaceReference, on: BodyId?, handle: Handle): FaceCarried? {
    val values = evaluation.parameters.inScope
    // A face at its maker's own place holds no location: it stands nothing from there.
    val placeIn = { part: Part ->
        locationHolder(reference, on, part)?.locationOf(reference)?.let { Locating.vectorOf(it.location, Dimension.LENGTH, values) }
            ?: Vec3.ZERO
    }
    // A place carried along the handle changes as the distance does, in step: found at two distances, it is found at any.
    val free = handle.copying(reach = null)
    val placed = listOf(0.0, 1.0).mapNotNull { by ->
        free.drag(handle.length + by)?.let { dragged(document, null, it).partsById[active] }?.let(placeIn)
    }
    val per = if (placed.size == 2) placed[1] - placed[0] else Vec3.ZERO
    val along = per dot per
    if (along == 0.0) return null
    val at = placed[0]
    val made = { document: Document, by: Double ->
        val location = at + per * by
        document.updatingPart(active) { part ->
            part.locatingFace(
                FaceLocation(reference, listOf(location.x, location.y, location.z).map(::startingSize), on),
                holder.element,
                ::mayChange,
            )
        }
    }
    return FaceCarried(made) { part -> ((placeIn(part) - at) dot per) / along }
}
