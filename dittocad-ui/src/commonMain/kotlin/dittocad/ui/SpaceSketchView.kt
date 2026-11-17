package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.SpacePoint
import dittocad.model.document.SpaceSketch
import dittocad.model.document.addingSpaceLine
import dittocad.model.document.addingSpacePoint
import dittocad.model.document.spaceConstrained
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.usedEdgeOf
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey

/** What of the model the pointer is on, where a sketch in space places its next point: a vertex, an edge or a face. */
sealed interface ModelHit {
    val at: Vec3

    /** On the face [key], at [at]. */
    class OnFace(override val at: Vec3, val key: FaceKey) : ModelHit

    /** On the edge [key], at [at]. */
    class OnEdge(override val at: Vec3, val key: EdgeKey) : ModelHit

    /** At a vertex, at [at]. */
    class OnVertex(override val at: Vec3) : ModelHit
}

/** A drag in a sketch in space: from where it was pressed, [from], the points it moves and where each started. */
class SpaceDrag(val from: Vec3, val starts: Map<SketchPointId, Vec3>, val normal: Vec3)

/** The sketch in space [feature] is, where it is one. */
fun spaceOf(session: Session, feature: FeatureId?): SpaceSketch? = sketchOf(session, feature)?.space

/**
 * Makes a sketch in space, drawn about the model rather than on a plane, in the element being edited, and opens it with
 * the Line tool; the view stays as it is. Returns the sketch.
 */
fun Session.newSpaceSketch(): FeatureId {
    val name = freeName("3D sketch", part.features.map { it.name })
    val (next, id) = part.adding(name, SketchFeature(SketchDefinition(space = SpaceSketch())), element = view.editing)
    change(next)
    view.select(Selection.Feature(id))
    view.sketch.open(id)
    view.sketch.use(SketchTool.LINE)
    return id
}

/**
 * The pointer in an open sketch in space: the Line tool places a point where it is clicked, held on the face, edge or
 * vertex of the model it is on, or else on the plane through the line's last point square to the view, and joins it to
 * that point; the selection tool picks the point or line under it.
 */
