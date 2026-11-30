package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.SpacePoint
import dittocad.model.document.SpaceSketch
import dittocad.model.document.addingSpaceLine
import dittocad.model.document.addingSpacePoint
import dittocad.model.document.spaceConstrained
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.planePointsOf
import dittocad.model.evaluation.usedEdgeOf
import dittocad.viewport.Camera
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.abs

/** What of the model the pointer is on, where a 3D line places its next point: a vertex, an edge or a face. */
sealed interface ModelHit {
    val at: Vec3

    /** On the face [key], at [at]. */
    class OnFace(override val at: Vec3, val key: FaceKey) : ModelHit

    /** On the edge [key], at [at]. */
    class OnEdge(override val at: Vec3, val key: EdgeKey) : ModelHit

    /** At a vertex, at [at]. */
    class OnVertex(override val at: Vec3) : ModelHit
}

/** What a 3D line's next point lands on, as the pointer shows it before the click. */
sealed interface SpaceSnap {
    /** What the mark beside the pointer says. */
    val words: String

    /** On a point of the sketch, in 3D or on its plane: the line joins it. */
    class OnPoint(val id: SketchPointId) : SpaceSnap {
        override val words = "On point"
    }

    /** On the model: held to the face or edge, or fixed at the corner. */
    class OnModel(val hit: ModelHit) : SpaceSnap {
        override val words = when (hit) {
            is ModelHit.OnFace -> "On face"
            is ModelHit.OnEdge -> "On edge"
            is ModelHit.OnVertex -> "On corner"
        }
    }

    /** Along [axis] from the line's last point: the line is held along it. */
    class Along(val axis: Axis) : SpaceSnap {
        override val words = "Along ${axis.name}"
    }

    /** On the sketch's plane, where a line in 3D starts in empty space. */
    data object OnPlane : SpaceSnap {
        override val words = "On the sketch's plane"
    }

    /**
     * Over nothing that gives the point a depth: a click places nothing; a length typed places it that far toward the
     * pointer, on the plane through the line's last point that faces the view.
     */
    data object Free : SpaceSnap {
        override val words = "Type a length, or tap X, Y or Z"
    }
}

/** Where the Line tool in 3D would put its next point: [at], landing on [on]. */
class SpaceAim(val at: Vec3, val on: SpaceSnap)

/** A drag in 3D: from where it was pressed, [from], the points it moves and where each started. */
class SpaceDrag(val from: Vec3, val starts: Map<SketchPointId, Vec3>, val normal: Vec3)

/** The 3D lines of sketch [feature], where it has any. */
fun spaceOf(session: Session, feature: FeatureId?): SpaceSketch? = sketchOf(session, feature)?.space

/** Whether [item] is one of [space]'s own points or lines, not of its sketch's plane. */
fun isInSpace(space: SpaceSketch?, item: SketchItem): Boolean = space != null && when (item) {
    is SketchItem.Point -> item.id in space.pointIds
    is SketchItem.Curve -> item.id in space.linesById
    else -> false
}

