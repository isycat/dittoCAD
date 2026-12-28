// It names picks to the part's features where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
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
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAt
import dittocad.viewport.inPart
import dittocad.viewport.partAlong
import dittocad.viewport.partOf
import kotlin.math.abs

/**
 * Construction planes and lines placed from what is picked (regression case 27): a plane on a flat face, a plane through
 * three points, a line along a straight edge, a line through a point. One through corners or along an edge is linked
 * to them and follows them; the rest are placed by numbers read off the geometry as it is now, written to four places
 * of a millimetre, and do not follow the geometry after.
 */
internal object ConstructionPicks {
    /**
     * The plane [face] lies in: one of the model's planes through a corner of it where it is square to an axis, so its
     * numbers are those of a corner; otherwise the plane through its corner and a step along each of its own axes.
     */
    fun planeOn(face: FaceKey): ConstructionPick? {
        // Written in the part's own frame, where its solid's face is carried.
        val plane = face.face.surface as? Plane ?: return null
        val corner = face.partOf(face.face.edges.firstOrNull()?.startVertex?.position ?: plane.frame.origin)
        val (x, y, z) = Triple(face.partAlong(plane.frame.x), face.partAlong(plane.frame.y), face.partAlong(plane.frame.z))
        return parallelTo(z)?.let { Datum.Plane(it, written(corner)) }
            ?: ConstructionPick.ThroughPoints(listOf(corner, corner + x * STEP, corner + y * STEP).map(::written))
    }

    /** The plane through [points], three of them not on one line; null otherwise. */
    fun planeThrough(points: List<Vec3>): ConstructionPick? {
        if (points.size != THREE) return null
        val (a, b, c) = points
        val normal = (b - a) cross (c - a)
        if (normal.length <= ON_ONE_LINE * maxOf((b - a).length, (c - a).length, 1.0)) return null
        return ConstructionPick.ThroughPoints(points.map(::written))
    }

    /** The line along straight [edge] from its start, in whatever direction it runs, running as [runs] says. */
    fun lineAlong(edge: dittocad.kernel.topology.Edge, runs: Direction = Direction.BOTH): ConstructionPick? {
        if (edge.curve !is Line) return null
        return lineAt(edge.startVertex.position, edge.endVertex.position - edge.startVertex.position, runs)
    }

    /** The line through [point] along Z, running both ways; its axis is chosen in the inspector. */
    fun lineThrough(point: Vec3): ConstructionPick = Datum.Line(Axis.Z, written(point), Direction.BOTH)

    /** A point at [point]. */
    fun pointAt(point: Vec3): ConstructionPick = Datum.Point(written(point))

    /** The point midway between the two points [session] has picked, or along the one straight edge it has; null otherwise. */
    fun midpointOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Edges -> picked.edges.singleOrNull()?.let(session.view.shown::asDrawn)?.takeIf { it.analytic is Line }?.let {
            (it.startPosition + it.endPosition) / 2.0
        }
        else -> session.constructionInputs().takeIf { it.only(points = 2) }?.points?.let { (a, b) -> (a + b) / 2.0 }
    }

    /** The centre of the one round face or circle or arc edge [session] has picked; null otherwise. */
    fun centreOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Faces -> picked.faces.singleOrNull()?.let { face ->
            roundOf(face)?.centre?.let(session.view.shown.asDrawn(face)::drawnAt)
        }
        is Selection.Edges -> picked.edges.singleOrNull()?.let { edge ->
            (session.view.shown.asDrawn(edge).analytic as? Circle)?.frame?.origin
        }
        else -> null
    }

    /**
     * The centroid of the three or more points [session] has picked, or of the faces, by area, or of picks of different
     * kinds together ([mixedCentroidOf]); null otherwise.
     */
    fun centroidOf(session: Session): Vec3? = when (val picked = session.view.selection) {
        is Selection.Faces -> picked.faces.takeIf { faces ->
            faces.size > 1 || !isRound(faces.single())
        }?.let { faces -> drawnCentroidOf(faces.map(session.view.shown::asDrawn)) }
        else -> pointsCentroidOf(session) ?: mixedCentroidOf(session)
    }

    /** The mean of three or more points picked, and nothing else; null otherwise. */
    internal fun pointsCentroidOf(session: Session): Vec3? =
        session.constructionInputs().takeIf { it.others == 0 && it.lines.isEmpty() && it.planes.isEmpty() }?.points
            ?.takeIf { it.size >= THREE }?.let { points -> points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble() }

    /**
     * Of faces, edges and points picked together, two kinds or more, the mean of one place for each pick, each counting
     * once: a face at its centroid by area, an edge at its middle, a corner or construction point where it is. A default
     * the owner may overrule (implementation plan §7); null where only one kind is picked, or a line or plane with them.
     */
    private fun mixedCentroidOf(session: Session): Vec3? {
        val picks = session.view.selection.picks
        val datums = session.pickedDatums().map { session.evaluation.datums[it] }
        val scene = session.view.shown
        val points = picks.vertices.map { scene.asDrawn(it).position } + datums.filterIsInstance<DatumGeometry.Point>().map { it.at }
        val kinds = listOf(picks.faces, picks.edges, points).count { it.isNotEmpty() }
        if (kinds < 2 || datums.any { it !is DatumGeometry.Point }) return null
        val faces = picks.faces.map { face -> drawnCentroidOf(listOf(scene.asDrawn(face))) ?: return null }
        val edges = picks.edges.map { key -> scene.asDrawn(key).let { it.pointAt((it.start + it.end) / 2.0) } }
        val places = faces + edges + points
        return places.fold(Vec3.ZERO, Vec3::plus) / places.size.toDouble()
    }

    /**
     * The line where the two planes [session] has picked meet, flat faces and construction planes in any mix and order,
     * running both ways, along any direction; null where two planes are not all that is picked,
     * or they are parallel.
     */
    fun lineWhereMeet(session: Session): ConstructionPick? =
        session.constructionInputs().takeIf { it.only(planes = 2) }?.planes?.let { (a, b) -> meeting(a, b) }

    // The line where the planes of [a] and [b] meet, along any direction; null where they are parallel.
    private fun meeting(a: Frame, b: Frame): ConstructionPick? {
        val (na, nb) = a.z.normalized() to b.z.normalized()
        val along = na cross nb
        val square = along dot along
        if (square <= ON_ONE_LINE) return null
        val point = ((nb * (na dot a.origin) - na * (nb dot b.origin)) cross along) / square
        return lineAt(point, along, Direction.BOTH)
    }

    // How far, in millimetres, a slanted face's second and third points lie from its corner; how near a line three
    // points lie on it, as a share of their spread.
    private const val STEP = 10.0
    private const val ON_ONE_LINE = 1e-9
    private const val THREE = 3
}

