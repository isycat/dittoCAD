package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey
import kotlin.math.abs

/**
 * Construction planes and lines placed from what is picked (owner report 27): a plane on a flat face, a plane through
 * three points, a line along a straight edge, a line through a point. Each is placed by numbers read off the geometry
 * as it is now, written to four places of a millimetre; it does not follow the geometry after.
 */
internal object ConstructionPicks {
    /**
     * The plane [face] lies in: one of the model's planes through a corner of it where it is square to an axis, so its
     * numbers are those of a corner; otherwise the plane through its corner and a step along each of its own axes.
     */
    fun planeOn(face: FaceKey): Datum? {
        val plane = face.face.surface as? Plane ?: return null
        val corner = face.face.edges.firstOrNull()?.startVertex?.position ?: plane.frame.origin
        val frame = plane.frame
        return parallelTo(frame.z)?.let { Datum.Plane(it, written(corner)) }
            ?: Datum.ThroughPoints(listOf(corner, corner + frame.x * STEP, corner + frame.y * STEP).map(::written))
    }

    /** The plane through [points], three of them not on one line; null otherwise. */
    fun planeThrough(points: List<Vec3>): Datum? {
        if (points.size != THREE) return null
        val (a, b, c) = points
        val normal = (b - a) cross (c - a)
        if (normal.length <= ON_ONE_LINE * maxOf((b - a).length, (c - a).length, 1.0)) return null
        return Datum.ThroughPoints(points.map(::written))
    }

    /** The line along straight [edge], running both ways from its start, where it runs along one of the model's axes. */
    fun lineAlong(edge: dittocad.kernel.topology.Edge): Datum? {
        if (edge.curve !is Line) return null
        val (start, end) = edge.startVertex.position to edge.endVertex.position
        val axis = axisAlong(end - start) ?: return null
        return Datum.Line(axis, written(start), Direction.BOTH)
    }

    /** The line through [point] along Z, running both ways; its axis is chosen in the inspector. */
    fun lineThrough(point: Vec3): Datum = Datum.Line(Axis.Z, written(point), Direction.BOTH)

    /** A point at [point]. */
    fun pointAt(point: Vec3): Datum = Datum.Point(written(point))

