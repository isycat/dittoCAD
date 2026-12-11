package dittocad.kernel.topology

/** The faces whose own name is any of [names], each once, in the body's order: looked up, never searched for. */
fun Body.facesCalledAny(names: Collection<FaceName>): List<Face> = inOrder(names.flatMap(::facesCalled), names)

/** The faces that answer to any of [names] ([Face.origins]), each once, in the body's order: looked up, never searched for. */
fun Body.facesAnsweringAny(names: Collection<FaceName>): List<Face> = inOrder(names.flatMap(::facesAnswering), names)

// Each name's faces come in the body's order already, so one name needs no sorting.
private fun Body.inOrder(found: List<Face>, names: Collection<FaceName>): List<Face> =
    found.distinct().let { if (names.size < 2) it else it.sortedBy(order::getValue) }
