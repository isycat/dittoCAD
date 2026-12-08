package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.copiesOf
import dittocad.model.evaluation.copyOf
import dittocad.model.evaluation.unlinkingCopy
import dittocad.model.evaluation.whyNotUnlinkableCopy

/** The places of [pattern]'s copies that can be unlinked into a feature of their own now; none for any other feature. */
fun Session.unlinkableCopies(pattern: FeatureId): List<Int> =
    part.copiesOf(pattern, evaluation).filter { part.whyNotUnlinkableCopy(pattern, it) == null }

/** Each copy of [pattern]'s that Unlink can make a feature of its own, as one of the links it offers. */
fun Session.copyChoices(pattern: FeatureId): List<LinkChoice> = unlinkableCopies(pattern).map { place ->
    LinkChoice(Language.spoken.copy2(part.feature(pattern).name, place)) { unlinkCopy(pattern, place) }
}

/** The copy volume [body] is, where a pattern made it and it can be unlinked now, as Unlink offers it. */
fun Session.copyChoice(body: BodyId): LinkChoice? = part.copyOf(body)?.let { (pattern, place) ->
    copyChoices(pattern).firstOrNull { it.label.endsWith(": copy $place") }
}

/**
 * Unlinks copy [place] of [pattern] into a feature of its own, standing where it stood, as one undo step; where the
 * copy's volume was selected, the new feature's is.
 */
fun Session.unlinkCopy(pattern: FeatureId, place: Int) {
    val (unlinked, copy) = part.unlinkingCopy(pattern, place, evaluation) ?: return
    val selected = view.selection == Selection.Body(BodyId.of(pattern, "$place"))
    change(unlinked)
    if (selected) view.select(Selection.Body(BodyId.of(copy)))
}