    /** The point midway between the two corners [session] has picked, or along the one straight edge it has; null otherwise. */
    fun midpointOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Vertices -> picked.vertices.takeIf { it.size == 2 }?.let { (a, b) -> (a.vertex.position + b.vertex.position) / 2.0 }
        is Selection.Edges -> picked.edges.singleOrNull()?.edge?.takeIf { it.curve is Line }?.let {
            (it.startVertex.position + it.endVertex.position) / 2.0
        }
        else -> null
    }

    /** The centre of the one round face or circle or arc edge [session] has picked; null otherwise. */
    fun centreOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Faces -> picked.faces.singleOrNull()?.let(::roundOf)?.centre
        is Selection.Edges -> (picked.edges.singleOrNull()?.edge?.curve as? Circle)?.frame?.origin
        else -> null
    }

    /** The centroid of the three or more corners [session] has picked, or of the faces, by area; null otherwise. */
    fun centroidOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Vertices -> picked.vertices.map { it.vertex.position }.takeIf { it.size >= THREE }?.let { points ->
            points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
        }
        is Selection.Faces -> picked.faces.takeIf { faces ->
            faces.size > 1 || faces.single().let(::roundOf) == null
        }?.let { faces -> dittocad.ui.centroidOf(faces) }
        else -> null
    }

    /**
     * The line where the two planes [session] has picked meet, flat faces and construction planes in any mix and order,
     * running both ways, along any direction; null where two planes are not all that is picked,
     * or they are parallel.
     */
    fun lineWhereMeet(session: Session): Datum? = planesPicked(session)?.takeIf { it.size == 2 }?.let { (a, b) -> meeting(a, b) }

    // The frames of the flat faces and construction planes picked, where nothing else is.
    private fun planesPicked(session: Session): List<Frame>? {
        val picks = session.view.selection.picks
        val faces = picks.faces.map { (it.face.surface as? Plane)?.frame }
        val datums = session.pickedDatums().map { (session.evaluation.datums[it] as? DatumGeometry.Plane)?.frame }
        val frames = faces + datums
        return frames.filterNotNull().takeIf { picks.edges.isEmpty() && picks.vertices.isEmpty() && it.size == frames.size }
    }

    // The line where the planes of [a] and [b] meet, along any direction; null where they are parallel.
    private fun meeting(a: Frame, b: Frame): Datum? {
        val (na, nb) = a.z.normalized() to b.z.normalized()
        val along = na cross nb
        val square = along dot along
        if (square <= ON_ONE_LINE) return null
        val point = ((nb * (na dot a.origin) - na * (nb dot b.origin)) cross along) / square
        // Along X, Y or Z, a line placed by its point; slanted, a line fixed along its direction by numbers.
        return axisAlong(along)?.let { Datum.Line(it, written(point), Direction.BOTH) } ?: along.normalized().let { unit ->
            Datum.FixedLine(listOf(point.x, point.y, point.z), listOf(unit.x, unit.y, unit.z))
        }
    }

    /** The model's plane square to [normal], where [normal] runs along an axis. */
    private fun parallelTo(normal: Vec3): SketchPlane? = when (axisAlong(normal)) {
        Axis.Z -> SketchPlane.XY
        Axis.Y -> SketchPlane.XZ
        Axis.X -> SketchPlane.YZ
        null -> null
    }

    /** The model's axis [direction] runs along, either way. */
    private fun axisAlong(direction: Vec3): Axis? {
        val unit = direction.normalized()
        return listOf(Axis.X to unit.x, Axis.Y to unit.y, Axis.Z to unit.z).firstOrNull { abs(abs(it.second) - 1) <= ALONG }?.first
    }

    /** [point]'s coordinates, written as a length each, as a drag writes one. */
    private fun written(point: Vec3): List<String> =
        listOf(point.x, point.y, point.z).map { Units.written.length(if (it == 0.0) 0.0 else it) }

    // How far, in millimetres, a slanted face's second and third points lie from its corner; how near an axis a
    // direction runs along it; how near a line three points lie on it, as a share of their spread.
    private const val STEP = 10.0
    private const val ALONG = 1e-9
    private const val ON_ONE_LINE = 1e-9
    private const val THREE = 3
}

/**
 * Runs extrusion [feature] up to the plane of [face], or mirrors [feature] in it, linked to the face by how it was made
 * so it follows the face; a face that is not flat has no plane, and one of a tool volume is no body's to follow: either
 * changes nothing.
 */
fun Session.facePicked(feature: FeatureId, face: FaceKey) {
    part.featureOrNull(feature)?.definition.let { if (it is PatternFeature || it is RevolveFeature) return roundFacePicked(feature, face) }
    if (face.face.surface !is Plane || toolOf(face.body) != null) return
    val link = linkTo(BodyId(face.body), face.face.name)
    update(feature) { current ->
        when (val definition = current.definition) {
            is ExtrudeFeature -> current.copy(definition = definition.copy(extent = Extent.UpToFace(link)))
            is MirrorFeature -> current.copy(definition = definition.copy(plane = PlaneReference.Face(link)))
            is PlaneCutFeature -> current.copy(definition = definition.copy(plane = PlaneReference.Face(link)))
            is CodeFeature -> view.pickingInput?.let { input ->
                current.copy(
                    definition = definition.copy(
                        inputs =
                        definition.inputs + (input to link),
                    ),
                )
            }
                ?: current
            else -> current
        }
    }
}

/** The one face picked, the one edge picked, and the points of the vertices picked, for construction geometry. */
internal fun Session.pickedFace(): FaceKey? = (view.selection as? Selection.Faces)?.faces?.singleOrNull()

internal fun Session.pickedEdge(): dittocad.kernel.topology.Edge? = (view.selection as? Selection.Edges)?.edges?.singleOrNull()?.edge

internal fun Session.pickedPoints(): List<Vec3> = (view.selection as? Selection.Vertices)?.vertices?.map { it.vertex.position }.orEmpty()
