package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.document.adding
import dittocad.model.document.renumbered
import dittocad.model.evaluation.FeatureOutcome

/**
 * A part copied, pasted anywhere outside a sketch as a part of its own beside the rest, named for it (regression case 239).
 * A part's ids are its own, so the copy keeps them all.
 */
class CopiedPart(private val part: Part) : Copied {
    override fun pastesIn(workspace: Workspace) = workspace.front?.view?.sketch?.feature == null

    override fun pasteIn(workspace: Workspace) {
        val session = workspace.front ?: return
        val name = freeName(part.name, session.document.parts.map { it.name })
        val (added, id) = session.document.addingPart(name)
        session.changeDocument(added.updatingPart(id) { part.copy(id = id, name = name) })
        session.view.select(Selection.Part(id))
    }
}

/**
 * Elements and volumes copied out of a part: [top], an element with all it holds or a volume alone, and what it [holds].
 * Pasted in the part being edited, outside a sketch, into the element being edited there; every one gets an id of its
 * own, and what they name of each other names the copies (regression case 239).
 */
class CopiedPieces(private val from: Part, private val top: Selection, private val holds: Part) : Copied {
    override fun pastesIn(workspace: Workspace) = workspace.front?.view?.let { it.inPart && it.sketch.feature == null } == true

    override fun pasteIn(workspace: Workspace) {
        val session = workspace.front ?: return
        val into = session.part
        val (renamed, ids) = into.renumbered(holds)
        // What stood at the copied top level now stands in the element being edited, named apart from its neighbours.
        val level = from.levelOf(top)
        val taken = (into.elements.map { it.name } + into.features.map { it.name })
        val here = session.view.editing
        val pasted = renamed.copy(
            elements = renamed.elements.map { e -> if (e.parent == level) e.copy(parent = here, name = freeName(e.name, taken)) else e },
            features = renamed.features.map { f -> if (f.element == level) f.copy(element = here, name = freeName(f.name, taken)) else f },
        )
        session.change(into.adding(pasted))
        val made = when (top) {
            is Selection.Element -> ids[top.id.value]?.let { Selection.Element(ElementId(it)) }
            is Selection.Feature -> ids[top.id.value]?.let { Selection.Feature(dittocad.model.document.FeatureId(it)) }
            else -> null
        }
        made?.let(session.view::select)
    }

    private fun Part.levelOf(item: Selection): ElementId? = when (item) {
        is Selection.Element -> elementsById[item.id]?.parent
        is Selection.Feature -> featureOrNull(item.id)?.element
        else -> null
    }
}

/**
 * What is picked in the part copied, outside a sketch: the part itself, an element with all it holds, or a volume; or
 * several of them, each copied as it is alone ([CopiedSeveral]).
 */
fun Session.copyPiece(picked: Selection = view.selection): Copied? = when (picked) {
    is Selection.Rows, is Selection.Bodies -> several(picked, ::copyPiece)
    is Selection.Part -> document.partsById[picked.id]?.let(::CopiedPart)
    is Selection.Element -> part.within(picked.id).let { inside ->
        CopiedPieces(
            part,
            picked,
            Part(elements = part.elements.filter { it.id in inside }, features = part.features.filter { it.element in inside }),
        )
    }
    is Selection.Feature -> part.featureOrNull(picked.id)?.let { feature ->
        val with = ownedBy(feature)
        if (with.isEmpty()) {
            CopiedPieces(part, picked, Part(features = listOf(feature)))
        } else {
            // A volume with what is its own, its sketches and what acts on it alone, copied as one composite element
            // holding them all, named for it: what they name of each other names the copies.
            val holder = Element(ElementId("E${part.nextElement}"), feature.name)
            val held = (listOf(feature) + with).sortedBy { part.features.indexOf(it) }.map { it.copy(element = holder.id) }
            CopiedPieces(part, Selection.Element(holder.id), Part(elements = listOf(holder), features = held))
        }
    }
    else -> null
}

/**
 * What is [volume]'s own, at its level: the sketches it is made from, and each feature after it that acts on its volumes
 * alone, adding nothing of its own (a fillet, a shell, a face's extension or cut, a cut of it alone).
 */
