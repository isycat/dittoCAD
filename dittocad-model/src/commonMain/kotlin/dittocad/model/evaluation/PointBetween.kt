package dittocad.model.evaluation

import dittocad.kernel.check.areaMoments
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Datum

/**
 * Where [datum] stands among [linkable]: midway between the places it lies between, found again where edits took them
 * (owner report 532), or [along] that portion of the way from the first to the second; a failure where one is not there now.
 */
internal fun pointBetween(datum: Datum.Between, linkable: Map<BodyId, Body>, along: Double? = null): DatumGeometry.Point {
    // Part way along one edge, the share of its length typed; part way between two places, the share of the way.
    val ends = datum.ends.singleOrNull().let { end ->
        if (along != null && end is Anchor.OnEdge) listOf(end.copy(along = along)) else datum.ends
    }
    val points = ends.map { end ->
        end.point(linkable) ?: throw FeatureFailure(
            Problem(
                "a place it lies between, on ${end.faces.joinToString(" and ") { it.made }}, is not there now",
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
fun pointAtCentroid(datum: Datum.Centroid, linkable: Map<BodyId, Body>): DatumGeometry.Point {
    val faces = datum.faces.distinct().flatMap { link ->
        link.faces(linkable).takeIf { it.isNotEmpty() } ?: throw FeatureFailure(
            Problem(
                "the face ${link.made} of ${link.body} it is the centroid of is not there now",
                remedy = "bring it back, or unlink the point to keep it where it last lay",
            ),
        )
    }
    val (area, moment) = faces.map { it.areaMoments() }
        .fold(0.0 to Vec3.ZERO) { (area, moment), (own, ownMoment) -> area + own to moment + ownMoment }
    if (area <= 0.0) throw FeatureFailure(Problem("the faces it is the centroid of bound no area"))
    return DatumGeometry.Point(moment / area)
}
