package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.numbers.Notation
import kotlin.math.abs

/**
 * The links made by snapping an evaluation solves as it reaches what they hold, by the feature each holds, each number
 * written by [writes].
 */
class Solving(val links: Map<FeatureId, List<SnapLink>>, val writes: Notation) {
    /** These but those holding [features]. */
    fun without(features: Set<FeatureId>): Solving = if (features.isEmpty()) this else Solving(links - features, writes)

    companion object {
        val NONE = Solving(emptyMap(), Notation.DEFAULT)

        /** The links of [document] holding features of part [part] to places on it, written by [writes]. */
        fun of(document: Document, part: PartId, writes: Notation): Solving = Solving(
            document.snapLinks.filter { it.handle.part == part && it.to.part == part }
                .mapNotNull { link -> (link.handle.of as? HandleOwner.Feature)?.let { it.feature to link } }
                .groupBy({ it.first }, { it.second }),
            writes,
        )
    }
}

/**
 * What an evaluation's run solves of [solving]'s links, placed by [placements] with [parameters]: each feature
 * of the part's own scope a link holds, as it reaches it, and whether what they reached stayed where it was.
 */
internal class LinkSolver(
    private val solving: Solving,
    private val placements: Placements,
    private val parameters: Map<String, Quantity>,
) {
    /** Each feature a link held, as solved where the run reached it: what it was applied as. */
    val solved = LinkedHashMap<FeatureId, Feature>()

    /**
     * [feature] as the links holding it put it, among [bodies], the bodies of the part made so far. Only the part's own
     * scope is solved: an element's result is kept by what is within it, which a place outside it is not.
     */
    fun solvedAmong(feature: Feature, bodies: Map<BodyId, Body>): Feature {
        val links = solving.links[feature.id]?.takeIf { feature.element == null } ?: return feature
        return feature.solvedBy(links, bodies, placements.of(null), parameters, solving.writes)?.also { solved[feature.id] = it } ?: feature
    }

    /**
     * The features solved, as solved, where [bodies], the part as made, has every place their links reached where it was
     * when they were solved to it; where it has one elsewhere, as a later feature moving the face it is on does, the run
     * is [SolvedPlaceMoved].
     */
    fun heldAmong(bodies: Map<BodyId, Body>): Map<FeatureId, Feature> {
        val apart = solved.filterValues { feature ->
            feature.solvedBy(solving.links.getValue(feature.id), bodies, placements.of(null), parameters, solving.writes) != null
        }.keys
        if (apart.isNotEmpty()) throw SolvedPlaceMoved(apart)
        return solved.toMap()
    }
}

/** The places links held [features] to moved after they applied: the run is made again without solving them. */
internal class SolvedPlaceMoved(val features: Set<FeatureId>) : RuntimeException("a place a link was solved to moved after it")

/**
 * This feature with the numbers [links] hold brought to where their places are among [bodies], as the evaluation reaches
 * it, each written by [writes]: the same number, written the same way, as the window's drag of the handle to that place
 * writes. Null where none of them is one the model solves, or each already holds. A link the model does not solve yet,
 * and one whose place is not among [bodies], is left to the window, which follows it once the evaluation is shown.
 * [place] is where the feature's scope stands, [parameters] the values in scope.
 */
internal fun Feature.solvedBy(
    links: List<SnapLink>,
    bodies: Map<BodyId, Body>,
    place: Transform,
    parameters: Map<String, Quantity>,
    writes: Notation,
): Feature? = links.fold(this) { feature, link -> feature.distanceSolved(link, bodies, place, parameters, writes) ?: feature }
    .takeIf { it != this }

/**
 * This extrusion with its distance as [link] holds it: its end on the link's place, standing the link's offset off it,
 * as long as that leaves it a size. Only an extrusion of a rectangle or a circle that runs a distance written as a number,
 * standing where it is made in a scope that only shifts it, is solved so: its end's place is then its numbers' alone.
 */
