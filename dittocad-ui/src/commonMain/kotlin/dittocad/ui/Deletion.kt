package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Members
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.removingAssembly
import dittocad.model.evaluation.removingPartKeepingInstances
import dittocad.viewport.FaceKey

/**
 * What Delete takes of the whole selection, however it was picked (in the elements panel, on the model, one or many):
 * the [parts] and [assemblies] picked, the elements and volumes picked ([members]; a volume picked on the model stands
 * for the feature that made it), and the [faces] picked on the model whose features stay. Edges and vertices picked
 * beside them are not deleted: they are where something is, not something there.
 */
internal class Deletion(
    val parts: List<PartId>,
    val assemblies: List<AssemblyId>,
    val members: Members,
    val faces: List<FaceKey>,
    val keptLastPart: Boolean = false,
) {
    val isEmpty: Boolean get() = parts.isEmpty() && assemblies.isEmpty() && members.isEmpty && faces.isEmpty()
}

/** What Delete takes of what is selected now, outside a sketch ([Deletion]); a document keeps at least one part. */
internal fun Session.deletion(): Deletion {
    val items = view.selection.items
    // An edge, a vertex or anything else that is where something is, not a thing, picked beside: Delete would leave it
    // out, so it is not offered (docs/ux-standards.md §14).
    if (items.any { it !in DELETABLE }) return Deletion(emptyList(), emptyList(), Members(), emptyList())
    val assemblies = items.filterIsInstance<Selection.Assembly>().map { it.id }
        .filter { assembly -> assembly in document.assembliesById }.distinct()
    val held = assemblies.flatMap { assembly -> document.partsWithin(assembly).map { it.id } }.toSet()
    // Parts go while one is left: what assemblies picked hold is counted with them.
    val picked = items.filterIsInstance<Selection.Part>().map { it.id }
        .filter { it !in held && it in document.partsById }.distinct()
    val room = (document.parts.size - held.size - 1).coerceAtLeast(0)
    val parts = picked.take(room)
    val keptAssemblies = assemblies.takeIf { held.size < document.parts.size }.orEmpty()
    val keptLastPart = parts.size < picked.size || keptAssemblies.size < assemblies.size
    val members = membersOf(view.selection)
    val faces = items.flatMap { it.picks.faces }.filter { makerOf(it) !in members.features }.distinct()
    return Deletion(parts, keptAssemblies, members, faces, keptLastPart)
}

// What Delete takes whole: things picked, in the elements panel or on the model, and faces.
private operator fun List<kotlin.reflect.KClass<out Selection>>.contains(item: Selection) = any { it.isInstance(item) }

private val DELETABLE = listOf(
    Selection.Part::class,
    Selection.Assembly::class,
    Selection.Element::class,
    Selection.Feature::class,
    Selection.Body::class,
    Selection.Faces::class,
)

/**
 * Deletes everything [deletion] takes, as one step to undo: the parts and assemblies picked, then the elements and
 * volumes (asking first where other features build on them), then the faces picked.
 */
internal fun Session.delete(deletion: Deletion) = oneStep.of {
    if (deletion.parts.isNotEmpty() || deletion.assemblies.isNotEmpty()) {
        if (active in deletion.parts || document.assembliesHolding(active).any { it in deletion.assemblies }) {
            view.enterPart(null)
        }
        val next = deletion.assemblies.fold(document) { doc, assembly -> doc.removingAssembly(assembly) }
        changeDocument(deletion.parts.fold(next) { doc, part -> doc.removingPartKeepingInstances(part) })
    }
    if (!deletion.members.isEmpty) deleteMembers(deletion.members)
    if (deletion.faces.isNotEmpty()) deleteMakersOf(deletion.faces)
}
