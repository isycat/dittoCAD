package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.Part

/**
 * A part copied, pasted anywhere outside a sketch as a part of its own beside the rest, named for it (owner report 239).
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
 * own, and what they name of each other names the copies (owner report 239).
 */
class CopiedPieces(private val from: Part, private val top: Selection, private val holds: Part) : Copied {
    override fun pastesIn(workspace: Workspace) = workspace.front?.view?.let { it.inPart && it.sketch.feature == null } == true

    override fun pasteIn(workspace: Workspace) {
        val session = workspace.front ?: return
        val into = session.part
        val ids = holds.elements.withIndex().associate { (index, it) -> it.id.value to "E${into.nextElement + index}" } +
            holds.features.withIndex().associate { (index, it) -> it.id.value to "F${into.nextFeature + index}" }
        val encoded = DocumentFormat.encode(Document.of(holds))
        val text = ID.replace(encoded) { found ->
            val id = found.groupValues[1]
            "\"" + (ids[id] ?: id)
        }
        val renamed = DocumentFormat.decode(text).parts.single()
        // What stood at the copied top level now stands in the element being edited, named apart from its neighbours.
        val level = from.levelOf(top)
        val taken = (into.elements.map { it.name } + into.features.map { it.name })
        val here = session.view.editing
        val pasted = renamed.copy(
            elements = renamed.elements.map { e -> if (e.parent == level) e.copy(parent = here, name = freeName(e.name, taken)) else e },
            features = renamed.features.map { f -> if (f.element == level) f.copy(element = here, name = freeName(f.name, taken)) else f },
        )
        session.change(
            into.copy(
                elements = into.elements + pasted.elements,
                features = into.features + pasted.features,
                nextElement = into.nextElement + holds.elements.size,
                nextFeature = into.nextFeature + holds.features.size,
            ),
        )
        val made = when (top) {
            is Selection.Element -> ids[top.id.value]?.let { Selection.Element(ElementId(it)) }
            is Selection.Feature -> ids[top.id.value]?.let { Selection.Feature(dittocad.model.document.FeatureId(it)) }
            else -> null
        }
        made?.let(session.view::select)
    }

    private fun Part.levelOf(item: Selection): ElementId? = when (item) {
        is Selection.Element -> elements.firstOrNull { it.id == item.id }?.parent
        is Selection.Feature -> features.firstOrNull { it.id == item.id }?.element
        else -> null
    }

    private companion object {
        // An element's or a volume's id where a string starts with it: the id itself, or a face or body named for it.
        val ID = Regex(""""([EF]\d+)(?=["./])""")
    }
}

/** What is picked in the part copied, outside a sketch: the part itself, an element with all it holds, or a volume. */
fun Session.copyPiece(): Copied? = when (val picked = view.selection) {
    is Selection.Part -> document.parts.firstOrNull { it.id == picked.id }?.let(::CopiedPart)
    is Selection.Element -> part.within(picked.id).let { inside ->
        CopiedPieces(
            part,
            picked,
            Part(elements = part.elements.filter { it.id in inside }, features = part.features.filter { it.element in inside }),
        )
    }
    is Selection.Feature -> part.features.firstOrNull { it.id == picked.id }?.let {
        CopiedPieces(part, picked, Part(features = listOf(it)))
    }
    else -> null
}
