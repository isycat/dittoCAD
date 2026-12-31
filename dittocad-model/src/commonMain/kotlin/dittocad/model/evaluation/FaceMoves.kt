package dittocad.model.evaluation

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.withCause
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.featuresMoving
import kotlin.math.abs

/**
 * [face] moved by [distance], as a feature added to [element], or to the part when that is null: an extension where it
 * moves out, a cut where it moves in, named so. The face alone moves, a piece a later feature split as much as a whole
 * face, and only on [body] where that is named, as for a face whose name a split left on several pieces. Returns the
 * part and the new feature's id. [others] move with it, each along its own normal.
 */
fun Part.pressingOrPulling(
    face: FaceName,
    distance: String,
    element: ElementId? = null,
    body: BodyId? = null,
    others: List<FaceName> = emptyList(),
): Pair<Part, FeatureId> {
    val definition = FaceMoveFeature(FaceReference(face.value), distance, body, others.map { FaceReference(it.value) })
    return adding(definition.word, definition, element = element)
}

/**
 * The body [on] as it stands just before the face move [moving] of [part] applies, or, where that is null, just before
 * a new face move of [face] would: what the features ordered before it left, from this evaluation's own results, so
 * those after it, a blend round its edges, a draft, a shell, follow the move rather than limit it (report 311). A new
 * face move takes its place by the part's order as dependencies, priorities and effects give it, the faces sketches lie
 * on aside, made at [level]: where the new face move goes, which for a face of a composite's one solid is after the
 * composite, never among the pieces it joins. Null where nothing before it left the body. Its solid where it stands, as
 * the move itself is worked: how far a face goes no rigid motion changes, so nothing is laid out.
 */
fun Evaluation.bodyBeforeFaceMove(
    part: Part,
    face: FaceName,
    on: BodyId,
    moving: FeatureId?,
    level: ElementId? = part.featureOrNull(makerOf(face))?.element,
): Body? = beforeFaceMove(part, face, on, moving, level).body

/**
 * What [bodyBeforeFaceMove] finds, with what it found it by: the features [before] the move and the [last] of them to
 * leave the body. Kept, it answers the same question of a later evaluation of the part in the same order without
 * going through the part again ([beforeFaceMove]): [carried] says it did.
 */
class BeforeFaceMove internal constructor(
    internal val evaluation: Evaluation,
    internal val derived: Boolean,
    internal val before: Set<FeatureId>,
    internal val last: FeatureId?,
    val body: Body?,
    val carried: Boolean,
) {
    /** Whether this is what [evaluation] itself was asked. */
    fun isOf(evaluation: Evaluation): Boolean = this.evaluation === evaluation
}

/**
 * [bodyBeforeFaceMove], the same question asked of an earlier evaluation of the part [kept]: where every scope went
 * in the very order it did then ([Evaluation.orders]) and no feature since came to leave [on] or ceased to, the same
 * features come before the move and the same one of them left the body last, so only that feature's body is read
 * anew. The features changed since are gone through, never the part: each step of a size's drag costs what it changes.
 */
fun Evaluation.beforeFaceMove(
    part: Part,
    face: FaceName,
    on: BodyId,
    moving: FeatureId?,
    level: ElementId?,
    kept: BeforeFaceMove? = null,
): BeforeFaceMove {
    val carried = kept?.takeIf { it.standsFor(this, on) }
    val before = carried?.before ?: beforeMove(part, face, on, moving, level)
    val last = if (carried != null) carried.last else order.asReversed().firstOrNull { leaves(it, on) && it in before }
    val body = last?.let { joinedBefore(part, on, it, before) ?: featureBodies[it]?.get(on)?.solid }
    return BeforeFaceMove(this, on in derived, before, last, body, carried != null)
}

private fun Evaluation.leaves(feature: FeatureId, on: BodyId): Boolean = featureBodies[feature]?.containsKey(on) == true

