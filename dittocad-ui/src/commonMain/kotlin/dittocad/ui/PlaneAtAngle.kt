package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.evaluation.Names
import dittocad.viewport.EdgeKey
import kotlin.math.abs

/**
 * Plane at angle about line (report 614): a plane through the straight edge or construction line
 * picked, turned about it from a plane through it that the user can see. About an edge, the angle is measured from a
 * flat face the edge bounds, positive out of the volume, so 0° lies on the face and 90° stands square to it; about a
 * construction line, from the model's plane that holds it nearest square to it.
 */
internal object PlaneAtAngle {
    /** The plane at [START] about the one straight line picked; null where one straight line is not all that is picked. */
    fun of(session: Session): Datum? {
        if (!session.constructionInputs().only(lines = 1)) return null
        val edge = session.view.selection.picks.edges.singleOrNull()
        return edge?.let { session.aboutEdge(it) } ?: session.constructionInputs().lines.single().let { aboutLine(it.origin, it.direction) }
    }

    /**
     * The line through the one point picked square to the one straight line picked with it (owner, 2026-11-18): off the
     * line, towards the point, from the point at 0; on it, at 0 along the face the edge bounds or the model's plane
     * that holds the line, its angle about the line open to type, or dragged by a ring, either way.
     */
    fun lineNormal(session: Session): Datum? {
        val inputs = session.constructionInputs().takeIf { it.only(points = 1, lines = 1) } ?: return null
        val (line, point) = inputs.lines.single() to inputs.points.single()
        val along = line.direction.normalized()
        val foot = line.origin + along * ((point - line.origin) dot along)
        val toward = point - foot
        if (toward.length > NEAR_POINT) return datum(foot, along, toward.normalized(), "the point", LINE_START).copy(line = true)
        val about = session.view.selection.rows.flatMap { it.picks.edges }.singleOrNull()?.let { session.aboutEdge(it) }
            ?: aboutLine(foot, along)
        return (about as Datum.AtAngle).copy(point = listOf(foot.x, foot.y, foot.z), angle = LINE_START, line = true)
    }

    /** What the heads-up place says as [datum] is made by the way named [title]: what its angle is measured from. */
    fun says(title: String, datum: Datum): String = (datum as? Datum.AtAngle)?.let { "$title, from ${it.reference}" } ?: title

    /**
     * The ring that turns [datum] about its line, dragged round it to set its angle, as the move tool's rings turn; none
     * where its angle does not evaluate or a formula sets it.
     */
    fun ringOf(datum: Datum.AtAngle, parameters: Map<String, Quantity>): Handle? {
        val (point, direction) = listOf(datum.point, datum.direction).map { (x, y, z) -> Vec3(x, y, z) }
        val term = numberTermOf(Target.Size(SizeField.ANGLE), datum.angle, parameters, RADIANS_PER_DEGREE, Dimension.ANGLE) ?: return null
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

    /** About straight [edge]: from a flat face it bounds, its middle the line's point, turned out of the volume as the angle grows. */
    private fun Session.aboutEdge(edge: EdgeKey): Datum? {
        if (edge.edge.curve !is Line) return null
        val (start, end) = edge.edge.startVertex.position to edge.edge.endVertex.position
        val along = (end - start).normalized()
        val middle = (start + end) / 2.0
        val face = view.shown.bodies.firstOrNull { it.id == edge.body }?.body?.faces
            ?.firstOrNull { it.name in edge.faces && it.surface is Plane } ?: return null
        val out = face.normalAt(middle)
        // Into the face from the edge: square to the edge, towards its corners' middle, which lies inside a flat face's rim.
        val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val inward = corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.toDouble() - middle
        val across = (inward - along * (inward dot along)).takeIf { it.length > NEAR } ?: (out cross along)
        val from = across.normalized()
        val direction = if (((along cross from) dot out) < 0) -along else along
        return datum(middle, direction, from, "the face ${Names.ofFace(part, face.name.value)}")
    }

    /** About a construction line through [point] along [direction]: from the model's plane through it nearest square to it. */
    private fun aboutLine(point: Vec3, direction: Vec3): Datum {
        val along = direction.normalized()
        val (axis, name) = AXES.minBy { (axis, _) -> abs(axis dot along) }
        val from = (axis - along * (axis dot along)).normalized()
        val principal = AXES.firstOrNull { (it, _) -> abs(abs(it dot along) - 1) <= NEAR }?.second
        val reference = principal?.let { listOf(it, name).sorted().joinToString("") + " plane" } ?: "the plane through it along $name"
        return datum(point, along, from, reference)
    }

    private fun datum(point: Vec3, direction: Vec3, from: Vec3, reference: String, angle: String = START) = Datum.AtAngle(
        listOf(point.x, point.y, point.z),
        listOf(direction.x, direction.y, direction.z),
        listOf(from.x, from.y, from.z),
        angle,
        reference,
    )

    // The angle a plane is made at, open to type over at once; how short a length is to be none.
    private const val START = "45 deg"
    private const val LINE_START = "0 deg"
    private const val NEAR = 1e-9

    // How far, in millimetres, a point stands from a line to be off it.
    private const val NEAR_POINT = 1e-6
    private val AXES = listOf(Vec3.X to "X", Vec3.Y to "Y", Vec3.Z to "Z")
}
