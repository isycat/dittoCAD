package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BlendFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeChain
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.UNSCALED
import dittocad.model.document.UNTURNED
import dittocad.model.document.standsIn
import kotlin.math.abs

/**
 * What a part read from an older file holds, made as it was once it has been evaluated as [evaluation]: what only the
 * volumes it made can tell. Each change leaves the part made as the file made it.
 */
object Upgrades {
    /** [part], written by format version [from], with each of its turns about lines and loops picked written as now. */
    fun of(part: Part, evaluation: Evaluation, from: Int): Part {
        val turned = if (from < LINES_IN_ELEMENTS) Lines(part, evaluation).upgraded() else part
        val looped = if (from < CHAINS) Loops(turned, evaluation).upgraded() else turned
        val named = if (from < TANGENTS_NAMED) TangentsNamed(looped, evaluation).upgraded() else looped
        val composed = if (from < AFTER_COMPOSITES) afterComposites(named, evaluation) else named
        return if (from < FROZEN_IN_ELEMENTS) frozenInElements(composed, evaluation) else composed
    }

    /**
     * [part], written by format version [from], with each face constrained to another made a link as now, and the
     * links that keep them ([ConstraintsLinked]).
     */
    fun linkingConstraints(part: Part, evaluation: Evaluation, from: Int): Pair<Part, List<SnapLink>> =
        if (from < CONSTRAINTS_LINKED) ConstraintsLinked(part, evaluation, from).linked() else part to emptyList()

    /**
     * [part], written by format version [from], with each construction plane, line or point that found its own place
     * written as a plain one standing where [evaluation] placed it, held there by the link parts that find that place
     * ([ties]), and those links: the model building as it did.
     */
    fun tyingConstruction(part: Part, evaluation: Evaluation, from: Int): Pair<Part, List<SnapLink>> =
        if (from < CONSTRUCTION_TIED) constructionTied(part, evaluation) else part to emptyList()

    /**
     * Whether a part written by format version [from] has its file's blends to make Fillets and Chamfers
     * ([withBlendsAsFeatures]): before 135 its fillets, before 136 its chamfers too.
     */
    fun findsBlends(from: Int): Boolean = from < BLENDS_AS_FEATURES

    // Before 128 a feature acting on a composite's joined solid could be made inside the composite; before 126 a face
    // constrained to another was an element; before 121 a turn's line in numbers was read in the
    // part's coordinates; before 119 a loop picked was kept as edges.
    private const val CONSTRAINTS_LINKED = 126
    private const val AFTER_COMPOSITES = 128
    private const val LINES_IN_ELEMENTS = 121
    private const val CHAINS = 119
    private const val TANGENTS_NAMED = 134
    private const val BLENDS_AS_FEATURES = 136

    // Before 137 a plane or line frozen in numbers was read in the part's coordinates.
    private const val FROZEN_IN_ELEMENTS = 137

    // Before 140 a plane on a face, a line on an axis, a point between places or at a centroid and a line or plane
    // through places each found its own place.
    private const val CONSTRUCTION_TIED = 140
}

/**
 * [part] with each construction feature that finds its own place, where links can find it ([ties]), a plain plane, line
 * or point standing where [evaluation] placed it, in the coordinates of the element it stands in; and the links.
 */
private fun constructionTied(part: Part, evaluation: Evaluation): Pair<Part, List<SnapLink>> {
    val tied = part.features.mapNotNull { feature ->
        val definition = feature.definition as? ConstructionFeature ?: return@mapNotNull null
        val geometry = evaluation.datums[feature.id] ?: return@mapNotNull null
        val ties = definition.datum.ties(part.id, geometry, evaluation.bodies) ?: return@mapNotNull null
        val standing = plainStanding(geometry, evaluation.frames[part.standsIn(feature)] ?: Transform.IDENTITY)
        val plain = feature.copy(
            definition = definition.copy(datum = standing.datum),
            location = standing.location,
            rotation = standing.rotation,
        )
        plain to ties.map { SnapLink(SnappedHandle(part.id, HandleOwner.Feature(feature.id), it.names), it.to, it.offset) }
    }
    if (tied.isEmpty()) return part to emptyList()
    val byId = tied.associate { it.first.id to it.first }
    return part.copy(features = part.features.map { byId[it.id] ?: it }) to tied.flatMap { it.second }
}

/**
 * [part] with every plane and line frozen in numbers, written where the part's coordinates were, written in the
 * coordinates of the element it stands in, as [evaluation] places that element: each stays where it was.
 */
