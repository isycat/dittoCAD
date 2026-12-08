package dittocad.ui

import dittocad.kernel.diagnostics.Failure
import dittocad.model.document.PartId

/**
 * Two parts not compared to the end, so neither said to collide nor to be clear: [failure] why the kernel could not,
 * null while the search is still to reach them.
 */
internal data class Uncompared(val a: PartId, val b: PartId, val failure: Failure?)

/**
 * The pairs of parts not compared to the end, as last found: still to be reached by the search, or refused by the
 * kernel.
 */
internal fun Session.uncompared(): List<Uncompared> = if (gesturing || document.parts.size < 2) {
    emptyList()
} else {
    // Of the parts the document still has, as [collisions] are.
    document.partsById.let { parts -> colliding?.uncompared.orEmpty().filter { it.a in parts && it.b in parts } }
}

/** The pairs of parts the search for collisions has still to reach, counted in words; null where it has reached them all. */
internal fun Session.stillComparing(): String? = uncompared().count { it.failure == null }.takeIf { it > 0 }?.let {
    if (it == 1) Language.spoken.t1PairOfPartsStillBeing2() else Language.spoken.pairsOfPartsStillBeingCompared(it)
}

/** Each pair of parts the kernel could not compare, in words, with why. */
internal fun Session.notCompared(): List<String> = uncompared().mapNotNull { pair ->
    pair.failure?.let { Language.spoken.andCouldNotBeCompared(document.part(pair.a).name, document.part(pair.b).name, it.message) }
}