class SpacePointer(
    private val session: Session,
    private val feature: FeatureId,
    private val cameraOf: () -> Camera,
    private val size: Pair<Int, Int>,
    private val reach: Float,
    private val hit: (Offset) -> ModelHit?,
) {
    private val mode get() = session.view.sketch
    private val solved get() = session.evaluation.spaceSketches[feature]

    private fun screen(at: Vec3): Offset? =
        cameraOf().project(at, size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** The point of the sketch within reach of [at], the nearest. */
    fun pointAt(at: Offset): SketchPointId? =
        solved?.points?.mapNotNull { (id, point) -> screen(point)?.let { id to (it - at).getDistance() } }
            ?.filter { it.second <= reach }?.minByOrNull { it.second }?.first

    /** The point or line of the sketch under [at]: a point first, as it is the smaller target. */
    fun itemAt(at: Offset): SketchItem? {
        pointAt(at)?.let { return SketchItem.Point(it) }
        val points = solved?.points ?: return null
        return spaceOf(session, feature)?.lines?.mapNotNull { line ->
            val a = points[line.start]?.let(::screen) ?: return@mapNotNull null
            val b = points[line.end]?.let(::screen) ?: return@mapNotNull null
            line.id to spanDistance(at, a, b)
        }?.filter { it.second <= reach }?.minByOrNull { it.second }?.let { SketchItem.Curve(it.first) }
    }

    fun hover(at: Offset) {
        mode.hovered = itemAt(at)
    }

    /** A click at [at]: the Line tool places its next point there, the selection tool picks what is there. */
    fun click(at: Offset, adding: Boolean) {
        if (mode.tool != SketchTool.LINE) return mode.pick(itemAt(at), adding)
        val from = mode.chainedFrom
        var placed: SketchPointId? = null
        session.editSketch(feature) { sketch ->
            val (withPoint, point) = pointAt(at)?.let { sketch to it } ?: placedAt(sketch, at, from) ?: return@editSketch sketch
            placed = point
            if (from == null || from == point) withPoint else withPoint.addingSpaceLine(from, point).first
        }
        mode.chainedFrom = placed
    }

    /**
     * A press at [at] that starts a drag with the selection tool: on a point that can still move, or a line whose ends
     * can, which then moves on the plane through where it was pressed, square to the view.
     */
    fun grab(at: Offset): Boolean {
        val solved = solved ?: return false
        if (mode.tool != SketchTool.SELECT) return false
        val moved = when (val item = itemAt(at)) {
            is SketchItem.Point -> listOf(item.id)
            is SketchItem.Curve -> spaceOf(session, feature)?.lines?.firstOrNull { it.id == item.id }?.let { listOf(it.start, it.end) }
            else -> null
        }?.filter { it in solved.free }.orEmpty()
        val starts = moved.mapNotNull { id -> solved.points[id]?.let { id to it } }.toMap()
        val first = starts.values.firstOrNull() ?: return false
        // On a face, it slides over the face's own plane there, so it goes where the pointer does; else square to the view.
        val normal = (hit(at) as? ModelHit.OnFace)?.takeIf { it.at.distanceTo(first) < ON_FACE }?.let { it.key.face.normalAt(it.at) }
            ?: cameraOf().facing
        val pressed = onPlane(at, first, normal) ?: return false
        mode.spaceDragged = SpaceDrag(pressed, starts, normal)
        session.beginGesture()
        return true
    }

    /** Moves what is dragged as far as the pointer has come; the sketch solves from there, its constraints holding. */
    fun dragTo(at: Offset) {
        val drag = mode.spaceDragged ?: return
        val by = onPlane(at, drag.from, drag.normal)?.minus(drag.from) ?: return
        session.editSketch(feature) { sketch ->
            val space = sketch.space ?: return@editSketch sketch
            sketch.copy(
                space = space.copy(
                    points = space.points.map { point ->
                        drag.starts[point.id]?.let { (it + by).let { to -> SpacePoint(point.id, to.x, to.y, to.z) } } ?: point
                    },
                ),
            )
        }
    }

    /** Lets the drag go: all it moved is one edit. */
    fun drop() {
        mode.spaceDragged ?: return
        mode.spaceDragged = null
        session.endGesture()
    }

    /**
     * [sketch] with a new point where [at] is: on what of the model it is on, held there, or on the plane through
     * [from] (or the model's origin) square to the view.
     */
    private fun placedAt(sketch: SketchDefinition, at: Offset, from: SketchPointId?): Pair<SketchDefinition, SketchPointId>? {
        val model = hit(at)
        val where = model?.at ?: onViewPlane(at, from?.let { solved?.points?.get(it) } ?: Vec3.ZERO) ?: return null
        val (withPoint, point) = sketch.addingSpacePoint(where.x, where.y, where.z)
        val held = when (model) {
            is ModelHit.OnFace -> SpaceConstraint.On(point, ModelPlace.Face(linkTo(BodyId(model.key.body), model.key.face.name)))
            // A straight or round edge holds it along itself; a free-form one cannot, so it is fixed where it was clicked.
            is ModelHit.OnEdge -> if (model.key.edge.curve is Line || model.key.edge.curve is Circle) {
                usedEdgeOf(BodyId(model.key.body), model.key.edge, session.evaluation.bodies)
                    ?.let { SpaceConstraint.On(point, ModelPlace.Edge(it)) }
            } else {
                SpaceConstraint.Fixed(point)
            }
            is ModelHit.OnVertex -> SpaceConstraint.Fixed(point)
            null -> null
        }
        return (held?.let(withPoint::spaceConstrained) ?: withPoint) to point
    }

    /** Where the pointer's ray at [at] meets the plane through [through] square to the view. */
    private fun onViewPlane(at: Offset, through: Vec3): Vec3? = onPlane(at, through, cameraOf().facing)

    /** Where the pointer's ray at [at] meets the plane through [through] square to [normal]. */
    private fun onPlane(at: Offset, through: Vec3, normal: Vec3): Vec3? {
        val ray = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        val along = ray.direction dot normal
        if (kotlin.math.abs(along) < PARALLEL) return null
        return ray.origin + ray.direction * (((through - ray.origin) dot normal) / along)
    }

    private companion object {
        const val PARALLEL = 1e-9

        // How near a point the face under the pointer must be met for the point to be taken as on it, in millimetres.
        const val ON_FACE = 1e-3
    }
}

/** How far [point] is from the segment [a] to [b], on the screen. */
private fun spanDistance(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

/** [this] sketch with its points in space where [points] says they were solved: as a drag or an edit leaves them. */
fun SketchDefinition.spaceSettled(points: Map<SketchPointId, Vec3>?): SketchDefinition {
    val space = space ?: return this
    if (points == null) return this
    return copy(
        space = space.copy(
            points = space.points.map { point -> points[point.id]?.let { SpacePoint(point.id, it.x, it.y, it.z) } ?: point },
        ),
    )
}

/**
 * The open sketch in space over the model: its lines and points, each in the free colour while it can still move, else
 * the defined colour; picked ones lit, the one under the pointer bold.
 */
@Composable
fun SpaceSketchOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val feature = session.view.sketch.feature ?: return
    val space = spaceOf(session, feature) ?: return
    val solved = session.evaluation.spaceSketches[feature] ?: return
    val mode = session.view.sketch
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val screen = { at: Vec3 -> camera().project(at, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
        val conflicting = solved.conflicting.isNotEmpty()
        space.lines.forEach { line ->
            val a = solved.points[line.start]?.let(screen) ?: return@forEach
            val b = solved.points[line.end]?.let(screen) ?: return@forEach
            val item = SketchItem.Curve(line.id)
            val colour = when {
                item in mode.picked -> Picked
                conflicting -> colors.error
                line.start in solved.free || line.end in solved.free -> colors.primary
                else -> colors.onSurface
            }
            drawLine(colour, a, b, (if (item == mode.hovered || item in mode.picked) SPACE_BOLD else SPACE_STROKE).toPx())
        }
        solved.points.forEach { (id, at) ->
            val centre = screen(at) ?: return@forEach
            val item = SketchItem.Point(id)
            val colour = when {
                item in mode.picked -> Picked
                id in solved.free -> colors.primary
                else -> colors.onSurface
            }
            drawCircle(colour, (if (item == mode.hovered) SPACE_DOT_HOVERED else SPACE_DOT).toPx(), centre)
        }
    }
}

private val SPACE_STROKE = 1.5.dp
private val SPACE_BOLD = 3.dp
private val SPACE_DOT = 3.5.dp
private val SPACE_DOT_HOVERED = 5.dp