/**
 * Runs extrusion [feature] up to the plane of [face], mirrors or cuts [feature] in it, or drafts [feature] about it,
 * linked to the face by how it was made so it follows the face; a face that is not flat has no plane, and one of a tool volume is no body's to follow: either
 * changes nothing.
 */
fun Session.facePicked(feature: FeatureId, face: FaceKey) {
    if (replacedWith(feature, face)) return
    part.featureOrNull(feature)?.definition.let {
        if (it is PatternFeature || it is RevolveFeature || part.featureOrNull(feature)?.rotationsHeld?.isNotEmpty() == true) {
            return roundFacePicked(feature, face)
        }
    }
    if (!face.isOn(Plane::class) || toolOf(face.body) != null) return
    val link = linkTo(BodyId(face.body), face.name)
    update(feature) { current ->
        when (val definition = current.definition) {
            is ExtrudeFeature -> current.copy(definition = definition.copy(extent = Extent.UpToFace(link)))
            is MirrorFeature -> current.copy(definition = definition.copy(plane = PlaneReference.Face(link)))
            is PlaneCutFeature -> current.copy(definition = definition.copy(plane = PlaneReference.Face(link)))
            is DraftFeature -> current.copy(definition = definition.copy(plane = PlaneReference.Face(link)))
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

internal fun Session.pickedPoints(): List<Vec3> = (view.selection as? Selection.Vertices)?.vertices?.map { it.inPart() }.orEmpty()

/** The line through [point] along [direction], running as [runs] says: by its axis where it runs along one, else fixed by numbers. */
internal fun lineAt(point: Vec3, direction: Vec3, runs: Direction): ConstructionPick {
    val unit = direction.normalized()
    return axisAlong(unit)?.let { axis ->
        val against = listOf(unit.x, unit.y, unit.z)[axis.ordinal] < 0
        Datum.Line(axis, written(point), if (runs == Direction.ALONG && against) Direction.AGAINST else runs)
    } ?: ConstructionPick.FixedLine(listOf(point.x, point.y, point.z), listOf(unit.x, unit.y, unit.z), runs)
}

/** The plane through [point] square to [normal]: one of the model's planes where it is square to an axis. */
internal fun planeWithNormal(point: Vec3, normal: Vec3): ConstructionPick? {
    if (normal.length <= ALONG) return null
    val unit = normal.normalized()
    parallelTo(unit)?.let { return Datum.Plane(it, written(point)) }
    val across = (if (abs(unit.x) < ACROSS) Vec3.X else Vec3(0.0, 1.0, 0.0)).let { (it - unit * (it dot unit)).normalized() }
    val up = unit cross across
    return ConstructionPick.ThroughPoints(listOf(point, point + across * STEP_ACROSS, point + up * STEP_ACROSS).map(::written))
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
private fun written(point: Vec3): List<String> = listOf(point.x, point.y, point.z).map { Units.written.length(if (it == 0.0) 0.0 else it) }

// How near an axis a direction runs along it, and how long a direction is to run anywhere; how near an axis a direction
// runs, as a cosine, before another axis is taken to lie across it; how far, in millimetres, a plane's second and third
// points lie from its first.
private const val ALONG = 1e-9
private const val ACROSS = 0.9
private const val STEP_ACROSS = 10.0
