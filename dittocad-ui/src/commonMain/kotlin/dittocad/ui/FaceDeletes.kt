package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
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
 * healed nothing is changed and why is said, as of any making that fails (a delete that failed stood
 * in the elements as an error). Where what made a face reads what it stands for, the edge a blend's face rounds or a
 * face itself, the feature stops reading that alone, and goes where nothing is left to act on (regression case 364).
 * Otherwise (report 309) the maker stops acting on the volume the face is on, where it acts on other volumes too, as a
 * cut through two blocks stops cutting one; that volume its last, or a feature that acts on none, it goes. One change,
 * one undo step.
 *
 * A face of a file's solid that cannot go alone goes with what it is part of, the hole, the pocket or the boss, where
 * that can go whole, and the heads-up says so (regression case 425).
 */
fun Session.deleteMakersOf(faces: List<FaceKey>) = takeOut(faces, emptyList(), FacesGo.WITH_THEIR_MAKER)

/**
 * Dissolve on picked [faces]: each goes from its solid, the gap healed by the faces round it, whatever made the solid;
 * what is left is the solid's deleted faces, listed with it (Model: things), and nothing of the Dissolve itself is kept
 * (Model: operations). A face of a fillet or a chamfer leaves it as Delete takes it, the edge sharp again. Where the
 * gap cannot be healed nothing is changed, nothing is left to undo, and why is said.
 */
fun Session.dissolveFaces(faces: List<FaceKey>) = takeOut(faces, emptyList(), FacesGo.FROM_THEIR_SOLID)

/** What becomes of a picked face that what made it does not read: Delete's way, or Dissolve's. */
private enum class FacesGo { WITH_THEIR_MAKER, FROM_THEIR_SOLID }

/** Takes [faces] out the way [go] says, with the faces [whole] deleted too, each from the solid it is a face of. */
private fun Session.takeOut(faces: List<FaceKey>, whole: List<FaceName>, go: FacesGo) {
    val picked = view.selection

    // Each of the faces deleted from the solid it is on, after what made it, with the ids of what holds them added to ids.
    fun Part.deletingFrom(of: List<FaceKey>, with: List<FaceName>, ids: List<FeatureId>): Pair<Part, List<FeatureId>> =
        of.groupBy { it.body }.entries.fold(this to ids) { (part, ids), (body, onIt) ->
            val names = onIt.map { it.name }
            part.deletingFaces(names + with, BodyId(body), facesLevel(names)).let { (added, id) -> added to ids + id }
        }
    val byMaker = faces.groupBy { makerOf(it) }.entries
    val (next, healing) = byMaker.fold(part to emptyList<FeatureId>()) { (next, healing), (maker, of) ->
        val feature = next.featureOrNull(maker)
        val with = whole.filter { makerOf(it) == maker }
        when {
            feature == null -> next to healing
            // Locked away, what made the face stays as it is: the face goes from the solid after it, the gap healed.
            !mayChange(feature) -> next.deletingFrom(of, with, healing)
            // A solid read from a file reads nothing to take a face from: the faces go from the solid, the gap healed.
            (feature.definition as? ImportedFeature)?.fromFile == true ->
                of.map { it.name }.let { next.deletingFaces(it + with, null, facesLevel(it)) }.let { (added, id) -> added to healing + id }
            go == FacesGo.FROM_THEIR_SOLID && feature.definition.trimmedOf(of) == feature.definition -> next.deletingFrom(of, with, healing)
            else -> next.without(feature, of, evaluation.targetsOf(maker)?.targets.orEmpty()) to healing
        }
    }
    change(next)
    if (healing.isEmpty()) return
    madeWhole(healing, picked) { refused ->
        val more = refused.instead.filterNot { it in whole }
        if (more.isNotEmpty()) {
            takeOut(faces, whole + more, go)
            view.announce(Language.spoken.deleteWholeMoreDistinctSizeFaces((faces.map { it.name } + whole + more).distinct().size))
        }
        more.isNotEmpty()
    }
}

/** The part with the faces [named] deleted from [body], or from every solid that has them, listed in [level]. */
internal fun Part.deletingFaces(named: List<FaceName>, body: BodyId?, level: ElementId?): Pair<Part, FeatureId> =
    adding(DELETED_FACES, FaceDeleteFeature(named.distinct().map { FaceReference(it.value) }, body), element = level)

/** The definition with what the faces [picked] stand for no longer read; null where nothing is left for it to act on. */
private fun FeatureDefinition.trimmedOf(picked: List<FaceKey>): FeatureDefinition? = picked.flatMap { referencesOf(it.name) }
    .fold<FeatureReference, FeatureDefinition?>(this) { left, reference -> left?.without(reference) }

/** The part with [feature] no longer making the faces [picked] of the volumes [targets] it acts on. */
private fun Part.without(feature: Feature, picked: List<FaceKey>, targets: List<BodyId>): Part {
    val trimmed = feature.definition.trimmedOf(picked)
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
