package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.removingAssembly
import dittocad.model.evaluation.unlinkingAssembly
import dittocad.model.evaluation.unlinkingPart
import dittocad.model.evaluation.whyNotUnlinkable
import dittocad.model.evaluation.whyNotUnlinkableAssembly

/**
 * Adds an empty assembly, a thing of the document that holds parts and other assemblies, inside the assembly picked, else the one open, or at the document's own level, selected with its name open to type.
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
const val ASSEMBLY = "Assembly"
