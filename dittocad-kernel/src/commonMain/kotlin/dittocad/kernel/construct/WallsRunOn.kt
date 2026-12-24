package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnRound
import dittocad.kernel.geometry.wallLainOn
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.interiorPoints

/**
 * [move], with each face beside one it moves taken as the cylinder or the cone its B-spline follows, where it follows
 * one within the finest size kept ([wallsBeside]). A file writes such a wall as a B-spline, and
 * past its border a B-spline is only its slope carried straight on: a corner the move slides along the wall past that
 * border then lies off it. Taken as the wall it stands for, the face runs on truly. Faces the move itself gives a
 * surface keep that one; so do faces that follow no wall.
 */
internal class WallsRunOn private constructor(private val move: SurfaceMove, private val walls: Map<FaceName, Pair<Surface, Boolean>>) :
    SurfaceMove by move {
    override fun surfaceOf(face: Face): Surface = walls[face.name]?.first ?: move.surfaceOf(face)

    override fun forwardOf(face: Face): Boolean = walls[face.name]?.second ?: move.forwardOf(face)

    companion object {
        /** [move] with the walls beside the faces called [moved] run on, or null where none of those follows a wall. */
        fun of(body: Body, moved: Set<FaceName>, move: SurfaceMove): SurfaceMove? =
            wallsBeside(body, moved).takeIf { it.isNotEmpty() }?.let { WallsRunOn(move, it) }

        /**
         * [move] with the walls beside the faces called [moved] run on round as the cylinders they follow
         * ([BSplineSurface.runOnRound]), or null where none does. Each stays the file's own surface where it was, so its
         * corners away from the move stay where they are; on the cylinder itself they slide along the edge of a face
         * beyond that runs smoothly into it.
         */
        fun round(body: Body, moved: Set<FaceName>, move: SurfaceMove, tolerance: Tolerance): SurfaceMove? =
            wallsBeside(body, moved).mapNotNull { (name, wall) ->
                val (face, cylinder) = body.faceNamed(name) to (wall.first as? Cylinder)
                val spline = face?.surface as? BSplineSurface
                if (spline == null || cylinder == null) return@mapNotNull null
                spline.runOnRound(cylinder, tolerance)?.let { name to (it to face.forward) }
            }.toMap().takeIf { it.isNotEmpty() }?.let { WallsRunOn(move, it) }
    }
}

/**
 * The wall each B-spline face of [body] beside the faces called [moved] follows, by its name, with whether the face
 * holds the body on the wall's own side: the wall's normal may point the other way than the spline's. A wall is one
 * the spline follows within [LOOSEST_FIT], the finest size kept: nearer than that, the file's spline and the wall are
 * one surface to everything else the kernel does with the file. It is gauged at a few places of the spline, so between
 * them it may lie [FIT_MARGIN] times as far, as an edge may from its faces.
 */
internal fun wallsBeside(body: Body, moved: Set<FaceName>): Map<FaceName, Pair<Surface, Boolean>> {
    return body.facesBeside(moved).mapNotNull { face ->
        val spline = face.surface as? BSplineSurface ?: return@mapNotNull null
        val wall = spline.wallLainOn(LOOSEST_FIT, LOOSEST_FIT * FIT_MARGIN) ?: return@mapNotNull null
        val at = face.interiorPoints().firstOrNull() ?: return@mapNotNull null
        val alike = (wall.normal(wall.parameters(at)) dot spline.normal(spline.parameters(at))) > 0.0
        face.name to (wall to (face.forward == alike))
    }.toMap()
}

/** The faces of this body that share an edge with one called [moved], but for those. */
private fun Body.facesBeside(moved: Set<FaceName>): List<Face> {
    val users = facesOf
    return faces.filter { it.name in moved }.flatMap { face -> face.edges.flatMap { users[it].orEmpty() } }
        .distinct().filter { it.name !in moved }
}