private fun Feature.distanceSolved(
    link: SnapLink,
    bodies: Map<BodyId, Body>,
    place: Transform,
    parameters: Map<String, Quantity>,
    writes: Notation,
): Feature? {
    val extrude = heldExtrusion(link, place) ?: return null
    // A number the window's drag sets as written: a parameter or a formula it sets otherwise, or not at all.
    val distance = evaluateExpression(extrude.distance.trim(), emptyMap()).length() ?: return null
    val (point, off) = link.reached(bodies, parameters) ?: return null
    val middle = middleOf(extrude, place.translation, parameters) ?: return null
    val (normal, way) = frameOn(extrude.plane, middle).z to if (distance < 0.0) -1.0 else 1.0
    // Worked out step by step as the window's handle works it out, so the two write the very same number.
    val at = middle + normal * distance
    val reaching = abs(distance) + ((point - at) dot (normal * way)) + off
    val written = writes.length(distance + way * (reaching - abs(distance)))
    return copy(definition = extrude.copy(distance = written)).takeIf { reaching > 0.0 && written != extrude.distance }
}

/** This feature's definition where it is an extrusion running a distance [link] holds, standing as made in a scope [place] only shifts. */
private fun Feature.heldExtrusion(link: SnapLink, place: Transform): ExtrudeFeature? =
    (definition as? ExtrudeFeature)?.takeIf { link.holdsDistanceOf(this) && it.extent == Extent.Distance && place.onlyShifts }

private fun SnapLink.holdsDistanceOf(feature: Feature): Boolean =
    handle.of == HandleOwner.Feature(feature.id) && handle.names == listOf(HandleNames.DISTANCE) && handle.from.isEmpty() && !feature.moved

private val Transform.onlyShifts: Boolean get() = this == Transform.translation(translation)

/** Where this link's place is among [bodies], with how far it stands off it; null while any face it names is not among them. */
private fun SnapLink.reached(bodies: Map<BodyId, Body>, parameters: Map<String, Quantity>): Pair<Vec3, Double>? {
    if (to.faces.any { it.body !in bodies }) return null
    val off = if (offset.isBlank()) 0.0 else evaluateExpression(offset, parameters).length()
    return to.point(bodies)?.let { point -> off?.let { point to it } }
}

/** The middle of what [extrude]'s rectangle or circle sweeps, on its plane, its scope shifted by [shift]; null for another profile. */
private fun middleOf(extrude: ExtrudeFeature, shift: Vec3, parameters: Map<String, Quantity>): Vec3? {
    val (x, y, z) = extrude.origin.map { evaluateExpression(it, parameters).length() ?: return null }
    val origin = shift + Vec3(x, y, z)
    val frame = frameOn(extrude.plane, origin)
    return when (val profile = extrude.profile) {
        is ProfileDefinition.Rectangle -> {
            val width = evaluateExpression(profile.width, parameters).length() ?: return null
            val height = evaluateExpression(profile.height, parameters).length() ?: return null
            origin + frame.x * (width * HALF) + frame.y * (height * HALF)
        }
        is ProfileDefinition.Circle -> origin
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> null
    }
}

private fun Checked<Quantity>.length(): Double? = valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

private const val HALF = 0.5

/** This part with each feature [evaluation] solved a link of as it applied it; this very part where it solved none. */
fun Part.solvedAs(evaluation: Evaluation): Part =
    if (evaluation.solved.isEmpty()) this else copy(features = features.map { evaluation.solved[it.id] ?: it })

/**
 * What [attempt] evaluates, solving every link it can as it goes; where a place a link was solved to moved after the
 * link's feature applied, as a later feature changing the face it is on moves it, evaluated again leaving those links,
 * as well as [apart], to the window, which follows them to where their places end up.
 */
internal fun solved(attempt: (Set<FeatureId>) -> Evaluation, apart: Set<FeatureId> = emptySet()): Evaluation = try {
    attempt(apart)
} catch (moved: SolvedPlaceMoved) {
    solved(attempt, apart + moved.features)
}