// The features ordered before [moving], or before where a new move of [face] made at [level] would go.
private fun Evaluation.beforeMove(part: Part, face: FaceName, on: BodyId, moving: FeatureId?, level: ElementId?): Set<FeatureId> {
    if (moving != null) return order.takeWhile { it != moving }.toSet()
    val (with, id) = part.pressingOrPulling(face, "0 mm", level, on.takeIf { it in derived })
    val steps = with.orderOf(level, this).steps
    return steps.takeWhile { it != OrderStep.Apply(id) }.flatMap { step ->
        when (step) {
            is OrderStep.Apply -> listOf(step.feature)
            is OrderStep.Include -> part.within(step.element).let { inside ->
                part.features.filter { it.element in inside }.map { it.id }
            }
        }
    }.toSet()
}

// Whether what this found stands for [now]: every scope in the very order it went in, each step in its place both
// times, [on] derived or not as it was, and the same features leaving [on].
private fun BeforeFaceMove.standsFor(now: Evaluation, on: BodyId): Boolean =
    evaluation === now || (inOrderOf(now, on) && sameLeave(now, on))

private fun BeforeFaceMove.inOrderOf(now: Evaluation, on: BodyId): Boolean =
    evaluation.inOrder && now.inOrder && (on in now.derived) == derived &&
        now.orders.isNotEmpty() && now.orders.size == evaluation.orders.size &&
        now.orders.all { (scope, order) -> evaluation.orders[scope] === order }

private fun BeforeFaceMove.sameLeave(now: Evaluation, on: BodyId): Boolean {
    var otherwise = 0
    now.featureBodies.eachChangedSince(evaluation.featureBodies) { before, after ->
        if ((before?.containsKey(on) == true) != (after?.containsKey(on) == true)) otherwise++
    }
    return otherwise == 0
}

/**
 * The one solid a composite's Combine children made [on] into, where the move comes after that composite whole and
 * [last], the last feature before the move to leave [on], is one of its pieces: a feature's own body there is only its
 * piece, before the pieces were joined, and a face of the one solid moves on the one solid.
 */
private fun Evaluation.joinedBefore(part: Part, on: BodyId, last: FeatureId, before: Set<FeatureId>): Body? {
    val composite = joins.entries.firstOrNull { on in it.value.keys }?.key ?: return null
    val inside = part.within(composite)
    val pieces = part.features.filter { it.element in inside }
    if (part.featureOrNull(last)?.element !in inside || pieces.any { it.id !in before }) return null
    return elementBodies[composite]?.get(on)?.solid
}

/** Whether this face move cuts, the face pushed in: its distance is written negative. */
val FaceMoveFeature.cuts: Boolean get() = distance.trimStart().startsWith("-")

/** What this face move is, in a word: an extension, or a cut. */
val FaceMoveFeature.word: String get() = if (cuts) CUT else EXTENSION

/** How far this face move takes its face, out or in, written as a length never negative. */
val FaceMoveFeature.length: String get() {
    val written = distance.trim()
    if (!written.startsWith("-")) return written
    val rest = written.drop(1).trim()
    return if (rest.startsWith("(") && rest.endsWith(")") && closesAtEnd(rest)) rest.substring(1, rest.length - 1).trim() else rest
}

/** This face move made a cut when [cut], else an extension, taking its face [length] out or in. */
fun FaceMoveFeature.moving(cut: Boolean, length: String): FaceMoveFeature = copy(
    distance = when {
        !cut -> length
        PLAIN.matches(length.trim()) -> "-${length.trim()}"
        else -> "-($length)"
    },
)

/**
 * [feature], a face move, made [definition]: renamed for what it now is where it still has the name it was given for
 * what it was, as an extension dragged back past where its face began becomes a cut.
 */
fun renamedFor(feature: Feature, definition: FaceMoveFeature): Feature {
    val was = feature.definition as? FaceMoveFeature
    val name = if (was != null && feature.name == was.word) definition.word else feature.name
    return feature.copy(name = name, definition = definition)
}

