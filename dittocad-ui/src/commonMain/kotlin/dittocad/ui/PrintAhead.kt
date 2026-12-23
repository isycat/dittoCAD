package dittocad.ui

import dittocad.exchange.mesh.MeshFineness
import dittocad.exchange.mesh.MeshShelf
import dittocad.exchange.mesh.MeshSolid
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.exchange.MeshDocuments
import dittocad.model.exchange.PrintMeshes

/**
 * Each part's evaluation as the window has it, while it stands for the document as it now is; null while the document
 * is evaluated, or for a part it has none of. Print and Export mesh read it rather than evaluate the document again.
 */
internal fun Session.evaluationsAtRest(): ((PartId) -> Evaluation?)? =
    if (evaluating) null else evaluated.parts.let { parts -> { id: PartId -> parts[id]?.evaluation } }

/**
 * Meshes, behind everything else, every volume of [shown] as Print and Export mesh would, as it comes to rest: Print
 * then finds them made and only writes the file. Only what no earlier mesh holds is meshed, so an edit meshes only the
 * volumes it made again. Which volumes there are is listed behind too: the window's thread hands over the parts as they
 * stand and reads none of them. Only where there is a thread beside the window's.
 */
internal fun Session.meshForPrintAhead(shown: Document) {
    if (!evaluations.hasBesides) return
    val fineness = printSettings()?.let { runCatching { it.fineness }.getOrNull() } ?: return
    val parts = evaluated.parts
    val kept = printMeshes
    val shelf = PrintShelf.installed
    // The open part's solids keep what is read of them, as dragging its faces reads it; each other's is let go as it is meshed.
    val open = resultOf(active)
    // Kept on the shelf as they are made, behind the window: they wait there for a print, out of the app's memory.
    evaluations.runBehind({ meshedAhead(parts.values, open, fineness, kept)?.let { shelf?.let(it::shelvedOn) ?: it } ?: kept }) { made ->
        if (made === kept) return@runBehind
        if (document === shown) printMeshes = made
        // Meshing read every part's shapes behind the rest before it: the document comes to rest again once it is done,
        // what it read let go but the open part's, unless other work behind has begun since.
        val searching = collisionSearch != null || collisionMeasuring != null
        if (!evaluating && !gesturing && !searching) comeToRest()
    }
}

/**
 * The meshes of every volume of [parts] at [fineness], those [kept] holds taken from it, what meshing read let go but of
 * the [open] part's; null where it holds them all and no other.
 */
private fun meshedAhead(
    parts: Collection<Session.PartResult>,
    open: Session.PartResult,
    fineness: MeshFineness,
    kept: PrintMeshes,
): PrintMeshes? {
    // Each solid where it stands, as a print meshes it: one mesh however many parts place it.
    val solids = parts.flatMap { result -> result.evaluation.bodies.values.map { MeshSolid(result.part.name, it.solid) } }
    if (kept.fineness == fineness && kept.byBody.keys == solids.mapTo(HashSet()) { it.body }) return null
    val reads = open.evaluation.bodies.values.mapTo(HashSet()) { it.solid }
    return MeshDocuments.meshed(solids, fineness, kept, resting = { it !in reads })
}

/**
 * Keeps [made], meshed for a print or an export, with what was kept before at the same fineness: those a print meshed
 * itself put on the shelf behind the window.
 */
internal fun Session.keepPrintMeshes(made: PrintMeshes) {
    val before = printMeshes.takeIf { it.fineness == made.fineness }?.byBody.orEmpty()
    val kept = PrintMeshes(made.fineness, before + made.byBody, made.madeNow)
    printMeshes = kept
    val shelf = PrintShelf.installed ?: return
    if (kept.held) evaluations.runBehind({ kept.shelvedOn(shelf) }) { shelved -> if (printMeshes === kept) printMeshes = shelved }
}

/**
 * Where the meshes made ahead for Print wait for it, out of the app's memory: on the desktop, files in the app's own
 * folder, set as the app starts; none on the web, where they are held.
 */
object PrintShelf {
    var installed: MeshShelf? = null
}
