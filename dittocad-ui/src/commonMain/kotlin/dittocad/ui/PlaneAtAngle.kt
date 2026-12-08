// It makes a plane about an edge where the edge's solid stands, where the plane is written ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.SketchPoints
import dittocad.model.evaluation.Tie
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.facingWay
import dittocad.model.evaluation.laidOutView
import dittocad.viewport.EdgeKey
import dittocad.viewport.InPart
import dittocad.viewport.partAlong
import dittocad.viewport.partOf
import kotlin.math.abs

/**
 * Plane at angle about line (report 614): a plane through the straight edge or construction line
 * picked, turned about it from a plane through it that the user can see. About an edge, the angle is measured from a
 * flat face the edge bounds, positive out of the volume, so 0° lies on the face and 90° stands square to it; about a
 * construction line, from the model's plane that holds it nearest square to it.
 */
internal object PlaneAtAngle {
    /** The plane at [START] about the one straight line picked; null where one straight line is not all that is picked. */
    fun of(session: Session): Datum? = session.aboutPicked()?.datum

    /**
     * The link parts the plane at an angle is tied with (CON-08; Model: links): located on its line, facing the plane it
     * is measured from turned about the line by the link's angle, and on an edge its x axis aimed along the edge. Null
     * where a pick is one no link names.
     */
    fun ties(session: Session): List<Tie>? = session.aboutPicked()?.let { about ->
        val line = about.line ?: return null
        listOfNotNull(
            Tie(listOf(HandleNames.FACING), Anchor.Turned(session.active, about.reference ?: return null, line), about.datum.angle),
            about.aim?.let { Tie(listOf(HandleNames.AIMING), it) },
            Tie(HandleNames.LOCATION, line),
        )
    }

    /**
     * The line through the one point picked square to the one straight line picked with it (owner, 2026-11-18): off the
     * line, towards the point, from the point at 0; on it, at 0 along the face the edge bounds or the model's plane
     * that holds the line, its angle about the line open to type, or dragged by a ring, either way.
     */
    fun lineNormal(session: Session): Datum? = session.normalPicked()?.first

    /**
     * The link parts the line normal to a line is tied with: located at the point; off the line, facing the way from the
     * line to the point square to it; on it, facing the line in the plane it is measured from, turned about the line by
     * the link's angle.
     */
    fun lineNormalTies(session: Session): List<Tie>? = session.normalPicked()?.let { (datum, about) ->
        val line = about.line ?: return null
        val point = session.pickedPlaces().points.singleOrNull() ?: return null
        val (from, angle) = about.reference?.let { Anchor.Square(session.active, listOf(it, line)) to datum.angle }
            ?: (Anchor.Between(session.active, listOf(line, point)) to "")
        listOf(Tie(listOf(HandleNames.FACING), Anchor.Turned(session.active, from, line), angle), Tie(HandleNames.LOCATION, point))
    }

    /** What the heads-up place says as [datum] is made by the way named [title]: what its angle is measured from. */
    fun says(title: String, datum: Datum): String = (datum as? Datum.AtAngle)?.let { Language.spoken.from2(title, it.reference) } ?: title

    /**
     * The ring that turns [datum] about its line, dragged round it to set its angle, as the move tool's rings turn; none
     * where its angle does not evaluate or a formula sets it.
     */
    fun ringOf(datum: Datum.AtAngle, parameters: Map<String, Quantity>): Handle? {
        val (point, direction) = listOf(datum.point, datum.direction).map { (x, y, z) -> Vec3(x, y, z) }
        return ringAbout(point, direction, datum.angle, parameters)
    }

    /**
     * The ring that turns [feature] about the line its facing is turned about, dragged round it to set that link's angle,
     * at its origin; none where it has no such link or its angle does not evaluate.
     */
    fun ringOf(session: Session, feature: FeatureId): Handle? {
        val link = session.document.leadingLink(session.active, feature) ?: return null
        val about = (link.to as? Anchor.Turned)?.about ?: return null
        val evaluation = session.evaluation
        val axis = about.facingWay(evaluation.bodies.laidOutView(), evaluation.datums, SketchPoints.of(evaluation.sketches)) ?: return null
        val at = when (val made = evaluation.datums[feature]) {
            is DatumGeometry.Plane -> made.frame.origin
            is DatumGeometry.Line -> made.origin
            else -> return null
        }
        return ringAbout(at, axis, link.offset, evaluation.parameters.inScope)
    }

    private fun ringAbout(point: Vec3, direction: Vec3, angle: String, parameters: Map<String, Quantity>): Handle? {
        val term = numberTermOf(Target.Size(SizeField.ANGLE), angle, parameters, RADIANS_PER_DEGREE, Dimension.ANGLE) ?: return null
        return Handle(
            HandleName.ANGLE,
            point,
            direction.normalized(),
            0.0,
            Moves.Numbers(listOf(term.copy(writing = ::startingAngle))),
            free = true,
            gizmoAxis = ALONG_ITS_NORMAL,
            says = { startingAngle(term.value + it * RADIANS_PER_DEGREE) },
            ring = true,
        )
    }

    /** About the one straight line picked: from a flat face where it is an edge one bounds, else from the model's plane. */
    private fun Session.aboutPicked(): About? {
        if (!constructionInputs().only(lines = 1)) return null
        val edge = view.selection.rows.flatMap { it.picks.edges }.singleOrNull()
        val line = constructionInputs().lines.single()
        val named = edge?.let { edgeLine(it, line.direction) } ?: pickedPlaces().lines.single()
        return edge?.let { aboutEdge(it) } ?: aboutLine(line.origin, line.direction, named)
    }