internal fun Session.ownedBy(volume: Feature): List<Feature> {
    val order = evaluation.order
    val at = order.indexOf(volume.id).takeIf { it >= 0 } ?: return emptyList()
    val sketches = volume.definition.sketchesRead.mapNotNull(part::featureOrNull)
        .filter { it.element == volume.element && it.definition is SketchFeature }
    val acting = part.features.filter { feature ->
        val done = evaluation.outcomes[feature.id] as? FeatureOutcome.Done
        val touched = done?.let { it.modified + it.removed }.orEmpty()
        feature.element == volume.element && order.indexOf(feature.id) > at && done != null && done.created.isEmpty() &&
            touched.isNotEmpty() && touched.all { it.creator == volume.id }
    }
    return sketches + acting
}

/**
 * A part, an assembly or an element copied (owner, 2026-11-18): Paste, in the document it was copied from, places a
 * linked instance of it beside it, as Copy as instance places one; pasted anywhere else, where it cannot be linked, and
 * by Paste as copy everywhere (owner, 2026-11-20), it is [copy], a copy of its own. Duplicate stays a copy of its own.
 */
class CopiedForInstance(private val from: Session, private val picked: Selection, private val copy: Copied?) : Copied {
    private fun instances(workspace: Workspace) = workspace.front === from && from.canInstance(picked)

    override fun pastesIn(workspace: Workspace) = instances(workspace) || copy?.pastesIn(workspace) == true

    override fun pasteIn(workspace: Workspace) = if (instances(workspace)) from.instanceOf(picked) else copy?.pasteIn(workspace) ?: Unit

    override fun pasteCopyIn(workspace: Workspace) = copy?.pasteIn(workspace) ?: Unit
}

/** What Copy keeps of what is picked where [this] is: what can be placed again as an instance, as one, else [copyPicked]'s copy. */
fun Workspace.copyForPaste(): Copied? {
    val session = front ?: return copyPicked()
    val picked = session.view.selection
    if (session.view.sketch.feature == null && picked.items.size > 1) return session.several(picked, session::copyForPaste)
    return session.copyForPaste(picked, copyPicked())
}

private fun Session.copyForPaste(picked: Selection, copy: Copied? = copyPiece(picked)): Copied? =
    if (canInstance(picked)) CopiedForInstance(this, picked, copy) else copy

/** Each of the several things [picked] holds copied by [copy], or nothing where any of them cannot be. */
private fun Session.several(picked: Selection, copy: (Selection) -> Copied?): Copied? =
    picked.items.takeIf { it.size > 1 }?.map { copy(it) ?: return null }?.let { CopiedSeveral(this, it) }

/**
 * Several things copied at once, [each] as it is copied alone, from [from] (docs/ux-standards.md, "Every action takes
 * the whole selection"): pasted each in turn as one step to undo, and all that was pasted picked after.
 */
class CopiedSeveral(private val from: Session, private val each: List<Copied>) : Copied {
    override fun pastesIn(workspace: Workspace) = each.all { it.pastesIn(workspace) }

    override fun pasteIn(workspace: Workspace) {
        val session = workspace.front ?: from
        session.eachPicking(each) { it.pasteIn(workspace) }
    }

    override fun pasteCopyIn(workspace: Workspace) {
        val session = workspace.front ?: from
        session.eachPicking(each) { it.pasteCopyIn(workspace) }
    }
}

/**
 * Does [act] to each of [things] in turn, as one step to undo, and picks together what each picks: an action that
 * makes something of each of several things picked, picking what it made, as it does for one alone.
 */
internal fun <T> Session.eachPicking(things: List<T>, act: (T) -> Unit) {
    val made = oneStep.of {
        things.mapNotNull { thing ->
            act(thing)
            view.selection.takeIf { it != Selection.Empty }
        }
    }
    view.renaming = null
    view.select(made.singleOrNull() ?: Selection.Rows(made.flatMap { it.rows }))
}

/** The id of Paste as copy. */
const val PASTE_AS_COPY = "edit.paste-as-copy"

/**
 * Paste as copy, listed under [category]: what was copied pasted as copies of their own, linked to nothing, where Paste
 * places linked instances wherever they can stand (owner, 2026-11-20).
 */
internal fun pasteAsCopyCommand(category: String) = Command(
    PASTE_AS_COPY,
    Language.spoken.pasteAsCopy(),
    category,
    Icons.Outlined.ContentPaste,
    available = { !it.keysOwned && it.copied?.pastesIn(it) == true },
) { checkNotNull(it.copied).pasteCopyIn(it) }