/** [this] feature made [definition]: a face move named anew for what it now is, an extension or a cut. */
fun Feature.made(definition: FeatureDefinition): Feature =
    if (definition is FaceMoveFeature) renamedFor(this, definition) else copy(definition = definition)

/** Whether the bracket that opens [written] closes at its end, so the whole is one bracketed expression. */
private fun closesAtEnd(written: String): Boolean {
    var depth = 0
    written.forEachIndexed { index, char ->
        if (char == '(') depth++
        if (char == ')') depth--
        if (depth == 0 && index < written.lastIndex) return false
    }
    return true
}

/**
 * The face move that moves [face], on [body] where it names one: the face keeps its name as it moves, so dragging it
 * again changes that face move's distance rather than adding another; null for a face none moves. Only one that [may] be
 * changed counts.
 */
fun Part.faceMoving(face: FaceName, body: BodyId? = null, may: (Feature) -> Boolean = { true }): FeatureId? {
    val moving = featuresMoving(FaceReference(face.value))
    return moving.lastOrNull { feature ->
        (feature.definition as? FaceMoveFeature)?.let { it.face.value == face.value && it.body == body && may(feature) } == true
    }?.id
}

private const val EXTENSION = "extension"
private const val CUT = "cut"

// A length written as a number and its unit alone, negated as it stands.
private val PLAIN = Regex("""[0-9.]+\s*[a-zA-Z]*""")

/**
 * The bodies among [bodies] with the face [definition] names moved [distance] along its normal, the faces round it
 * stretching or shrinking to meet it: nothing added and nothing cut, every face keeping its name. A distance of nothing
 * leaves them as they are, as a drag starts; a face not there, or one that cannot move so far, is [refuse]d, saying why.
 */
internal fun Part.movedFaces(
    definition: FaceMoveFeature,
    distance: Double,
    bodies: Map<BodyId, Body>,
    tolerance: Tolerance,
    preview: PreviewRun.Step? = null,
    refuse: (Problem) -> Nothing,
): Map<BodyId, Body> {
    val names = definition.faces.map { FaceName(it.value) }
    val moving = bodies.filterKeys { definition.body == null || it == definition.body }.mapValues { (_, body) ->
        body.facesAnsweringAny(names)
    }.filterValues { it.isNotEmpty() }
    val found = moving.values.flatten().flatMap { listOf(it.name) + it.origins }.toSet()
    names.firstOrNull { it !in found }?.let { missing ->
        refuse(
            Problem(
                "the face it moves${FaceLetters.gone(this, missing.value)} is not there",
                remedy = "extend or cut a face the part has, or restore the element that made this one",
            ),
        )
    }
    if (abs(distance) <= tolerance.linear) return moving.mapValues { (id, _) -> bodies.getValue(id) }
    return moving.mapValues { (id, faces) ->
        faces.fold(bodies.getValue(id)) { body, face ->
            val moved = preview?.move(body, face.name, distance) ?: Shells.moveFace(body, face.name, distance, tolerance)
            when (moved) {
                is Outcome.Done -> moved.value
                // As far as the faces round it allow: past that, the face named, and why the kernel stopped.
                is Outcome.Failed -> refuse(
                    Problem(
                        withCause(
                            // As the inspector says it: cut by the size shown, or extended by it, never by a signed distance.
                            "${face.name.value} cannot be ${asTyped(definition.distance)}",
                            "${moved.failure.said}",
                        ),
                        at = moved.failure.at,
                        faces = listOf(face.name),
                        remedy = "extend or cut it less far",
                    ),
                )
            }
        }
    }
}

/** A face's move by [distance] as the inspector shows it: "cut 70 mm" for one in, "extended 70 mm" for one out. */
private fun asTyped(distance: String): String {
    val typed = distance.trim()
    return if (typed.startsWith('-')) "cut ${typed.drop(1).trim()}" else "extended $typed"
}
