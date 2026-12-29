package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.builtOn
import dittocad.model.evaluation.holdsFileBlends
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withHeldBlendsOff

/**
 * A delete of the features [features] and the elements [holders], asked of part [from], that waits to be told what to
 * do with [dependents], the features that build on what it deletes (regression case 652: a delete must never leave broken
 * features behind unsaid). Moot once the part changes.
 */
class DeleteOffer(
    val from: Part,
    val features: Set<FeatureId>,
    val holders: Set<ElementId>,
    val named: String,
    val dependents: List<FeatureId>,
)

/**
 * Deletes [features] and [holders] with all they hold, and every edit made in place to the volumes they make, as one
 * step. Where other features build on what goes, nothing is deleted yet: the heads-up place names them, each a link, and
 * asks whether they go too or stay (and then say what they lack), as one question answered by key.
 */
fun Session.deleteAsking(features: Set<FeatureId>, holders: Set<ElementId> = emptySet()) {
    val left = part.removing(features, holders).features.mapTo(HashSet()) { it.id }
    val going = part.features.map { it.id }.filterNot(left::contains).toSet()
    val dependents = part.builtOn(going)
    if (dependents.isEmpty()) return deleteNow(features, holders)
    view.deleteOffer = DeleteOffer(part, features, holders, namedForDelete(features, holders), dependents)
}

/**
 * Deletes [features] and [holders] as one step; editing in place inside what goes goes back to what held it. A blend
 * row that holds blends of a solid read from a file takes them off that solid as it goes ([withHeldBlendsOff]), aside
 * from the window, on the faces it names alone; where that cannot be done, nothing is deleted and why is said on the row.
 */
private fun Session.deleteNow(features: Set<FeatureId>, holders: Set<ElementId>) {
    view.deleteOffer = null
    val from = part
    if (!from.holdsFileBlends(features)) return deleted(from, features, holders)
    evaluations.runAside({ from.withHeldBlendsOff(features, conversions.evaluator) }) { (off, problem) ->
        // The part changed meanwhile: this delete was of a part that is no longer there.
        if (part !== from) return@runAside
        if (problem != null) view.refused = problem else deleted(off, features, holders)
    }
}

/** [from] without [features] and [holders], as one step; editing in place inside what goes goes back to what held it. */
private fun Session.deleted(from: Part, features: Set<FeatureId>, holders: Set<ElementId>) {
    view.editing?.let { open -> holders.firstOrNull { open in part.within(it) } }?.let { view.enter(part.element(it).parent) }
    change(from.removing(features, holders))
}

/** How the question names what is deleted: its name where it is one thing, else how many. */
private fun Session.namedForDelete(features: Set<FeatureId>, holders: Set<ElementId>): String = when {
    features.size + holders.size > 1 -> "these ${features.size + holders.size}"
    features.size == 1 -> part.feature(features.single()).name
    else -> part.element(holders.single()).name
}

/** What a delete waiting on [offer] asks: whether what builds on it goes too (Enter), stays, or nothing is done (Escape). */
internal fun Session.deleteQuestion(offer: DeleteOffer): Question {
    val count = offer.dependents.size
    val all = offer.features.size + offer.holders.size + count
    return Question(
        if (count == 1) Language.spoken.t1ElementBuildsOn2(offer.named) else Language.spoken.elementsBuildOn(count, offer.named),
        DELETE_QUESTION,
        listOf(
            Answer(CANCEL, escape = true) { view.deleteOffer = null },
            Answer(KEEP_THEM) { deleteNow(offer.features, offer.holders) },
            Answer(Language.spoken.deleteAll(all), default = true, deletes = true) {
                deleteNow(offer.features + offer.dependents, offer.holders)
            },
        ),
        about = offer.dependents.mapNotNull { offer.from.featureOrNull(it)?.name }.joinToString(),
    )
}

/** Marks the question a delete with dependents asks. */
const val DELETE_QUESTION = "delete-question"
private val KEEP_THEM: String get() = Language.spoken.keepThem()