private fun frozenInElements(part: Part, evaluation: Evaluation): Part = part.copy(
    features = part.features.map { feature ->
        val place = evaluation.frames[part.standsIn(feature)] ?: Transform.IDENTITY
        if (place == Transform.IDENTITY) feature else feature.copy(definition = feature.definition.frozenCarried(place.inverse()))
    },
)

/**
 * Blends saved with the switch that took every edge their own run on into smoothly (format 134 ended it, owner
 * 2026-11-20): each written with those edges named ([TangentEdges]), so it blends the edges it blended.
 */
private class TangentsNamed(private val part: Part, private val evaluation: Evaluation) {
    fun upgraded(): Part = part.copy(
        features = part.features.map { feature ->
            val blend = (feature.definition as? BlendFeature)?.takeIf { it.tangentFromOldFile }
            val named = blend?.let {
                it.copy(edges = it.edges + TangentEdges.of(part, evaluation, feature, it), tangentFromOldFile = false)
            }
            named?.let { feature.copy(definition = it) } ?: feature
        },
    )
}

/**
 * Turns about lines in numbers written before they were read in their element's own coordinates (report 653). Each was
 * written where the part's coordinates were, and turns its face about a line that lies in the face's plane before the
 * turn: read as it is read now it does where its element stood at the origin when it was turned, and is kept; else, read
 * as the part's, it is written in the element's coordinates, so it turns about the line it was turned about.
 */
private class Lines(private val part: Part, private val evaluation: Evaluation) {
    private val values = evaluation.parameters.inScope

    fun upgraded(): Part = part.copy(
        features = part.features.map { feature ->
            if (feature.suppressed) return@map feature
            val folded = feature.faceRotations.takeIf { turns -> turns.any { it.about is RotationAxis.Fixed } }
            val apart = (feature.definition as? FaceMoveFeature)?.takeIf { move -> move.rotations.any { it.about is RotationAxis.Fixed } }
            when {
                folded != null -> feature.copy(faceRotations = folded(feature, folded))
                apart != null -> feature.copy(definition = apart.copy(rotations = folded(feature, apart.rotations)))
                else -> feature
            }
        },
    )

    /** [turns], made in order by [feature], each about the line it was turned about, read as lines are now. */
    private fun folded(feature: Feature, turns: List<FaceRotation>): List<FaceRotation> {
        val place = evaluation.frames[part.standsIn(feature)] ?: Transform.IDENTITY
        if (place == Transform.IDENTITY) return turns
        val motion = motionOf(feature, place) ?: return turns
        // Each face as the evaluation left it, carried back to where its turns were made, then taken back turn by turn.
        val planes = turns.map { it.face }.distinct().associateWith { face -> planeOf(feature, face)?.carried(motion.inverse()) }
            .toMutableMap()
        return turns.asReversed().map { turn ->
            val about = turn.about as? RotationAxis.Fixed ?: return@map turn
            val after = planes[turn.face] ?: return@map turn
            val angle = evaluateExpression(turn.angle, values).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value
                ?: return@map turn
            val stored = Line(about.origin.vector(), about.direction.vector())
            val read = stored.carried(place)
            val before = after.carried(Transform.rotation(read.direction, -angle, read.origin))
            planes[turn.face] = before
            when {
                before.holds(read) -> turn
                before.holds(stored) -> stored.carried(place.inverse()).let { written ->
                    turn.copy(about = RotationAxis.Fixed(written.origin.list(), written.direction.list()))
                }
                else -> turn
            }
        }.asReversed()
    }

    /** How [feature]'s own location and rotation carry what it makes from where its scope, [place], stands; null where grown or reflected. */
    private fun motionOf(feature: Feature, place: Transform): Transform? {
        if (feature.scale.trim() != UNSCALED || feature.mirroredIn != null) return null
        if (feature.location == AT_ORIGIN && feature.rotation == UNTURNED) return Transform.IDENTITY
        return place after Locating.transformOf(feature, values) after place.inverse()
    }

    /** The plane [face] lies in as [feature] left it: null where it is not there, or not flat. */
    private fun planeOf(feature: Feature, face: FaceReference): Flat? {
        val name = FaceName(face.value)
        val found = evaluation.featureBodies[feature.id].orEmpty().values.firstNotNullOfOrNull { body -> body.named(name) }
        return (found?.surface as? Plane)?.frame?.let { Flat(it.origin, it.z.normalized()) }
    }
}

/** A plane through [at], facing [normal]. */
private data class Flat(val at: Vec3, val normal: Vec3) {
    fun carried(by: Transform) = Flat(by.point(at), by.direction(normal).normalized())

    /** Whether [line] lies in it. */
    fun holds(line: Line): Boolean = abs(normal dot (line.origin - at)) <= ON && abs(normal dot line.direction.normalized()) <= ON
}

