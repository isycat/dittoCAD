package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.OrderStep

/**
 * What the row of [step], at [level], says where its priority put it past a row it acts with, against what dependencies
 * and kinds alone would do: `placed before "boss"`. Null where it stands where those put it.
 */
internal fun Session.placedWords(step: OrderStep, level: ElementId?): String? = evaluation.placed[level]?.get(step)?.let { placed ->
    val other = when (val past = placed.other) {
        is OrderStep.Apply -> Names.of(part, past.feature)
        is OrderStep.Include -> part.elementsById[past.element]?.name
    }
    other?.let { "placed ${if (placed.after) "after" else "before"} \"$it\"" }
}