    /** The line normal to the line picked through the point picked, and what it is turned about. */
    private fun Session.normalPicked(): Pair<Datum.AtAngle, About>? {
        val inputs = constructionInputs().takeIf { it.only(points = 1, lines = 1) } ?: return null
        val (line, point) = inputs.lines.single() to inputs.points.single()
        val along = line.direction.normalized()
        val foot = line.origin + along * ((point - line.origin) dot along)
        val toward = point - foot
        val edge = view.selection.rows.flatMap { it.picks.edges }.singleOrNull()
        val lineAnchor = edge?.let { edgeLine(it, along) } ?: pickedPlaces().lines.singleOrNull()
        if (toward.length > NEAR_POINT) {
            val off = datum(foot, along, toward.normalized(), Language.spoken.thePoint(), LINE_START).copy(line = true)
            return off to About(off, lineAnchor, null, null)
        }
        val about = edge?.let { aboutEdge(it) } ?: aboutLine(foot, along, lineAnchor)
        return about.datum.copy(point = listOf(foot.x, foot.y, foot.z), angle = LINE_START, line = true) to about
    }

    /** About straight [edge]: from a flat face it bounds, its middle the line's point, turned out of the volume as the angle grows. */
    private fun Session.aboutEdge(edge: EdgeKey): About? {
        if (!edge.isAlong(Line::class)) return null
        val (start, end) = edge.edge.startVertex.position to edge.edge.endVertex.position
        val along = (end - start).normalized()
        val middle = (start + end) / 2.0
        val face = view.shown.body(edge.body)?.body?.faces
            ?.firstOrNull { it.name in edge.faces && it.surface is Plane } ?: return null
        val out = face.normalAt(middle)
        // Into the face from the edge: square to the edge, towards its corners' middle, which lies inside a flat face's rim.
        val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val inward = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.toDouble() - middle
        val across = (inward - along * (inward dot along)).takeIf { it.length > NEAR } ?: (out cross along)
        val from = across.normalized()
        val direction = if (((along cross from) dot out) < 0) -along else along
        val line = edgeLine(edge, direction)
        val bodies = evaluation.bodies
        // Worked out where the edge's solid stands; written in the part's own frame.
        val reference = bodies[BodyId(edge.body)]?.solid?.faceOfName(face.name)
            ?.let { facePointAt(active, BodyId(edge.body), it, edge.partOf(middle), bodies.laidOutView()) }
        val written =
            datum(
                edge.partOf(middle),
                edge.partAlong(direction),
                edge.partAlong(from),
                Language.spoken.theFace2(Names.ofFace(part, face.name.value)),
            )
        return About(written, line, reference, line?.ends?.last())
    }

    /** Straight [edge] as a line between its corners, running along [way]; null where a corner is not one a link names. */
    private fun Session.edgeLine(edge: EdgeKey, way: Vec3): Anchor.Between? {
        val bodies = evaluation.bodies
        val (start, end) = listOf(edge.edge.startVertex.position, edge.edge.endVertex.position).map {
            cornerAt(active, BodyId(edge.body), edge.partOf(it), bodies.laidOutView()) ?: return null
        }
        val forward = ((edge.edge.endVertex.position - edge.edge.startVertex.position) dot way) > 0.0
        return Anchor.Between(active, if (forward) listOf(start, end) else listOf(end, start))
    }

    /**
     * About a construction line through [point] along [direction], [line] where a link names it: from the plane through
     * it facing the model's axis most square to it (Z, then Y, then X where two are as square), which is the model's
     * plane that holds the line where it runs along an axis.
     */
    private fun Session.aboutLine(point: Vec3, direction: Vec3, line: Anchor?): About {
        val along = direction.normalized()
        val (axis, plane) = SQUARE.minBy { (axis, _) -> abs(axis dot along) }
        val zero = (axis - along * (axis dot along)).normalized()
        val principal = SQUARE.any { (it, _) -> abs(abs(it dot along) - 1) <= NEAR }
        val reference = if (principal) "${plane.name} plane" else Language.spoken.thePlaneThroughItNearestThe(plane.name)
        val from = Anchor.OnPlane(active, plane, listOf(point.x, point.y, point.z))
        return About(datum(point, along, zero cross along, reference), line, from, null)
    }

    private fun datum(point: Vec3, direction: Vec3, from: Vec3, reference: String, angle: String = START) = Datum.AtAngle(
        listOf(point.x, point.y, point.z),
        listOf(direction.x, direction.y, direction.z),
        listOf(from.x, from.y, from.z),
        angle,
        reference,
    )

    // The angle a plane is made at, open to type over at once; how short a length is to be none.
    val START: String get() = Language.spoken.t45Deg2()
    val LINE_START: String get() = Language.spoken.t0Deg2()
    private const val NEAR = 1e-9

    // How far, in millimetres, a point stands from a line to be off it.
    private const val NEAR_POINT = 1e-6

    // The model's axes, each with the plane it is square to, the most square to a line first where two are as square.
    private val SQUARE = listOf(Vec3.Z to SketchPlane.XY, Vec3.Y to SketchPlane.XZ, Vec3.X to SketchPlane.YZ)
}

/**
 * A plane or a line at an angle about a line picked: [datum], numbers read off the picks; the [line], the [reference]
 * whose way it is turned from and the place its x axis is [aim]ed at, each as a link names it, null where none does.
 */
private class About(val datum: Datum.AtAngle, val line: Anchor?, val reference: Anchor?, val aim: Anchor?)
