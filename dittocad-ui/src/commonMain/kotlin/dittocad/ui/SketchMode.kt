package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** What draws in a sketch being edited: picking, or one of the curves. */
enum class SketchTool(val title: String) {
    SELECT("Select"),
    LINE("Line"),
    RECTANGLE("Rectangle"),
    CIRCLE("Circle"),
    ARC("Arc"),
}

/** A point or a curve of a sketch, as picked or under the pointer. */
sealed interface SketchItem {
    data class Point(val id: SketchPointId) : SketchItem

    data class Curve(val id: SketchCurveId) : SketchItem
}

/** Where a drawing tool was clicked: on a point of the sketch, which the new curve then shares, or at a new place. */
sealed interface Placed {
    val at: Vec2

    data class OnPoint(val id: SketchPointId, override val at: Vec2) : Placed

    data class Free(override val at: Vec2) : Placed
}

/**
 * The sketch being edited in place, if any, and what is happening in it: the tool drawing, the points the tool was
 * clicked at so far, the pointer's place on the sketch's plane, and what is picked and under the pointer.
 */
class SketchMode {
    var feature: FeatureId? by mutableStateOf(null)
        private set
    var tool: SketchTool by mutableStateOf(SketchTool.SELECT)
        private set

    /** Where the tool has been clicked for the curve it is drawing; empty between curves. */
    var placed: List<Placed> by mutableStateOf(emptyList())
    var pointer: Vec2? by mutableStateOf(null)
    var hovered: SketchItem? by mutableStateOf(null)
    var picked: List<SketchItem> by mutableStateOf(emptyList())

    /** A point being dragged, and where to, until it is let go and the sketch solves from there. */
    var dragged: Pair<SketchPointId, Vec2>? by mutableStateOf(null)

    /** Opens [sketch] for editing, or with null closes the one open; each starts picking, with nothing picked. */
    fun open(sketch: FeatureId?) {
        feature = sketch
        use(SketchTool.SELECT)
        picked = emptyList()
    }

    /** Draws with [next] from here on, from its first click. */
    fun use(next: SketchTool) {
        tool = next
        placed = emptyList()
        hovered = null
    }

    /** Picks [item], or with [adding] adds it to what is picked or takes it out; null picks nothing. */
    fun pick(item: SketchItem?, adding: Boolean) {
        picked = when {
            item == null -> if (adding) picked else emptyList()
            adding -> if (item in picked) picked - item else picked + item
            else -> listOf(item)
        }
    }
}

/** The sketch [feature] defines in [session]'s document, if it is a sketch. */
fun sketchOf(session: Session, feature: FeatureId?): SketchDefinition? =
    session.document.features.firstOrNull { it.id == feature }?.let { (it.definition as? FeatureDefinition.Sketch)?.sketch }

/** Where the ray through [pixel] meets the plane of [frame], in the plane's own coordinates; null where it runs along it. */
fun onPlane(camera: Camera, frame: Frame, pixel: Vec2, width: Int, height: Int): Vec2? {
    val ray = camera.ray(pixel.x, pixel.y, width, height)
    val across = ray.direction dot frame.z
    if (abs(across) < GRAZING) return null
    val distance = ((frame.origin - ray.origin) dot frame.z) / across
    val local = frame.toLocal(ray.origin + ray.direction * distance)
    return Vec2(local.x, local.y)
}

/** [point] of a sketch drawn in [frame], in model space. */
fun lifted(frame: Frame, point: Vec2): Vec3 = frame.toWorld(Vec3(point.x, point.y, 0.0))

/** The points a curve is drawn through on screen: a line's ends, a circle's or an arc's run in short steps. */
fun curvePoints(curve: SketchCurve, solved: SolvedSketch): List<Vec2> {
    val points = solved.geometry.points
    return when (curve) {
        is SketchCurve.Line -> listOfNotNull(points[curve.start], points[curve.end])
        is SketchCurve.Circle -> points[curve.centre]?.let { centre ->
            val radius = solved.geometry.radii[curve.id] ?: curve.radius
            (0..STEPS).map { centre + direction(2 * PI * it / STEPS) * radius }
        }.orEmpty()
        is SketchCurve.Arc -> arcPoints(
            points[curve.centre],
            points[curve.start],
            points[curve.end],
            solved.geometry.radii[curve.id] ?: curve.radius,
        )
    }
}

/** An arc's run counterclockwise from [start] to [end] around [centre], in short steps; nothing where a point is missing. */
private fun arcPoints(centre: Vec2?, start: Vec2?, end: Vec2?, radius: Double): List<Vec2> {
    if (centre == null || start == null || end == null) return emptyList()
    val from = atan2(start.y - centre.y, start.x - centre.x)
    val to = atan2(end.y - centre.y, end.x - centre.x).let { if (it <= from) it + 2 * PI else it }
    return (0..STEPS).map { centre + direction(from + (to - from) * it / STEPS) * radius }
}

private fun direction(angle: Double) = Vec2(cos(angle), sin(angle))

// How finely a circle or an arc is drawn and picked, and how nearly along the plane a view must look to find no point on it.
private const val STEPS = 72
private const val GRAZING = 1e-9
