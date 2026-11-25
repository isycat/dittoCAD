package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over

/**
 * The chamfers of a body, however they were made, a file's as well as one of ours: each as the stretches it is cut as,
 * one alone ([ChamferMoves.chamferOf]) or several that turn round corners ([ChamferChains]).
 */
object Chamfers {
    /**
     * Every chamfer of [body]. Of two faces that each lie between the other and a third, as a chamfer and the face it
     * leaves narrower, only the one whose sharp edge lies nearer is a chamfer; neither where both lie as near, as the
     * faces round a prism do.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): List<List<Chamfer>> {
        val found = body.faces.filter { it.surface is Plane || it.surface is Cone }.fold(emptyList<List<Chamfer>>()) { found, face ->
            if (found.any { cut -> cut.any { face.name in it.faces } }) {
                found
            } else {
                val cut = ChamferMoves.chamferOf(body, face.name, tolerance)?.let(::listOf)
                    ?: ChamferChains.stretchesOf(body, face.name, tolerance)
                cut?.let { found + listOf(it) } ?: found
            }
        }
        val fine = tolerance.over(body)
        return found.filter { cut ->
            found.none { other -> other !== cut && besideEachOther(cut, other) && sizeOf(other) <= sizeOf(cut) + fine.linear }
        }
    }

    private fun sizeOf(cut: List<Chamfer>): Double = cut.maxOf { maxOf(it.distances.first, it.distances.second) }

    private fun besideEachOther(a: List<Chamfer>, b: List<Chamfer>): Boolean {
        val faces = { cut: List<Chamfer> -> cut.flatMapTo(HashSet()) { it.faces } }
        val sides = { cut: List<Chamfer> -> cut.flatMapTo(HashSet()) { it.first + it.second } }
        return sides(a).any { it in faces(b) } && sides(b).any { it in faces(a) }
    }
}
