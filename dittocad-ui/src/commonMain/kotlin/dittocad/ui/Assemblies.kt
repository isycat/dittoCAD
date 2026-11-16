package dittocad.ui

/**
 * Adds an assembly at the top of the part being edited, as another app's sub-assemblies open (F3dDocuments): an element
 * that holds what is put in it, named "Assembly" and a number, selected with its name open to type.
 */
fun Session.addAssembly() {
    val (next, id) = part.addingElement(freeName(ASSEMBLY, part.elements.map { it.name }), null)
    change(next)
    view.select(Selection.Element(id))
    view.renaming = Selection.Element(id)
}

/** What a new assembly is called, before its number. */
const val ASSEMBLY = "Assembly"
