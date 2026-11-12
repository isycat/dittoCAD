package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchPlane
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

    /** The line the selection of [session] places, as a [ray] from its point or both ways: along an edge, through a point, else the Z axis. */
    fun lineFrom(session: Session, ray: Boolean): Datum.Line {
        val line = (session.pickedEdge()?.let(::lineAlong) ?: session.pickedPoints().singleOrNull()?.let(::lineThrough)) as? Datum.Line
            ?: Datum.Line()
        return if (ray) line.copy(runs = Direction.ALONG) else line
    }

    /** The plane the selection of [session] places: on a flat face, through three points, else the XY plane. */
    fun planeFrom(session: Session): Datum = session.pickedFace()?.let(::planeOn) ?: planeThrough(session.pickedPoints()) ?: Datum.Plane()

    /**
     * The middle of what [session] has picked, where it has one: two corners' midpoint, more corners' average, one round
     * face's centre, faces' centroid. Null for anything else, as a single corner, which [pointAt] places.
     */
    fun centreOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Vertices -> picked.vertices.map { it.vertex.position }.takeIf { it.size > 1 }?.let { points ->
            points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
        }
        is Selection.Faces -> picked.faces.singleOrNull()?.let(::roundOf)?.centre ?: centroidOf(picked.faces)
        else -> null
    }

    /** The point the selection of [session] places: at a corner picked, else the origin. */
    fun pointFrom(session: Session): Datum = session.pickedPoints().singleOrNull()?.let(::pointAt) ?: Datum.Point()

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
