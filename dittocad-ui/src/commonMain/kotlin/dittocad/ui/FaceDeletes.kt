package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureReference
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** What faces deleted from a solid are called where they are listed. */
private val DELETED_FACES: String get() = Language.spoken.deletedFaces()

/**
 * Delete on picked [faces]: on a solid read from a file, the faces go and the gap is healed, and where it cannot be
 * healed nothing is changed and why is said, as of any making that fails (owner, 2026-11-16: a delete that failed stood
 * in the elements as an error). Where what made a face reads what it stands for, the edge a blend's face rounds or a
 * face itself, the feature stops reading that alone, and goes where nothing is left to act on (regression case 364).
 * Otherwise (report 309) the maker stops acting on the volume the face is on, where it acts on other volumes too, as a
 * cut through two blocks stops cutting one; that volume its last, or a feature that acts on none, it goes. One change,
 * one undo step.
 *
 * A face of a file's solid that cannot go alone goes with what it is part of, the hole, the pocket or the boss, where
 * that can go whole, and the heads-up says so (regression case 425).
 */
fun Session.deleteMakersOf(faces: List<FaceKey>) = deleteMakersOf(faces, emptyList())

/** [deleteMakersOf] with the faces [whole] deleted too, each from the solid it is a face of. */
private fun Session.deleteMakersOf(faces: List<FaceKey>, whole: List<FaceName>) {
    val picked = view.selection
    val byMaker = faces.groupBy { makerOf(it) }.entries
    val (next, healing) = byMaker.fold(part to emptyList<FeatureId>()) { (next, healing), (maker, of) ->
        val feature = next.featureOrNull(maker)
        when {
            feature == null -> next to healing
            // A solid read from a file reads nothing to take a face from: the faces go from the solid, the gap healed.
            (feature.definition as? ImportedFeature)?.fromFile == true -> {
                val named = of.map { it.name } + whole.filter { makerOf(it) == maker }
                val deleting = FaceDeleteFeature(named.distinct().map { FaceReference(it.value) })
                next.adding(DELETED_FACES, deleting, element = feature.element).let { (added, id) -> added to healing + id }
            }
            else -> next.without(feature, of, evaluation.targetsOf(maker)?.targets.orEmpty()) to healing
        }
    }
    change(next)
    if (healing.isEmpty()) return
    madeWhole(healing, picked) { refused ->
        val more = refused.instead.filterNot { it in whole }
        if (more.isNotEmpty()) {
            deleteMakersOf(faces, whole + more)
            view.announce(Language.spoken.deleteWholeMoreDistinctSizeFaces((faces.map { it.name } + whole + more).distinct().size))
        }
        more.isNotEmpty()
    }
}

/** The part with [feature] no longer making the faces [picked] of the volumes [targets] it acts on. */
private fun Part.without(feature: Feature, picked: List<FaceKey>, targets: List<BodyId>): Part {
    val trimmed = picked.flatMap {
        referencesOf(it.name)
    }.fold<FeatureReference, FeatureDefinition?>(feature.definition) { left, reference ->
        left?.without(reference)
    }
    val dropped = targets.filter { target -> picked.any { it.body == target.value } }
    val scope = feature.definition.targets
    return when {
        trimmed == null -> deleting(feature.id)
        trimmed != feature.definition -> replacing(feature, feature.copy(definition = trimmed))
        scope == null || dropped.isEmpty() || dropped.size == targets.size -> deleting(feature.id)
        else -> replacing(feature, feature.copy(definition = feature.definition.withTargets(scope.without(dropped, targets))))
    }
}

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
