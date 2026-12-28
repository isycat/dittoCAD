package dittocad.kernel.check

import dittocad.kernel.construct.SMOOTH_NORMALS
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs

/**
 * Lids of no thickness: two faces that turn fully back on each other along an edge they share and lie on each other, with
 * nothing between them. Every edge of such a solid is used twice, and its volume is right, though a pocket is shut that
 * should be open. Two faces that only touch along the edge, as a round running out onto a flat, part away from it and are
 * no lid.
 */
internal object Lids {
    /**
     * The lid [a] and [b], which use [edge] once in each direction, make along it; null where they make none. An edge the
     * solids they were made from, [before], had between the same two surfaces is not asked again: the faces a plate's
     * outline is moved along are made anew, and each hole in them keeps its edge.
     */
    fun at(edge: Edge, a: Face, b: Face, tolerance: Tolerance, before: List<Body>): Finding? {
        if (a === b || before.any { asBefore(it.facesOf[edge], a, b) }) return null
        CheckWork.folds += 1
        val middle = edge.midpoint
        val between = (a.normalAtMiddleOf(edge) + b.normalAtMiddleOf(edge)).length
        if (between > SMOOTH_NORMALS || !lie(a, b, middle, tolerance)) return null
        return Finding("${a.name} and ${b.name} lie on each other with nothing between them", middle, listOf(a.name, b.name))
    }

    private fun asBefore(old: List<Face>?, a: Face, b: Face): Boolean = old != null && old.size == 2 &&
        listOf(a, b).all { face -> old.any { it.surface === face.surface && it.forward == face.forward } }

    private fun lie(a: Face, b: Face, at: Vec3, tolerance: Tolerance): Boolean =
        a.surface.coincidesWith(b.surface, tolerance, at) || liesOn(a, b) || liesOn(b, a)

    /**
     * Whether [face] lies on [other]'s surface as nearly as the model is worked, however loosely its file was written: beside
     * an edge a round touches a wall along, all of a narrow face lies within a file's looseness of the wall, and parts from it.
     */
    private fun liesOn(face: Face, other: Face): Boolean {
        val points = face.interiorPoints()
        val near = points.isNotEmpty() && points.none { abs(other.surface.signedDistance(it)) > Tolerance.DEFAULT.linear }
        return near && rimsLieOn(face, other)
    }

    private fun rimsLieOn(face: Face, other: Face): Boolean {
        val wall = face.surface as? Cylinder ?: return true
        val bore = other.surface as? Cylinder ?: return true
        val axis = wall.frame.z
        val between = (axis cross (bore.frame.origin - wall.frame.origin)) cross axis
        if (between.length == 0.0 || (axis cross bore.frame.z).length > Tolerance.DEFAULT.angular) return true
        // On parallel cylinders the gap reaches its extremes along the line of centres, even across a split rim.
        return face.edges.none { edge ->
            val rim = edge.curve as? Circle ?: return@none false
            (edge.extremes(between.normalized()) + edge.start).any {
                abs(bore.signedDistance(rim.point(it))) > Tolerance.DEFAULT.linear
            }
        }
    }
}
