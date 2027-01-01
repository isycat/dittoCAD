package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import kotlin.math.PI

/**
 * The handle the open move tool shows, with the volume's maker where it moves one: three arrows along what it moves'
 * own axes from its origin, as every move handle has, or rings about those axes through it; the scale tool's, its shafts and balls. With a
 * line picked to rotate about, one ring about that line. Every ring rotates from where what moves stands as the drag
 * starts, so rotations compose into the one rotation. None
 * while the tool is closed or moves nothing.
 */
internal fun Session.toolHandles(): Pair<FeatureId?, List<Handle>>? {
    val open = view.tool ?: return null
    val movers = open.movers.takeIf { it.isNotEmpty() } ?: return null
    val handles = when (open.handle) {
        ToolHandle.MOVE -> locationHandlesOf(movers)
        ToolHandle.ROTATE -> ringsOf(open)
        ToolHandle.SCALE -> scaleHandlesOf(open)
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
    val turning = if (slides(open.movers)) listOf(TURNED_ABOUT) else AXIS_DIRECTIONS.indices.toList()
    return turning.map { axis ->
        val own = AXIS_DIRECTIONS[axis]
        val about = Line(at, place.direction(own).takeIf { it.length > 0.0 }?.normalized() ?: own)
        ringOf(HandleName.TURN[axis], about, Target.Spin(open.movers, about), axis)
    }
}

/**
 * The handle of the open scale tool, scaling one volume about its own origin, evenly whichever part of it is held: a
 * shaft along each of its own axes and a ball where they stand, dragged up and to the right as the view shows it. As far
 * as half the volume's box is across, dragged out, grows it by as much as it was at a scale of one, so it grows in step
 * with the pointer. None while its scale does not evaluate.
 */
private fun Session.scaleHandlesOf(open: MoveTool): List<Handle> {
    val mover = open.movers.singleOrNull() as? Mover.Volume ?: return emptyList()
    val written = part.featureOrNull(mover.feature)?.scale ?: return emptyList()
    val values = evaluation.parameters.inScope
    val scale = quantityOf(written, values, Dimension.NONE)?.value?.takeIf { it > 0.0 } ?: return emptyList()
    val box =
        bodiesOf(open.movers).mapNotNull { evaluation.bodies[it]?.bounds }.reduceOrNull { all, next -> all.union(next) }
            ?: return emptyList()
    // How far a drag goes for a scale of one: the same however far it is grown, as the box grows with it.
    val unit = (box.max - box.min).length * HALF / scale
    val moves = numberTermOf(Target.Grow, written, values, 1.0 / unit, Dimension.NONE)
        ?.let { Moves.Numbers(listOf(it.copy(writing = Units::share))) } ?: Moves.Not(FORMULA)
    val place = placeOf(mover)
    val at = place.point(originOf(mover))
    fun part(direction: Vec3, axis: Int, of: String?, turning: Turning? = null) = Handle(
        HandleName.SCALE,
        at,
        direction,
        unit * scale,
        moves,
        gizmoAxis = axis,
        reach = unit * SMALLEST..Double.MAX_VALUE,
        says = { Units.share(it / unit) },
        of = of,
        turning = turning,
    )
    val upRight = Turning(at, 0.0, { right, up -> (right + up).normalized() })
    return AXIS_DIRECTIONS.mapIndexed { axis, own ->
        part(place.direction(own).takeIf { it.length > 0.0 }?.normalized() ?: own, axis, AXIS_LETTERS[axis])
    } + part(upRight.placed(HandleSight.NONE).second, ALONG_ITS_NORMAL, null, upRight)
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

// What tells the scale handle's shafts apart, by the axis each runs along.
private val AXIS_LETTERS = listOf("X", "Y", "Z")

// The least a scale handle shrinks to, of its length at a scale of one.
private const val SMALLEST = 0.01
private const val HALF = 0.5
