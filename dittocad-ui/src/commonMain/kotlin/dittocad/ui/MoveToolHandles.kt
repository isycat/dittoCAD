package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import kotlin.math.PI

/**
 * The handle the open move tool shows, with the volume's maker where it moves one: three arrows along what it moves'
 * own axes from its origin, as every move handle has, or rings about those axes through it; the scale tool's, its arrow. With a
 * line picked to rotate about, one ring about that line. Every ring rotates from where what moves stands as the drag
 * starts, so rotations compose into the one rotation (owner, 2026-11-18). None
 * while the tool is closed or moves nothing.
 */
internal fun Session.toolHandles(): Pair<FeatureId?, List<Handle>>? {
    val open = view.tool ?: return null
    val movers = open.movers.takeIf { it.isNotEmpty() } ?: return null
    val handles = when (open.handle) {
        ToolHandle.MOVE -> locationHandlesOf(movers)
        ToolHandle.ROTATE -> ringsOf(open)
        ToolHandle.SCALE -> listOfNotNull(scaleHandleOf(open))
    }
    return (movers.singleOrNull() as? Mover.Volume)?.feature to handles
}

/** The rings of the open move tool: about the line picked, where it comes nearest the handle; else about each own axis. */
private fun Session.ringsOf(open: MoveTool): List<Handle> {
    val first = open.movers.first()
    val place = placeOf(first)
    val at = open.pivot ?: place.point(originOf(first))
    open.about?.let { line ->
        val centre = line.origin + line.direction * ((at - line.origin) dot line.direction)
        return listOf(ringOf(HandleName.TURN_ABOUT_LINE, Line(centre, line.direction), Target.Spin(open.movers, line), ALONG_ITS_NORMAL))
    }
    return AXIS_DIRECTIONS.mapIndexed { axis, own ->
        val about = Line(at, place.direction(own).takeIf { it.length > 0.0 }?.normalized() ?: own)
        ringOf(HandleName.TURN[axis], about, Target.Spin(open.movers, about), axis)
    }
}

/**
 * The handle of the open scale tool, scaling one volume about its own origin: an arrow up and out towards the
 * viewer's right, as long as half the volume's box is across, so dragging its tip out grows it in step with it and in
 * shrinks it. None while its scale does not evaluate.
 */
private fun Session.scaleHandleOf(open: MoveTool): Handle? {
    val mover = open.movers.singleOrNull() as? Mover.Volume ?: return null
    val written = part.featureOrNull(mover.feature)?.scale ?: return null
    val values = evaluation.parameters.inScope
    val scale = quantityOf(written, values, Dimension.NONE)?.value?.takeIf { it > 0.0 } ?: return null
    val box =
        bodiesOf(open.movers).mapNotNull { evaluation.bodies[it]?.bounds }.reduceOrNull { all, next -> all.union(next) } ?: return null
    // The arrow's length at a scale of one: the same however far it is grown, as the box grows with it.
    val unit = (box.max - box.min).length * HALF / scale
    val term = numberTermOf(Target.Grow, written, values, 1.0 / unit, Dimension.NONE)
    return Handle(
        HandleName.SCALE,
        handleOf(mover),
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

/** A ring named [name] about [line], round its origin, rotating by [target] by as much as it is dragged round. */
private fun ringOf(name: String, line: Line, target: Target, axis: Int): Handle = Handle(
    name,
    line.origin,
    line.direction,
    0.0,
    Moves.Numbers(listOf(Term(target, 0.0, RADIANS_PER_DEGREE, writing = ::startingAngle))),
    free = true,
    gizmoAxis = axis,
    says = { startingAngle(it * RADIANS_PER_DEGREE) },
    ring = true,
)

internal const val RADIANS_PER_DEGREE = PI / 180

// The scale arrow points up and out, between the axes, so it stands clear of the move arrows.
private val SCALE_DIRECTION = Vec3(1.0, 1.0, 1.0).normalized()

// The least a scale handle shrinks to, of its length at a scale of one.
private const val SMALLEST = 0.01
private const val HALF = 0.5
private const val SCALE_PLACES = 1000.0
