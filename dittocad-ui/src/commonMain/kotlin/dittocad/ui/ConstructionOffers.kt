package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.model.evaluation.DatumGeometry

/**
 * Whether a construction way places something from what is picked, said without measuring a face: the action bar asks
 * every way at every pick, and a B-spline face's centroid measured for it was 100 MB of a cup's pick (FaceMeasuresTest).
 */
internal object ConstructionOffers {
    /** Whether [ConstructionPicks.centreOf] has a centre for what [session] has picked, without measuring a face for it. */
    fun centreOffered(session: Session): Boolean = when (val picked = session.view.selection) {
        is Selection.Faces -> picked.faces.singleOrNull()?.let(::isRound) == true
        is Selection.Edges -> picked.edges.singleOrNull()?.isAlong(Circle::class) == true
        else -> false
    }

    /**
     * Whether [ConstructionPicks.centroidOf] has a centroid for what [session] has picked, without measuring the faces for it: picked faces
     * are taken to bound some area.
     */
    fun centroidOffered(session: Session): Boolean = when (val picked = session.view.selection) {
        is Selection.Faces -> picked.faces.size > 1 || !isRound(picked.faces.single())
        else -> ConstructionPicks.pointsCentroidOf(session) != null || mixedKinds(session)
    }

    // Whether picks of two kinds or more are together, with no line or plane: what ConstructionPicks takes the mean of.
    private fun mixedKinds(session: Session): Boolean {
        val picks = session.view.selection.picks
        val datums = session.pickedDatums().map { session.evaluation.datums[it] }
        val points = picks.vertices.isNotEmpty() || datums.any { it is DatumGeometry.Point }
        return listOf(picks.faces.isNotEmpty(), picks.edges.isNotEmpty(), points).count { it } >= 2 &&
            datums.all { it is DatumGeometry.Point }
    }
}
