package dittocad.model.evaluation

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction

/**
 * Where [datum] lies among [linkable]: the line through its two places, or the plane through its three, found again
 * where edits took them; a failure where one is not there now, or where they fix no line or plane. [linear] is how near
 * two places, or three on one line, count as one.
 */
internal fun throughPlaces(datum: Datum.Through, linkable: Map<BodyId, Body>, linear: Double): DatumGeometry {
    val points = datum.places.map { place ->
        place.point(linkable) ?: refused(
            "a place it runs through, on ${place.faces.joinToString(" and ") { it.made }}, is not there now",
            "bring it back, or unlink it to keep it where it last lay",
        )
    }
    val origin = points.first()
    val along = points[1] - origin
    if (along.length <= linear) refused("two places it runs through are one", "pick places apart")
    if (!datum.planar) {
        return when (datum.runs) {
            Direction.BOTH -> DatumGeometry.Line(origin, along.normalized())
            Direction.ALONG -> DatumGeometry.Line(origin, along.normalized(), ray = true)
            Direction.AGAINST -> DatumGeometry.Line(origin, -along.normalized(), ray = true)
        }
    }
    val normal = along cross (points[2] - origin)
    if (normal.length <= linear * maxOf(along.length, (points[2] - origin).length, 1.0)) {
        refused("its three places lie on one line, so they fix no plane", "pick a place off the line")
    }
    val x = along.normalized()
    return DatumGeometry.Plane(Frame(origin, x, normal.normalized() cross x))
}

// Fails placing a line or plane through places, saying [why] and what [remedy] would place it.
private fun refused(why: String, remedy: String): Nothing = throw FeatureFailure(Problem(why, remedy = remedy))

/** [geometry] where a line or plane through places last lay, fixed there: what it becomes unlinked. */
internal fun fixedThrough(geometry: DatumGeometry): Datum? = when (geometry) {
    // A ray keeps its start and the way it runs.
    is DatumGeometry.Line -> Datum.FixedLine(
        geometry.origin.listed(),
        geometry.direction.listed(),
        if (geometry.ray) Direction.ALONG else Direction.BOTH,
    )
    is DatumGeometry.Plane -> geometry.frame.let { frame ->
        val points = listOf(frame.origin, frame.origin + frame.x, frame.origin + frame.y)
        Datum.ThroughPoints(points.map { point -> point.listed().map { "$it mm" } })
    }
    is DatumGeometry.Point -> null
}

private fun Vec3.listed() = listOf(x, y, z)
