package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Datum

/**
 * Where [datum] stands among [linkable]: midway between the places it lies between, found again where edits took them
 * (owner report 532); a failure where one is not there now.
 */
internal fun pointBetween(datum: Datum.Between, linkable: Map<BodyId, Body>): DatumGeometry.Point {
    val points = datum.ends.map { end ->
        end.point(linkable) ?: throw FeatureFailure(
            Problem(
                "a place it lies between, on ${end.faces.joinToString(" and ") { it.made }}, is not there now",
                remedy = "bring it back, or unlink the point to keep it where it last lay",
            ),
        )
    }
    return DatumGeometry.Point(points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble())
}