/**
 * The pointer in 3D in an open sketch: the Line tool places a point where it is clicked, on a point of the sketch, held
 * to the corner, edge or face of the model it is on, held along X, Y or Z from the last point, or else on the sketch's
 * plane for a first point and on the plane through the last point facing the view after; and joins it to that point.
 * The selection tool picks and drags the 3D points and lines.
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

    // The sketch's plane points where they lie in space, for a 3D line to start or end on.
    private val planePoints get() = planePointsOf(session.evaluation.sketches[feature])

    private fun screen(at: Vec3): Offset? =
        cameraOf().project(at, size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** Where every point of the sketch is in space: its 3D points, and its plane's. */
    private fun everyPoint(): Map<SketchPointId, Vec3> = planePoints + solved?.points.orEmpty()

    /**
     * The point of the sketch, 3D or on its plane, within reach of [at], the nearest; but not one the model under the
     * pointer, [model], hides, as a face hides the sketch's origin under it.
     */
    private fun anyPointAt(at: Offset, model: ModelHit?): Pair<SketchPointId, Vec3>? {
        val eye = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second).origin
        val front = model?.at?.distanceTo(eye)
        return everyPoint().filterValues { front == null || it.distanceTo(eye) <= front + HIDDEN_BEHIND }
            .mapNotNull { (id, point) -> screen(point)?.let { Triple(id, point, (it - at).getDistance()) } }
            .filter { it.third <= reach }.minByOrNull { it.third }?.let { it.first to it.second }
    }

    /** The 3D point within reach of [at], the nearest. */
    private fun pointAt(at: Offset): SketchPointId? {
        val own = spaceOf(session, feature)?.points?.map { it.id }?.toSet().orEmpty()
        return solved?.points?.filterKeys { it in own }
            ?.mapNotNull { (id, point) -> screen(point)?.let { id to (it - at).getDistance() } }
            ?.filter { it.second <= reach }?.minByOrNull { it.second }?.first
    }

    /** The 3D point or line under [at]: a point first, as it is the smaller target. */
    fun itemAt(at: Offset): SketchItem? {
        pointAt(at)?.let { return SketchItem.Point(it) }
        val points = solved?.points ?: return null
        return spaceOf(session, feature)?.lines?.mapNotNull { line ->
            val a = points[line.start]?.let(::screen) ?: return@mapNotNull null
            val b = points[line.end]?.let(::screen) ?: return@mapNotNull null
            line.id to spanDistance(at, a, b)
        }?.filter { it.second <= reach }?.minByOrNull { it.second }?.let { SketchItem.Curve(it.first) }
    }

    /** The pointer at [at]: with the Line tool, where its next point would go; else what a click would pick. */
    fun hover(at: Offset) {
        mode.spacePointer = at
        mode.spaceAim = if (mode.tool == SketchTool.LINE) aimAt(at) else null
        mode.hovered = if (mode.tool == SketchTool.LINE) null else itemAt(at)
    }

    /**
     * Where the Line tool's next point goes for the pointer at [at]: on a point of the sketch, a corner or an edge of
     * the model, along X, Y or Z from the last point, on a face, or else in space.
     */
    fun aimAt(at: Offset): SpaceAim? {
        val from = mode.chainedFrom?.let { everyPoint()[it] }
        val model = hit(at)
        // An axis tapped holds the line along it whatever else the pointer is near.
        val locked = mode.spaceLock?.let { axis -> from?.let { alongAxis(at, it, setOf(axis), Float.POSITIVE_INFINITY) } }
        return locked
            ?: anyPointAt(at, model)?.let { (id, point) -> SpaceAim(point, SpaceSnap.OnPoint(id)) }
            ?: model?.takeIf { it !is ModelHit.OnFace }?.let { SpaceAim(it.at, SpaceSnap.OnModel(it)) }
            ?: from?.let { alongAxis(at, it, Axis.entries.toSet(), reach) }
            ?: model?.let { SpaceAim(it.at, SpaceSnap.OnModel(it)) }
            ?: inSpace(at, from)
    }

    /** Where the pointer at [at] meets the plane through [from] facing the view, or with no [from] the sketch's plane. */
    private fun inSpace(at: Offset, from: Vec3?): SpaceAim? = if (from != null) {
        onPlane(at, from, cameraOf().facing)?.let { SpaceAim(it, SpaceSnap.Free) }
    } else {
        session.evaluation.sketches[feature]?.frame
            ?.let { plane -> onPlane(at, plane.origin, plane.z) }
            ?.let { SpaceAim(it, SpaceSnap.OnPlane) }
    }

    /**
     * The point on the one of [axes] through [from] nearest the pointer's ray, of those passing within [within] pixels
     * of [at] on the screen, the nearest.
     */
    private fun alongAxis(at: Offset, from: Vec3, axes: Set<Axis>, within: Float): SpaceAim? {
        val start = screen(from) ?: return null
        val ray = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        return axes.mapNotNull { axis ->
            val direction = axisVector(axis)
            val end = screen(from + direction) ?: return@mapNotNull null
            val across = lineDistance(at, start, end) ?: return@mapNotNull null
            if (across > within) return@mapNotNull null
            nearestOnLine(from, direction, ray.origin, ray.direction)?.let { Triple(axis, it, across) }
        }.minByOrNull { it.third }
            // A point on the axis at the last point itself would draw no line.
            ?.takeIf { (_, point) -> point.distanceTo(from) > 0.0 }
            ?.let { (axis, point) -> SpaceAim(point, SpaceSnap.Along(axis)) }
    }

    /** A click at [at]: the Line tool places its next point there, as [aimAt] says; the selection tool picks what is there. */
    fun click(at: Offset, adding: Boolean) {
        if (mode.tool != SketchTool.LINE) return mode.pick(itemAt(at), adding)
        aimAt(at)?.let { session.placeInSpace(feature, it) }
    }

    /**
     * A press at [at] that starts a drag with the selection tool: on a 3D point that can still move, or a 3D line whose
     * ends can, which then moves on the plane through where it was pressed, square to the view.
     */
    fun grab(at: Offset): Boolean {
        val solved = solved ?: return false
        if (mode.tool != SketchTool.SELECT) return false
        val own = spaceOf(session, feature)?.points?.map { it.id }?.toSet().orEmpty()
        val moved = when (val item = itemAt(at)) {
            is SketchItem.Point -> listOf(item.id)
            is SketchItem.Curve -> spaceOf(session, feature)?.linesById?.get(item.id)?.let { listOf(it.start, it.end) }
            else -> null
        }?.filter { it in solved.free && it in own }.orEmpty()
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

    /** Where the pointer's ray at [at] meets the plane through [through] square to [normal]. */
    private fun onPlane(at: Offset, through: Vec3, normal: Vec3): Vec3? {
        val ray = cameraOf().ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)
        val along = ray.direction dot normal
        if (abs(along) < PARALLEL) return null
        return ray.origin + ray.direction * (((through - ray.origin) dot normal) / along)
    }

    private companion object {
        const val PARALLEL = 1e-9

        // How near a point the face under the pointer must be met for the point to be taken as on it, in millimetres.
        const val ON_FACE = 1e-3

        // How far behind what the pointer is on a point of the sketch may lie and still be seen, as one on it, in millimetres.
        const val HIDDEN_BEHIND = 1e-3
    }
}

