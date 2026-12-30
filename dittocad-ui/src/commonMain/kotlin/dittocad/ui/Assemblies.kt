package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.removingAssembly
import dittocad.model.evaluation.unlinkingAssembly
import dittocad.model.evaluation.unlinkingPart
import dittocad.model.evaluation.whyNotUnlinkable
import dittocad.model.evaluation.whyNotUnlinkableAssembly

/**
 * Adds an empty assembly, a thing of the document that holds parts and other assemblies, inside the assembly picked,
 * else the one open, or at the document's own level, selected with its name open to type.
 */
fun Session.addAssembly() {
    val into = (view.selection as? Selection.Assembly)?.id ?: view.assembly
    val (next, id) = document.addingAssembly(freeName(ASSEMBLY, document.assemblies.map { it.name }), into)
    changeDocument(next)
    view.enterPart(null)
    view.select(Selection.Assembly(id))
    view.renaming = Selection.Assembly(id)
}

fun Session.renameAssembly(assembly: AssemblyId, name: String) =
    changeDocument(document.copy(assemblies = document.assemblies.map { if (it.id == assembly) it.copy(name = name) else it }))

/** Removes [assembly] and all it holds, unless that is every part of the document: there is no element outside a part. */
fun Session.removeAssembly(assembly: AssemblyId) {
    val held = document.partsWithin(assembly).map { it.id }.toSet()
    if (document.parts.all { it.id in held }) return
    if (active in held) view.enterPart(null)
    changeDocument(document.removingAssembly(assembly))
}

/** Unlinks part instance [part] into a copy of its own, and selects it. */
fun Session.unlinkPart(part: PartId) {
    changeDocument(document.unlinkingPart(part) ?: return)
    view.select(Selection.Part(part))
}

/** Unlinks assembly instance [assembly] into an assembly of its own, and selects it. */
fun Session.unlinkAssembly(assembly: AssemblyId) {
    changeDocument(document.unlinkingAssembly(assembly) ?: return)
    view.select(Selection.Assembly(assembly))
}

/** Whether part [part] is a linked instance that can be unlinked. */
fun Session.canUnlinkPart(part: PartId): Boolean = document.whyNotUnlinkable(part) == null

/** Whether assembly [assembly] is a linked instance that can be unlinked. */
fun Session.canUnlinkAssembly(assembly: AssemblyId): Boolean = document.whyNotUnlinkableAssembly(assembly) == null

/** What a new assembly is called, before its number. */
val ASSEMBLY: String get() = Language.spoken.assembly()

/**
 * The bodies of every part in [assembly], however deep, hidden or not: those found last while each part's are those
 * they were found from, as at each step of a drag of a part elsewhere; each assembly row asks at each step.
 */
internal fun PartView.bodiesIn(assembly: AssemblyId): Set<BodyId> {
    val parts = session.document.partsWithin(assembly)
    val drawing = drawing
    assemblyBodies[assembly]?.let { (from, bodies) ->
        if (from.size == parts.size && parts.indices.all { drawing.bodiesOf(parts[it].id) === from[it] }) return bodies
    }
    val from = parts.map { drawing.bodiesOf(it.id) }
    return from.flatMapTo(HashSet()) { it }.also { assemblyBodies[assembly] = from to it }
}
