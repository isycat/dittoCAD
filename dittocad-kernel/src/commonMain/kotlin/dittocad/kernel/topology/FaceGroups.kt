package dittocad.kernel.topology

/** The faces whose own name is any of [names], each once, in the body's order: looked up, never searched for. */
fun Body.facesCalledAny(names: Collection<FaceName>): List<Face> = inOrder(names.flatMap(::facesCalled), names)

/** The faces that answer to any of [names] ([Face.origins]), each once, in the body's order: looked up, never searched for. */
fun Body.facesAnsweringAny(names: Collection<FaceName>): List<Face> = inOrder(names.flatMap(::facesAnswering), names)

/** The `(face, coedge)` uses of [edge], read locally from `facesOn(edge)` unless `usesOf` is already built. */
internal fun Body.localUses(edge: Edge): List<Pair<Face, Coedge>> = if (usesOfHeld.isInitialized()) {
    usesOfHeld.value[edge].orEmpty()
} else {
    ArrayList<Pair<Face, Coedge>>(2).also { out ->
        for (face in facesOn(edge).distinct()) {
            for (loop in face.loops) {
                for (use in loop.coedges) if (use.edge === edge) out.add(face to use)
            }
        }
    }
}

// Each name's faces come in the body's order already, so one name needs no sorting.
private fun Body.inOrder(found: List<Face>, names: Collection<FaceName>): List<Face> =
    found.distinct().let { if (names.size < 2) it else it.sortedWith(inBodyOrder) }
