package dittocad.ui

import dittocad.model.document.PartId

/** Adds an empty part to the document and opens it for editing, with what an empty part offers to start with. */
fun Session.addPart() {
    val (next, id) = document.addingPart(Session.firstPartName(document))
    changeDocument(next)
    view.enterPart(id)
}

fun Session.renamePart(part: PartId, name: String) = changeDocument(document.updatingPart(part) { it.copy(name = name) })

/** Removes [part] and all it is made of, unless it is the document's last: there is no element outside a part. */
fun Session.removePart(part: PartId) {
    if (document.parts.size < 2) return
    if (part == active) view.enterPart(null)
    changeDocument(document.removingPart(part))
}
