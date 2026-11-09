package dittocad.model.evaluation

import dittocad.code.Script
import dittocad.code.Span
import dittocad.code.units.Quantity
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId

/** Why a body is or is not a target of an operation. */
enum class TargetReason(val included: Boolean) {
    /** The operation's volume overlaps the body. */
    OVERLAPS(true),

    /** The body is listed as a target. */
    LISTED(true),

    /** The body is kept as a target by an explicit include, whatever the geometry. */
    FORCED_IN(true),

    /** An explicit exclude keeps the body out, whatever the geometry. */
    EXCLUDED(false),

    /** The operation lists its targets and this body is not among them. */
    NOT_LISTED(false),

    /** The body's bounds do not meet the operation's volume. */
    APART(false),

    /** A join's volume shares a face with the body without overlapping it, as a boss standing on a plate. */
    SHARES_FACE(true),

    /** The body meets the operation's volume without sharing any of it, or for a join, any face either. */
    TOUCHES_ONLY(false),
}

/** One body considered as a target, with the decision and the evidence for it. */
data class TargetDecision(val body: BodyId, val reason: TargetReason, val overlapVolume: Double? = null) {
    val included: Boolean get() = reason.included
}

/** Every body an operation considered when it applied, in body order. */
data class TargetResolution(val decisions: List<TargetDecision>) {
    val targets: List<BodyId> get() = decisions.filter { it.included }.map { it.body }
}

/**
 * A problem found while evaluating: what failed in [message], which feature or parameter, where in model space and on
 * which faces, where in a program's source, and what change would fix it where that is known.
 */
data class Problem(
    val message: String,
    val feature: FeatureId? = null,
    val parameter: String? = null,
    val at: List<Vec3> = emptyList(),
    val faces: List<FaceName> = emptyList(),
    val source: Span? = null,
    val remedy: String? = null,
)

/** What evaluating one feature did. */
sealed interface FeatureOutcome {
    data class Done(
        val created: List<BodyId> = emptyList(),
        val modified: List<BodyId> = emptyList(),
        val removed: List<BodyId> = emptyList(),
        val targets: TargetResolution? = null,
    ) : FeatureOutcome

    data class Failed(val problem: Problem) : FeatureOutcome

    data object Suppressed : FeatureOutcome
}

/** A change in an operation's targets between two evaluations, to show the user what an upstream edit did. */
data class TargetChange(val feature: FeatureId, val gained: List<BodyId>, val lost: List<BodyId>)

/** Parameter values: the document's own, and those programs declare, by the feature whose program declares them. */
data class ParameterValues(val document: Map<String, Quantity>, val declaredByCode: Map<FeatureId, Map<String, Quantity>>)

/** What is said of a size whose expression has no finite value. */
internal fun notFinite(what: String, expression: String) = "$what '$expression' has no finite value"

internal const val NOT_FINITE_REMEDY = "keep square roots to sizes that are not negative, and values to ones a number can hold"

/** Construction geometry as evaluated: unbounded, placed where its expressions put it. */
sealed interface DatumGeometry {
    /** A plane without bounds: its frame's origin lies on it, and the frame's z is its normal. */
    data class Plane(val frame: Frame) : DatumGeometry

    /** A line without bounds through [origin] along the unit [direction]. */
    data class Line(val origin: Vec3, val direction: Vec3) : DatumGeometry
}

/** The evaluated model. */
class Evaluation(
    /** Features in the order they applied: each element's before its parent's, each scope's from dependencies, effects and priority. */
    val order: List<FeatureId>,
    val bodies: Map<BodyId, Body>,
    val parameters: ParameterValues,
    val outcomes: Map<FeatureId, FeatureOutcome>,
    /** The volume each cutting, joining or intersecting feature acts with, kept as part of the feature. */
    val tools: Map<FeatureId, Body>,
    val problems: List<Problem>,
    /** Each element's own result: the bodies it ends with, before the features around it act on them. */
    val elementBodies: Map<ElementId, Map<BodyId, Body>> = emptyMap(),
    /** Each sketch as solved, by the feature it is, conflicts included so they can be shown. */
    val sketches: Map<FeatureId, SolvedSketch> = emptyMap(),
    /** What each code feature's script declared when it ran, with its controls. */
    val scripts: Map<FeatureId, Script> = emptyMap(),
    /**
     * Each feature's own result: the bodies it made or changed, as it left them, before the features after it acted on
     * them. With [tools], what an operation's edit context shows of it.
     */
    val featureBodies: Map<FeatureId, Map<BodyId, Body>> = emptyMap(),
    /** Each construction plane and line, without bounds, as its expressions place it. */
    val datums: Map<FeatureId, DatumGeometry> = emptyMap(),
) {
    fun targetsOf(feature: FeatureId): TargetResolution? = (outcomes[feature] as? FeatureOutcome.Done)?.targets

    fun targetChangesSince(previous: Evaluation): List<TargetChange> = outcomes.keys.sorted().mapNotNull { feature ->
        val now = targetsOf(feature)?.targets.orEmpty()
        val before = previous.targetsOf(feature)?.targets.orEmpty()
        if (now == before) null else TargetChange(feature, now - before.toSet(), before - now.toSet())
    }
}