/** [sketch] with the point [aim] lands on: one of its own, or a new one held to what of the model it is on. */
private fun Session.placedAt(sketch: SketchDefinition, aim: SpaceAim): Pair<SketchDefinition, SketchPointId> {
    (aim.on as? SpaceSnap.OnPoint)?.let { return sketch to it.id }
    val (withPoint, point) = sketch.addingSpacePoint(aim.at.x, aim.at.y, aim.at.z)
    val held = when (val model = (aim.on as? SpaceSnap.OnModel)?.hit) {
        is ModelHit.OnFace -> SpaceConstraint.On(point, ModelPlace.Face(linkTo(BodyId(model.key.body), model.key.face.name)))
        // A straight or round edge holds it along itself; a free-form one cannot, so it is fixed where it was clicked.
        is ModelHit.OnEdge -> if (model.key.edge.curve is Line || model.key.edge.curve is Circle) {
            usedEdgeOf(BodyId(model.key.body), model.key.edge, evaluation.bodies)
                ?.let { SpaceConstraint.On(point, ModelPlace.Edge(it)) }
        } else {
            SpaceConstraint.Fixed(point)
        }
        is ModelHit.OnVertex -> SpaceConstraint.Fixed(point)
        null -> null
    }
    return (held?.let(withPoint::spaceConstrained) ?: withPoint) to point
}

/**
 * Places the 3D line's next point in sketch [feature] where [aim] lands, joined to the last point, and goes on from it;
 * with [length] typed, at that length from the last point toward where [aim] lands, held at it. A line along an axis
 * is held along it.
 */
fun Session.placeInSpace(feature: FeatureId, aim: SpaceAim, length: Pair<String, Double>? = null) {
    val mode = view.sketch
    val from = mode.chainedFrom
    val start = from?.let { evaluation.spaceSketches[feature]?.points?.get(it) ?: planePointsOf(evaluation.sketches[feature])[it] }
    // A length typed puts the point that far along, on nothing but the line; with no line yet it places nothing.
    val landing = if (length == null) {
        // Never a depth guessed: a point lands only where something gives it one.
        if (aim.on == SpaceSnap.Free) return view.announce(NOTHING_GIVES_DEPTH)
        aim
    } else {
        val way = start?.let { aim.at - it }?.takeIf { it.length > 0.0 }?.normalized() ?: return
        SpaceAim(start + way * length.second, (aim.on as? SpaceSnap.Along) ?: SpaceSnap.Free)
    }
    var placed: SketchPointId? = null
    editSketch(feature) { sketch ->
        val (withPoint, point) = placedAt(sketch, landing)
        placed = point
        if (from == null || from == point) return@editSketch withPoint
        val (withLine, line) = withPoint.addingSpaceLine(from, point)
        val axis = (landing.on as? SpaceSnap.Along)?.axis
        val along = axis?.let { withLine.spaceConstrained(SpaceConstraint.Along(line, ModelPlace.OfAxis(it))) } ?: withLine
        length?.let { along.spaceConstrained(SpaceConstraint.Length(line, it.first)) } ?: along
    }
    mode.chainedFrom = placed
    mode.spaceAim = null
    mode.spaceLock = null
}