private fun Line.carried(by: Transform) = Line(by.point(origin), by.direction(direction))

/**
 * Fillets and chamfers of edges saved before chains were kept (report 642): one whose edges were, when it was picked,
 * one whole chain is that chain. What it was picked on is the body before it less what features made after it made:
 * feature ids are handed out in the order features are made, so an edge with a face of a later feature was not there.
 */
private class Loops(private val part: Part, private val evaluation: Evaluation) {
    fun upgraded(): Part = part.copy(
        features = part.features.map { feature ->
            val blend = feature.definition as? BlendFeature
            val chain = blend?.takeIf { !feature.suppressed && it.chains.isEmpty() && it.edges.size >= 2 }?.let { chainOf(feature, it) }
            if (chain == null) feature else feature.copy(definition = blend.copy(edges = emptyList(), chains = listOf(chain)))
        },
    )

    private fun chainOf(feature: Feature, blend: BlendFeature): EdgeChain? {
        val number = numberOf(feature.id.value) ?: return null
        val body = before(feature) ?: return null
        val frozen = blend.edges.flatMap { Blends.edgesBetween(body, FaceName(it.first.value), FaceName(it.second.value)) }.toSet()
        val seed = blend.edges.first().let { Blends.edgesBetween(body, FaceName(it.first.value), FaceName(it.second.value)) }
            .firstOrNull() ?: return null
        val made = { edge: Edge -> body.faces.filter { edge in it.edges }.none { face -> madeAfter(face, number) } }
        return body.faces.filter { seed in it.edges }.firstNotNullOfOrNull { along ->
            val walked = EdgeChains.chainOf(body.faces, seed, along).filter(made).toSet()
            along.takeIf { frozen.size >= 2 && walked == frozen }
        }?.let { along -> EdgeChain(blend.edges, FaceReference(along.name.value)) }
    }

    /** The body [feature] blends as the features before it left it: null where it blends none, or more than one. */
    private fun before(feature: Feature): Body? {
        val id = evaluation.featureBodies[feature.id]?.keys?.singleOrNull() ?: return null
        val at = evaluation.order.indexOf(feature.id).takeIf { it > 0 } ?: return null
        return evaluation.order.subList(0, at).asReversed().firstNotNullOfOrNull { evaluation.featureBodies[it]?.get(id) }
    }

    /** Whether a feature made after the one numbered [number] made [face], or split it. */
    private fun madeAfter(face: Face, number: Int): Boolean = (listOf(face.name) + face.origins).any { name ->
        featuresIn(FaceReference(name.value)).any { maker -> (numberOf(maker.value) ?: 0) > number }
    }

    // The number of a feature's id, F12's 12.
    private fun numberOf(id: String): Int? = id.removePrefix("F").toIntOrNull()
}

private fun Body.named(name: FaceName): Face? = faces.firstOrNull { face -> face.name == name || name in face.origins }

private fun List<Double>.vector() = Vec3(this[0], this[1], this[2])

private fun Vec3.list() = listOf(x, y, z)

// How far a line may lie off a plane, in millimetres, and still be in it.
private const val ON = 1e-6

/**
 * [part] with each feature that failed inside a composite element because it acts on the solid the composite's Combine
 * children join only once the composite is made, as a fillet of an edge where its pieces meet, made after the composite
 * instead, where that solid is and the feature applies ([levelFor]). Only kinds placed by the faces and edges they name,
 * with no place of their own, are moved, so each stays exactly what it was.
 */
private fun afterComposites(part: Part, evaluation: Evaluation): Part {
    if (evaluation.joins.isEmpty()) return part
    val moved = part.features.mapNotNull { feature ->
        val element = feature.element
        val placedByFaces = feature.definition is BlendFeature || feature.definition is ShellFeature ||
            feature.definition is DraftFeature || feature.definition is FaceMoveFeature
        val failed = !feature.suppressed && evaluation.outcomes[feature.id] is FeatureOutcome.Failed
        if (element == null || !placedByFaces || !failed) return@mapNotNull null
        val level = part.levelFor(feature.definition, element, evaluation, feature.id)
        val outward = level == null || level in part.ancestors(element)
        val left = (listOf(element) + part.ancestors(element)).takeWhile { it != level }
        (feature.id to level).takeIf { outward && left.any { evaluation.joins[it] != null } }
    }.toMap()
    return if (moved.isEmpty()) {
        part
    } else {
        part.copy(
            features = part.features.map {
                if (it.id in
                    moved
                ) {
                    it.copy(element = moved[it.id])
                } else {
                    it
                }
            },
        )
    }
}
