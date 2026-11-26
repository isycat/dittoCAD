package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Problem

/**
 * Tells [told] of each edit that makes something newly fail, a feature or the drawing of a face, a step of a drag too:
 * the document as it last stood, the document with the edit, and the problems the edit brought, each with its part; for a report to be kept
 * that replays it. What fails as the document opens is where edits are measured from: none of it is new.
 */
class NewFailures {
    var told: ((before: Document, after: Document, problems: List<Pair<PartId, Problem>>) -> Unit)? = null

    // What failed as the newest edit last shown left it, and its document: a problem is new where it is not among them.
    private var shown: Set<List<Any?>> = emptySet()
    private var document: Document? = null

    // What was told of already: one report a failure, where it first came, though it comes and goes as a drag goes on.
    private val toldOf = HashSet<List<Any?>>()

    /** Takes [problems], each part's, as the evaluation of [next] shown found them. */
    fun seen(next: Document, problems: Map<PartId, List<Problem>>) {
        // The same failure with other sizes is the same failure: a drag that keeps it failing is not new each step.
        val keyed = problems.flatMap { (part, found) ->
            found.map { listOf(part, it.feature, it.parameter, it.said.texts) to (part to it) }
        }.toMap()
        val before = document
        val fresh = keyed.filterKeys { it !in shown && it !in toldOf }.values.toList()
        shown = keyed.keys
        document = next
        val tell = told ?: return
        if (before == null) return
        toldOf += keyed.keys
        if (fresh.isNotEmpty()) tell(before, next, fresh)
    }
}