/** Whether a length can be typed for the 3D line being drawn in [session]: once it has a point to go on from. */
fun typesInSpace(session: Session): Boolean {
    val mode = session.view.sketch
    return mode.feature != null && mode.threeD && mode.tool == SketchTool.LINE && mode.chainedFrom != null
}

/** X, Y or Z tapped while a 3D line is drawn: holds its next segment along that axis, or, tapped again, lets go. */
fun Session.lockInSpace(axis: Axis) {
    view.sketch.spaceLock = axis.takeIf { it != view.sketch.spaceLock }
}

/** The model's [axis] as a direction. */
internal fun axisVector(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3(1.0, 0.0, 0.0)
    Axis.Y -> Vec3(0.0, 1.0, 0.0)
    Axis.Z -> Vec3(0.0, 0.0, 1.0)
}

/**
 * The point on the line through [origin] along [direction] nearest the ray from [from] along [toward]; null where the
 * two run parallel.
 */
private fun nearestOnLine(origin: Vec3, direction: Vec3, from: Vec3, toward: Vec3): Vec3? {
    val across = direction cross toward
    val square = across dot across
    if (square == 0.0) return null
    val t = ((from - origin) cross toward) dot across / square
    return origin + direction * t
}

/** How far [point] is from the whole line through [a] and [b], on the screen; null where they are one point. */
private fun lineDistance(point: Offset, a: Offset, b: Offset): Float? {
    val along = b - a
    val length = along.getDistance().takeIf { it > 0f } ?: return null
    return abs((point - a).x * along.y - (point - a).y * along.x) / length
}

/** How far [point] is from the segment [a] to [b], on the screen. */
private fun spanDistance(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

/** [this] sketch with its 3D points where [points] says they were solved: as a drag or an edit leaves them. */
fun SketchDefinition.spaceSettled(points: Map<SketchPointId, Vec3>?): SketchDefinition {
    val space = space ?: return this
    if (points == null) return this
    return copy(
        space = space.copy(
            points = space.points.map { point -> points[point.id]?.let { SpacePoint(point.id, it.x, it.y, it.z) } ?: point },
        ),
    )
}

/** The colour X, Y or Z is drawn in, everywhere. */
private fun colourOf(axis: Axis): Color = when (axis) {
    Axis.X -> X_AXIS
    Axis.Y -> Y_AXIS
    Axis.Z -> Z_AXIS
}

/**
 * The open sketch's 3D lines and points over the model, each in the free colour while it can still move, else the
 * defined colour; picked ones lit, the one under the pointer bold. In 3D, with the Line tool: the line the next click
 * would draw, dashed from the last point to where it would land, with its length; the axis it would run along, drawn
 * through the last point in its colour; and a mark where it lands saying what holds it there.
 */
@Composable
fun SpaceSketchOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val feature = session.view.sketch.feature ?: return
    val mode = session.view.sketch
    val space = spaceOf(session, feature)
    val solved = session.evaluation.spaceSketches[feature]
    if (space == null && !mode.threeD) return
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val planePoints = planePointsOf(session.evaluation.sketches[feature])
    Canvas(Modifier.fillMaxSize()) {
        val screen = { at: Vec3 -> camera().project(at, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
        if (space != null && solved != null) {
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
            space.points.forEach { point ->
                val centre = solved.points[point.id]?.let(screen) ?: return@forEach
                val item = SketchItem.Point(point.id)
                val colour = when {
                    item in mode.picked -> Picked
                    point.id in solved.free -> colors.primary
                    else -> colors.onSurface
                }
                drawCircle(colour, (if (item == mode.hovered) SPACE_DOT_HOVERED else SPACE_DOT).toPx(), centre)
            }
        }
        if (!mode.threeD) return@Canvas
        // While drawing in 3D it says so at all times, so 3D and the plane are never mistaken for each other.
        val banner = measurer.measure(IN_3D, TextStyle(color = colors.primary, fontSize = LABEL_SIZE))
        drawOutlinedText(banner, Offset((size.width - banner.size.width) / 2f, BANNER_TOP.toPx()))
        val aim = mode.spaceAim ?: return@Canvas
        val from = mode.chainedFrom?.let { solved?.points?.get(it) ?: planePoints[it] }
        val landing = screen(aim.at) ?: return@Canvas
        val snap = aim.on
        val guide = if (snap is SpaceSnap.Along) colourOf(snap.axis) else colors.primary
        if (from != null && snap is SpaceSnap.Along) axisGuide(from, snap.axis, screen, guide)
        val start = from?.let(screen)
        if (start != null) {
            drawLine(guide, start, landing, SPACE_STROKE.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON, DASH_ON)))
        }
        landingMark(snap, landing, guide)
        val words = listOfNotNull(
            snap.words.takeIf { it.isNotEmpty() },
            mode.typed?.let { "$it|" } ?: from?.takeIf { snap != SpaceSnap.Free }?.let { Units.shown.length(it.distanceTo(aim.at)) },
        ).joinToString("  ")
        if (words.isNotEmpty()) {
            val layout = measurer.measure(words, TextStyle(color = guide, fontSize = LABEL_SIZE))
            drawOutlinedText(layout, landing + Offset(LABEL_OFF.toPx(), LABEL_OFF.toPx()))
        }
    }
}

