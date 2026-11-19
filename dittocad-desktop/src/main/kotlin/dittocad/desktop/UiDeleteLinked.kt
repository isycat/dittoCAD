package dittocad.desktop

import dittocad.model.document.Document
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.question

/**
 * `delete-linked`: on a file of linked parts and assemblies (the RC buggy), each of these picked, then deleted by Delete
 * as the window does it, then undone, the window drawn after each step: a linked part, the part others link to, a part
 * a joint holds, an assembly holding linked parts, one holding a part whose links stand elsewhere, and every assembly
 * at once. Nothing may fail
 * nor stall: a failure in the window's drawing after a delete froze the app (2026-11-19). Each step answers within the
 * check's step limit, as a watchdog on the window's thread.
 */
internal fun UiRun.deleteLinked(session: Session): String {
    val document = step("the document") { session.document }
    val cases = linkedCases(document)
    if (cases.isEmpty()) fail("$name: no linked parts or assemblies to delete")
    val done = cases.map { (what, picked) ->
        step("picking $what") {
            session.view.select(picked)
            session.view.pointing = picked
        }
        repeat(DRAWN_FRAMES) { frame("the frame with $what picked") }
        if (!step("Delete on $what") { workspace.runCommand(Commands.DELETE) }) fail("$name: Delete did not run on $what")
        step("deleting what builds on it too, where asked") { session.question()?.answers?.firstOrNull { it.default }?.give() }
        settled(session, "$what deleted")
        repeat(DRAWN_FRAMES) { frame("the frame after deleting $what") }
        failure()?.let { fail("$name: deleting $what: $it") }
        step("undoing the delete of $what") { session.undo() }
        settled(session, "the delete of $what undone")
        repeat(DRAWN_FRAMES) { frame("the frame after undoing the delete of $what") }
        failure()?.let { fail("$name: undoing the delete of $what: $it") }
        if (step("the document after undo") { session.document } != document) fail("$name: undo did not bring $what back whole")
        what
    }
    return "deleted and undid, the window drawn and answering after each: ${done.joinToString()}"
}

/** What the tab in front says failed, if anything. */
private fun UiRun.failure(): String? = step("the tab's notice") { workspace.notices.of(workspace.shown)?.takeIf { it.failed }?.text }

/** Each case [deleteLinked] deletes that [document] has, named, with what is picked for it. */
private fun linkedCases(document: Document): List<Pair<String, Selection>> {
    val parts = document.parts
    val linked = parts.firstOrNull { it.link != null }
    val source = parts.firstOrNull { part -> part.link == null && parts.any { it.link?.source == part.id } }
    val held = document.joints.firstOrNull()?.a?.part
    val holdingLinked = document.assemblies.firstOrNull { assembly -> parts.any { it.assembly == assembly.id && it.link != null } }
    val holdingSource = document.assemblies.firstOrNull { assembly ->
        parts.any { part -> part.assembly == assembly.id && parts.any { it.link?.source == part.id && it.assembly != assembly.id } }
    }
    return listOfNotNull(
        linked?.let { "the linked part ${it.name}" to Selection.Part(it.id) },
        source?.let { "the part ${it.name} others link to" to Selection.Part(it.id) },
        held?.let { id -> "the part ${parts.first { it.id == id }.name} a joint holds" to Selection.Part(id) },
        holdingLinked?.let { "the assembly ${it.name}, holding linked parts" to Selection.Assembly(it.id) },
        holdingSource?.let { "the assembly ${it.name}, holding a part linked to from elsewhere" to Selection.Assembly(it.id) },
        // Every assembly picked together, nested ones with those holding them, as rows picked in the tree.
        document.assemblies.takeIf { it.size > 1 }?.let { all ->
            "all ${all.size} assemblies together" to Selection.Rows(all.map { Selection.Assembly(it.id) })
        },
    )
}

// Frames drawn after each step, as the window draws them, for its drawing to read what the step left.
private const val DRAWN_FRAMES = 4
