package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** What faces deleted from a solid are called where they are listed. */
private const val DELETED_FACES = "deleted faces"

/**
 * Delete on picked [faces]: on a solid read from a file, the faces go and the gap is healed. Where
 * what made a face reads what it stands for, the edge a blend's face rounds or a face
 * itself, the feature stops reading that alone, and goes where nothing is left to act on (owner report 364). Otherwise
 * (report 309) the maker stops acting on the volume the face is on, where it acts on other volumes too, as a cut through
 * two blocks stops cutting one; that volume its last, or a feature that acts on none, it goes. One change, one undo step.
 */
fun Session.deleteMakersOf(faces: List<FaceKey>) = change(
    faces.groupBy { makerOf(it.face.name) }.entries.fold(part) { next, (maker, picked) ->
        val feature = next.features.firstOrNull { it.id == maker } ?: return@fold next
        // A solid read from a file reads nothing to take a face from: the faces go from the solid, the gap healed.
        if (feature.definition is ImportedFeature) {
            val deleting = FaceDeleteFeature(picked.map { FaceReference(it.face.name.value) }.distinct())
            return@fold next.adding(DELETED_FACES, deleting, element = feature.element).first
        }
        val trimmed = picked.flatMap {
            referencesOf(it.face.name)
        }.fold<FeatureReference, FeatureDefinition?>(feature.definition) { left, reference ->
            left?.without(reference)
        }
        val targets = evaluation.targetsOf(maker)?.targets.orEmpty()
        val dropped = targets.filter { target -> picked.any { it.body == target.value } }
        val scope = feature.definition.targets
        when {
            trimmed == null -> next.deleting(maker)
            trimmed != feature.definition -> next.replacing(feature, feature.copy(definition = trimmed))
            scope == null || dropped.isEmpty() || dropped.size == targets.size -> next.deleting(maker)
            else -> next.replacing(feature, feature.copy(definition = feature.definition.withTargets(scope.without(dropped, targets))))
        }
    },
)

/**
 * What a face named [name] stands for among what its maker reads: the face itself, and where the kernel named it after
 * the two faces it runs between, "F2[F1.side0|F1.top]" or with "#1" on a piece, the edge between them.
 */
internal fun referencesOf(name: FaceName): List<FeatureReference> {
    // An edge is the same whichever of its faces it is named from first.
    val between = BETWEEN.matchEntire(name.value)?.destructured?.let { (one, other) ->
        listOf(one to other, other to one).map { (first, second) ->
            FeatureReference.Edge(EdgeReference(FaceReference(first), FaceReference(second)))
        }
    }.orEmpty()
    return listOf(FeatureReference.Face(FaceReference(name.value))) + between
}

// A face named after the two faces it runs between, as a blend's is, its piece's number after.
private val BETWEEN = Regex("""[^\[]+\[([^|\]]+)\|([^\]]+)](#\d+)?""")

/** The scope acting on [targets] but [dropped]: listed, the rest listed; inferred, those dropped excluded. */
private fun TargetScope.without(dropped: List<BodyId>, targets: List<BodyId>): TargetScope = when (mode) {
    TargetMode.LISTED -> copy(include = targets - dropped.toSet())
    TargetMode.INFERRED -> copy(exclude = (exclude + dropped).distinct())
}

private fun Part.replacing(old: Feature, new: Feature): Part = copy(features = features.map { if (it == old) new else it })