/** The whole of [axis] through [from], faint, in its colour, as far as the view shows it. */
private fun DrawScope.axisGuide(from: Vec3, axis: Axis, screen: (Vec3) -> Offset?, colour: Color) {
    val a = screen(from) ?: return
    val b = screen(from + axisVector(axis)) ?: return
    val length = (b - a).getDistance().takeIf { it > 0f } ?: return
    val along = (b - a) / length
    val far = size.width + size.height
    drawLine(colour.copy(alpha = GUIDE_ALPHA), a - along * far, a + along * far, SPACE_STROKE.toPx())
}

/**
 * The mark where the next point lands, by what holds it: a ring on a point, a square on a corner, a diamond on an edge,
 * a dot on a face.
 */
private fun DrawScope.landingMark(snap: SpaceSnap, at: Offset, colour: Color) {
    val r = SPACE_SNAP.toPx()
    val stroke = Stroke(SPACE_STROKE.toPx())
    when (snap) {
        is SpaceSnap.OnPoint -> drawCircle(colour, r, at, style = stroke)
        is SpaceSnap.OnModel -> when (snap.hit) {
            is ModelHit.OnVertex -> drawRect(colour, at - Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = stroke)
            is ModelHit.OnEdge -> drawPath(
                Path().apply {
                    moveTo(at.x, at.y - r)
                    lineTo(at.x + r, at.y)
                    lineTo(at.x, at.y + r)
                    lineTo(at.x - r, at.y)
                    close()
                },
                colour,
                style = stroke,
            )
            is ModelHit.OnFace -> drawCircle(colour, r, at)
        }
        is SpaceSnap.Along, SpaceSnap.OnPlane -> drawCircle(colour, SPACE_DOT.toPx(), at)
        // A cross: nothing there to land on.
        SpaceSnap.Free -> {
            drawLine(colour, at - Offset(r, r), at + Offset(r, r), stroke.width)
            drawLine(colour, at - Offset(r, -r), at + Offset(r, -r), stroke.width)
        }
    }
}

private val SPACE_STROKE = 1.5.dp
private val SPACE_BOLD = 3.dp
private val SPACE_DOT = 3.5.dp
private val SPACE_DOT_HOVERED = 5.dp
private val SPACE_SNAP = 6.dp
private val LABEL_OFF = 10.dp
private val LABEL_SIZE = 12.sp
private val BANNER_TOP = 48.dp

/** Said when a click in 3D lands on nothing that gives its point a depth, so nothing is placed. */
internal const val NOTHING_GIVES_DEPTH = "Nothing here gives the point a depth: click a point, corner, edge or face, tap X, Y or Z, " +
    "or type a length"

private const val IN_3D = "Drawing in 3D · 3 to draw on the sketch's plane"
private const val DASH_ON = 8f
private const val GUIDE_ALPHA = 0.5f
