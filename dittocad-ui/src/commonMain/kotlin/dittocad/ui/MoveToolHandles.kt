package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.FeatureId
import dittocad.model.document.NO_TURN
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.axisOfFace
import dittocad.model.evaluation.lineOfEdge
import kotlin.math.PI

/**
 * The handle the open move tool shows, with the maker whose placement it edits: three arrows from its pivot, as every
 * move handle has, rings about the model's three axes through it, or the scale arrow. Once it turns about one axis,
 * only that axis's ring shows; its ring drags its angle. None while the tool is closed.
 */
internal fun Session.toolHandles(): Pair<FeatureId, List<Handle>>? {
    val open = view.tool ?: return null
    val id = open.placing ?: return null
    val maker = part.featureOrNull(id) ?: return null
    val placement = maker.placement ?: return null
    val values = evaluation.parameters.inScope
    val scope = evaluation.offsetOf(maker.element)
    val handles = when (open.handle) {
        ToolHandle.MOVE -> carryHandlesOf(placement, values, scope)
        ToolHandle.ROTATE -> ringsOf(open, placement, values, scope)
        ToolHandle.SCALE -> listOfNotNull(scaleHandleOf(open, placement, values, scope))
    }
    return id to handles
}

/** The arrows of [placement], from its pivot, from where its scope stands, [scope]: each sets how far it carries along its axis. */
internal fun carryHandlesOf(placement: VolumePlacement, values: Map<String, Quantity>, scope: Vec3): List<Handle> {
    val pivot = placement.pivot.map { lengthOf(it, values) ?: return emptyList() }.let { Vec3(it[0], it[1], it[2]) }
    return moveHandleOf(placement.by, values, scope + pivot, names = HandleName.CARRY) { Target.Carry(it) }
}

/**
 * The rings of the open move tool's placement, [definition],, standing where its arrows do, from where its scope stands, [scope]: one about each of
 * the model's axes, dragged round to set its angle about that axis; only the one it turns about once it turns. About
 * an edge, a round face's axis or a construction line, one ring about that line, where its handle comes nearest it.
 */
private fun Session.ringsOf(open: MoveTool, definition: VolumePlacement, values: Map<String, Quantity>, scope: Vec3): List<Handle> {
    val at = (definition.pivot + definition.by).map { lengthOf(it, values) ?: return emptyList() }
        .let { scope + Vec3(it[0], it[1], it[2]) + Vec3(it[3], it[4], it[5]) }
    val angle = quantityOf(definition.angle, values, Dimension.ANGLE)?.value ?: return emptyList()
    val degrees = angle / RADIANS_PER_DEGREE
    val about = (definition.about as? TurnAxis.Principal)?.axis
        ?: return listOfNotNull(lineRing(open, definition, values, at, degrees))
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
 * The one ring of the open move tool's placement, [definition], turning about an edge, a round face's axis or a construction line: about that
 * line as the move carries it, where its handle, at [at], comes nearest it; null where the line is not there.
 */
private fun Session.lineRing(
    open: MoveTool,
    definition: VolumePlacement,
    values: Map<String, Quantity>,
    at: Vec3,
    degrees: Double,
): Handle? {
    val by = definition.by.map { lengthOf(it, values) ?: return null }.let { Vec3(it[0], it[1], it[2]) }
    // A line of what the move turns turns with it, and stays where it is; any other is carried with the handle.
    val moved = evaluation.bodies.filterKeys { it.creator in open.makers }
    val others = evaluation.bodies.filterKeys { it !in moved }
    val line = when (val about = definition.about) {
        is TurnAxis.Edge -> lineOfEdge(about.edge, moved) ?: lineOfEdge(about.edge, others)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.OfFace -> axisOfFace(about.face, moved) ?: axisOfFace(about.face, others)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.Construction -> (evaluation.datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin + by, it.direction) }
        is TurnAxis.Fixed -> Line(
            Vec3(about.origin[0], about.origin[1], about.origin[2]) + by,
            Vec3(about.direction[0], about.direction[1], about.direction[2]),
        )
        is TurnAxis.Principal -> null
    } ?: return null
    val centre = line.origin + line.direction * ((at - line.origin) dot line.direction)
    val term = numberTermOf(Target.TurnBy, definition.angle, values, RADIANS_PER_DEGREE, Dimension.ANGLE)
    return ringOf(HandleName.TURN_ABOUT_LINE, Line(centre, line.direction), degrees, term, ALONG_ITS_NORMAL)
}

/**
 * The scale handle of the open move tool's placement, [definition]: an arrow from its pivot, from where its scope stands, [scope], up and out towards the
 * viewer's right, as long as half the moved volumes' box is across, so dragging its tip out grows them in step with it
 * and in shrinks them, about the pivot. None while its numbers do not evaluate or it moves nothing drawn.
 */
private fun Session.scaleHandleOf(open: MoveTool, definition: VolumePlacement, values: Map<String, Quantity>, scope: Vec3): Handle? {
    val pivot = definition.pivot.map { lengthOf(it, values) ?: return null }.let { scope + Vec3(it[0], it[1], it[2]) }
    val by = definition.by.map { lengthOf(it, values) ?: return null }.let { Vec3(it[0], it[1], it[2]) }
    val scale = quantityOf(definition.scale, values, Dimension.NONE)?.value?.takeIf { it > 0.0 } ?: return null
    val box = open.bodies.mapNotNull { evaluation.bodies[it]?.bounds }.reduceOrNull { all, next -> all.union(next) } ?: return null
    // The arrow's length at a scale of one: the same however far it is grown, as the box grows with it.
    val unit = (box.max - box.min).length * HALF / scale
    val term = numberTermOf(Target.Grow, definition.scale, values, 1.0 / unit, Dimension.NONE)
    return Handle(
        HandleName.SCALE,
        pivot + by,
        SCALE_DIRECTION,
        unit * scale,
        term?.copy(writing = ::scaleOf)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA),
        reach = unit * SMALLEST..Double.MAX_VALUE,
        says = { scaleOf(it / unit) },
    )
}

/** A scale as it is written: a factor to three places, whole where it is whole. */
private fun scaleOf(factor: Double): String {
    val rounded = kotlin.math.round(factor * SCALE_PLACES) / SCALE_PLACES
    return if (rounded == kotlin.math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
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

// The scale arrow points up and out, between the axes, so it stands clear of the move arrows.
private val SCALE_DIRECTION = Vec3(1.0, 1.0, 1.0).normalized()

// The least a scale handle shrinks to, of its length at a scale of one.
private const val SMALLEST = 0.01
private const val HALF = 0.5
private const val SCALE_PLACES = 1000.0
