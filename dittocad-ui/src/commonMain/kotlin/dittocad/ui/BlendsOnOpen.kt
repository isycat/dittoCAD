package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.evaluation.BlendFinding
import dittocad.model.evaluation.withBlendsAsFeatures

/**
 * Makes the fillets and chamfers of the solids this document reads from files Fillet and Chamfer features, as one made
 * here ([withBlendsAsFeatures]), behind the engine ([Evaluations.runOpeningBehind]), one solid at a time: never on the
 * window's thread, and never ahead of an evaluation, an opening, a pick or what the window asks aside ([Evaluations.runAside],
 * where the view places what it draws), however long the kernel takes over a file of many parts. The document shows as
 * read meanwhile; each solid's features take its place as they come, as part of opening it, nothing to undo or save.
 * Once the user changes the document, the search stops: what it found after would be found on the document as it was.
 * Each blend left on its solid because the engine failed on it is [told], with why, once the search ends. Where
 * nothing runs beside the engine ([Evaluations.hasBesides]) it is not started, as the search for clashes is not: an
 * opening never waits for it.
 */
internal fun Session.blendsAsFeatures(told: (String) -> Unit) {
    if (!evaluations.hasBesides) return
    val finding = BlendFinding(document)
    if (finding.done) return
    val said = mutableListOf<String>()
    val ended = { if (said.isNotEmpty()) told(blendNote(said)) }

    // One solid behind after another while the document is as the last one left it.
    fun findOn(read: Document) {
        evaluations.runOpeningBehind({ finding.step(read) }) { found ->
            if (document !== read) return@runOpeningBehind ended()
            if (found.document !== read) asOpened = found.document
            said += found.told
            if (finding.done) ended() else findOn(document)
        }
    }
    // Once the opening is taken in: a solid's fillets found before would supersede its evaluation.
    whenOpened { findOn(document) }
}

/** The most solids' notes one notice carries; a file of many solids would otherwise cover the viewport with it. */
private const val NOTE_SOLIDS = 3

/** [said], each solid's note, as one notice: the first few in full and a count of the rest. */
internal fun blendNote(said: List<String>): String {
    val rest = said.size - NOTE_SOLIDS
    return said.take(NOTE_SOLIDS).joinToString("; ") + if (rest > 0) "; and $rest more left as the file has them" else ""
}
