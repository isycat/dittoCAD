package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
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
     *
     * Each face is read once as a chamfer alone and at most once as a stretch of one, however many faces its strip has
     * ([ChamferChains.stretchesOf]): the work is the faces', counted in [work], not the faces' times their strips'.
     */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT, work: WedgeWork? = null): List<List<Chamfer>> {
        val found = ArrayList<List<Chamfer>>()
        val claimed = LinkedHashSet<FaceName>()
        val stretches = LinkedHashMap<FaceName, Chamfer?>()
        val alone = LinkedHashMap<Face, Chamfer?>()
        body.faces.filter { it.surface is Plane || it.surface is Cone }.forEach { face ->
            if (face.name in claimed) return@forEach
            val (chamfer, stretch) = ChamferMoves.chamferAndStretchOf(body, face.name, tolerance, work)
            stretches[face.name] = stretch
            // Read as a chamfer alone by its name: kept for the face so called ([ChamferMoves.chamferOf]).
            if (body.faceCalled(face.name) === face) alone[face] = chamfer
            // A face that is no stretch of a chamfer leaves its strip none: its strip is not walked, nor its faces read.
            val cut = chamfer?.let(::listOf) ?: stretch?.let { ChamferChains.stretchesOf(body, face.name, tolerance, stretches, work) }
            if (cut != null) {
                found += cut
                cut.forEach { claimed += it.faces }
            }
        }
        body.chamfersRead.of(tolerance) { ChamfersRead() }.remember(alone)
        val fine = tolerance.over(body)
        return found.filter { cut ->
            found.none { other -> other !== cut && besideEachOther(cut, other) && sizeOf(other) <= sizeOf(cut) + fine.linear }
        }
    }

    private fun sizeOf(cut: List<Chamfer>): Double = cut.maxOf { maxOf(it.distances.first, it.distances.second) }

    private fun besideEachOther(a: List<Chamfer>, b: List<Chamfer>): Boolean {
        val faces = { cut: List<Chamfer> -> cut.flatMapTo(LinkedHashSet()) { it.faces } }
        val sides = { cut: List<Chamfer> -> cut.flatMapTo(LinkedHashSet()) { it.first + it.second } }
        return sides(a).any { it in faces(b) } && sides(b).any { it in faces(a) }
    }
}
