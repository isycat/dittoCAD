package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionPick

/**
 * Where [datum] stands among [linkable]: midway between the places it lies between, found again where edits took them
 * (regression case 532), or [along] that portion of the way from the first to the second; a failure where one is not there now.
 */
internal fun pointBetween(datum: ConstructionPick.Between, linkable: Map<BodyId, Body>, along: Double? = null): DatumGeometry.Point {
    // Part way along one edge, the share of its length typed; part way between two places, the share of the way.
    val ends = datum.ends.singleOrNull().let { end ->
        if (along != null && end is Anchor.OnEdge) listOf(end.copy(along = along)) else datum.ends
    }
    val points = ends.map { end ->
        end.point(linkable) ?: throw FeatureFailure(
            Problem(
                "a place it lies between is not there now",
                remedy = "bring it back, or unlink the point to keep it where it last lay",
            ),
        )
    }
    if (along != null && points.size == 2) return DatumGeometry.Point(points[0] + (points[1] - points[0]) * along)
    return DatumGeometry.Point(points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble())
}

/**
 * Where [datum] stands among [linkable]: at the centroid of its faces taken together, by area, each in all the pieces
 * later features split it into; a failure where one is not there now, or they bound no area.
 */
fun pointAtCentroid(datum: ConstructionPick.Centroid, linkable: Map<BodyId, Body>): DatumGeometry.Point {
    val links = datum.faces.distinct()
    if (links.any { link -> link.facesStanding(linkable)?.first.isNullOrEmpty() }) {
        throw FeatureFailure(
            Problem(
                "a face it is the centroid of is not there now",
                remedy = "bring it back, or unlink the point to keep it where it last lay",
            ),
        )
    }
    // Each face read where its solid stands, its moment carried into the part: nothing laid out.
    val centroid = centroidStanding(links, linkable) ?: throw FeatureFailure(Problem("the faces it is the centroid of bound no area"))
    return DatumGeometry.Point(centroid)
}
