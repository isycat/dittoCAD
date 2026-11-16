package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.MoveFeature
import dittocad.model.document.NO_TURN
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.axisOfFace
import dittocad.model.evaluation.lineOfEdge
import kotlin.math.PI

/**
 * The handle the open move tool shows, with the move it edits: three arrows from its pivot, as every move handle has,
 * or rings about the model's three axes through it. Once the move turns about one axis, only that axis's ring shows;
 * its ring drags its angle. None while the tool is closed.
 */
internal fun Session.toolHandles(): Pair<FeatureId, List<Handle>>? {
    val open = view.tool ?: return null
    val id = open.move ?: return null
    val move = part.featureOrNull(id) ?: return null
    val values = evaluation.parameters.inScope
    val handles = when (open.handle) {
        ToolHandle.MOVE -> originHandlesOf(move, values, evaluation.offsetOf(move.element))
        ToolHandle.ROTATE -> ringsOf(move, values, evaluation.offsetOf(move.element))
    }
    return id to handles
}

/**
 * The rings of [move]'s handle, standing where its arrows do, from where its scope stands, [scope]: one about each of
 * the model's axes, dragged round to set its angle about that axis; only the one it turns about once it turns. About
 * an edge, a round face's axis or a construction line, one ring about that line, where its handle comes nearest it.
 */
private fun Session.ringsOf(move: Feature, values: Map<String, Quantity>, scope: Vec3): List<Handle> {
    val definition = move.definition as? MoveFeature ?: return emptyList()
    val at = (definition.pivot + definition.by).map { lengthOf(it, values) ?: return emptyList() }
        .let { scope + Vec3(it[0], it[1], it[2]) + Vec3(it[3], it[4], it[5]) }
    val angle = quantityOf(definition.angle, values, Dimension.ANGLE)?.value ?: return emptyList()
    val degrees = angle / RADIANS_PER_DEGREE
    val about = (definition.about as? TurnAxis.Principal)?.axis
        ?: return listOfNotNull(lineRing(move, definition, values, at, degrees))
    val axes = if (angle == 0.0) Axis.entries else listOf(about)
    return axes.map { axis ->
        val written = if (axis == about) definition.angle else NO_TURN
        val term = numberTermOf(Target.Turn(axis.ordinal), written, values, RADIANS_PER_DEGREE, Dimension.ANGLE)
        ringOf(
            HandleName.TURN[axis.ordinal],
            Line(at, AXIS_DIRECTIONS[axis.ordinal]),
            if (axis ==
                about
            ) {
                degrees
            } else {
                0.0
            },
            term,
            axis.ordinal,
        )
    }
}

/**
 * The one ring of [move], [definition], turning about an edge, a round face's axis or a construction line: about that
 * line as the move carries it, where its handle, at [at], comes nearest it; null where the line is not there.
 */
private fun Session.lineRing(move: Feature, definition: MoveFeature, values: Map<String, Quantity>, at: Vec3, degrees: Double): Handle? {
    val by = definition.by.map { lengthOf(it, values) ?: return null }.let { Vec3(it[0], it[1], it[2]) }
    // A line of what the move turns turns with it, and stays where it is; any other is carried with the handle.
    val moved = evaluation.featureBodies[move.id].orEmpty()
    val others = evaluation.bodies.filterKeys { it !in moved }
    val line = when (val about = definition.about) {
        is TurnAxis.Edge -> lineOfEdge(about.edge, moved) ?: lineOfEdge(about.edge, others)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.OfFace -> axisOfFace(about.face, moved) ?: axisOfFace(about.face, others)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.Construction -> (evaluation.datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.Principal -> null
    } ?: return null
    val centre = line.origin + line.direction * ((at - line.origin) dot line.direction)
    val term = numberTermOf(Target.Size(SizeField.ANGLE), definition.angle, values, RADIANS_PER_DEGREE, Dimension.ANGLE)
    return ringOf(HandleName.TURN_ABOUT_LINE, Line(centre, line.direction), degrees, term, ALONG_ITS_NORMAL)
}

/** A ring named [name] about [line], round its origin, showing [degrees], that sets the angle [term] writes. */
private fun ringOf(name: String, line: Line, degrees: Double, term: Term?, axis: Int): Handle = Handle(
    name,
    line.origin,
    line.direction,
    degrees,
    term?.copy(writing = ::startingAngle)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA),
    free = true,
    gizmoAxis = axis,
    says = { startingAngle(it * RADIANS_PER_DEGREE) },
    ring = true,
)

private const val RADIANS_PER_DEGREE = PI / 180
