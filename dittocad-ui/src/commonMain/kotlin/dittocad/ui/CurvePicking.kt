package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.model.document.EdgeReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Members
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera

/** A curve of a sketch, by the sketch it is in and its id there. */
data class SketchCurveKey(val sketch: FeatureId, val curve: SketchCurveId)

/**
 * A field of [feature]'s waiting for curves picked in the view, any sketch's, open or not: a sweep's path, a pattern's.
 * What it holds now is the [feature]'s own path; a pick sets it, and the same path on every feature [also] waiting with
 * it, as profiles picked together are swept along one path (owner, 2026-11-20). [madeAt] is how long the history was
 * once the features waiting were made, where they were made to wait so.
 */
class CurvePicking(val feature: FeatureId, val also: List<FeatureId> = emptyList(), val madeAt: Int? = null) {
    /** The curve under the pointer, lit. */
    var hovered: SketchCurveKey? by mutableStateOf(null)
}

/**
 * Ends the wait for curves picked, by Escape, a click on nothing or the tool cancelled or left. A sweep still with no path
 * cannot be made, so it is not left behind failing for want of one (BR-11, app report 89): taken back as if never made
 * where nothing was done since it was, else deleted. A path picked stays.
 */
fun Session.stopPickingCurves() {
    val waiting = view.pickingCurves ?: return
    view.pickingCurves = null
    val pathless = (listOf(waiting.feature) + waiting.also).filter { id ->
        when (val path = (part.featureOrNull(id)?.definition as? SweepFeature)?.path) {
            is PathReference.Edges -> path.edges.isEmpty()
            is PathReference.Curves -> path.curves.isEmpty()
            null -> false
        }
    }
    if (pathless.isEmpty()) return
    if (waiting.madeAt == historyLength) {
        undo(forget = true, asTool = true)
    } else {
        delete(Deletion(emptyList(), emptyList(), Members(features = pathless.toSet()), emptyList()))
    }
}

/** The path [feature] runs along, where it has one a pick in the view sets: a sweep's, or a pattern's along a path. */
fun Session.pathOf(feature: FeatureId): PathReference? = when (val definition = part.featureOrNull(feature)?.definition) {
    is SweepFeature -> definition.path
    is PatternFeature -> (definition.placement as? Placement.Path)?.let { PathReference.Curves(it.sketch, it.curves) }
    else -> null
}

/**
 * [feature] running along [path] instead, its other choices kept; and every feature waiting with it for the same path,
 * all in one edit.
 */
private fun Session.settingPath(feature: FeatureId, path: PathReference) {
    val together = view.pickingCurves?.takeIf { it.feature == feature }?.also.orEmpty()
    change((listOf(feature) + together).fold(part) { next, id -> next.updating(id) { runningAlong(it, path) } })
}

// [current] running along [path] instead: a sweep's path, or a pattern's curves, which run along a sketch's alone.
private fun runningAlong(current: Feature, path: PathReference) = current.copy(
    definition = when (val definition = current.definition) {
        is SweepFeature -> definition.copy(path = path)
        is PatternFeature -> (definition.placement as? Placement.Path)?.takeIf { path is PathReference.Curves }
            ?.let { definition.copy(placement = it.copy(sketch = (path as PathReference.Curves).sketch, curves = path.curves)) }
            ?: definition
        else -> definition
    },
)

/**
 * Picks [curve] for the field waiting: alone, or with [adding] added to or taken from the curves of its sketch already
 * picked; with [joined], every curve joined to it. A path runs in one sketch, so a curve of another starts it again.
 */
fun Session.pickCurve(curve: SketchCurveKey, adding: Boolean, joined: Boolean) {
    view.pickingCurves?.let { pickCurve(it.feature, curve, adding, joined) }
}

/** Picks [curve] for [feature]'s path, as [pickCurve] does for the field waiting. */
fun Session.pickCurve(feature: FeatureId, curve: SketchCurveKey, adding: Boolean, joined: Boolean) {
    val now = (pathOf(feature) as? PathReference.Curves)?.takeIf { it.sketch == curve.sketch }?.curves.orEmpty()
    val space = spaceOf(this, curve.sketch)
    val chain = if (joined && space != null) {
        spaceChain(space, curve.curve)
    } else if (joined) {
        sketchOf(this, curve.sketch)?.let { sketch ->
            connected(sketch, SketchItem.Curve(curve.curve)).filterIsInstance<SketchItem.Curve>().map { it.id }
                .filter { id -> sketch.curvesById[id]?.construction == false }
        }.orEmpty()
    } else {
        listOf(curve.curve)
    }
    val next = when {
        !adding -> chain
        curve.curve in now && !joined -> now - curve.curve
        else -> (now + chain).distinct()
    }
    if (next.isNotEmpty()) settingPath(feature, PathReference.Curves(curve.sketch, next))
}

/** Whether [feature]'s path may run along the part's edges as well as a sketch's curves: a sweep's may, a pattern's not. */
fun Session.takesEdges(feature: FeatureId): Boolean = part.featureOrNull(feature)?.definition is SweepFeature

/**
 * Picks the edge [edge] for [feature]'s path: alone, or with [adding] added to or taken from the edges already picked.
 * A path runs along edges or a sketch's curves, so an edge picked where it ran along curves starts it again.
 */
fun Session.pickEdge(feature: FeatureId, edge: EdgeReference, adding: Boolean) {
    if (!takesEdges(feature)) return
    val now = (pathOf(feature) as? PathReference.Edges)?.edges.orEmpty()
    val next = when {
        !adding -> listOf(edge)
        edge in now -> now - edge
        else -> now + edge
    }
    if (next.isNotEmpty()) settingPath(feature, PathReference.Edges(next))
}

/** The lines of [space] joined end to end with [line], it among them: those that meet it, those that meet them, and on. */
private fun spaceChain(space: dittocad.model.document.SpaceSketch, line: SketchCurveId): List<SketchCurveId> {
    val lines = space.lines.filterNot { it.construction }
    val found = mutableListOf(line)
    var grew = true
    while (grew) {
        val ends = lines.filter { it.id in found }.flatMap { listOf(it.start, it.end) }.toSet()
        val more = lines.filter { it.id !in found && (it.start in ends || it.end in ends) }.map { it.id }
        found += more
        grew = more.isNotEmpty()
    }
    return found
}

/**
 * The curve of any sketch drawn within [reach] pixels of [at], as [camera] shows the view [size] pixels: the nearest;
 * construction curves are no path. Sketches suppressed or not solved show none.
 */
fun curveAt(session: Session, camera: Camera, size: Pair<Int, Int>, at: Offset, reach: Float): SketchCurveKey? =
    drawnCurves(session, camera, size).mapNotNull { (key, screen) ->
        screen.zipWithNext().minOfOrNull { (a, b) -> distanceToSegment(at, a, b) }?.takeIf { it <= reach }?.let { key to it }
    }.minByOrNull { it.second }?.first

/** Every sketch's curves that can be a path, each as the points it runs through on the screen. */
private fun drawnCurves(session: Session, camera: Camera, size: Pair<Int, Int>): List<Pair<SketchCurveKey, List<Offset>>> =
    session.part.features.filter { !it.suppressed && it.definition is SketchFeature }.flatMap { feature ->
        val sketch = (feature.definition as SketchFeature).sketch
        // A sketch in space: its lines, from point to point as solved.
        sketch.space?.let { space ->
            val points = session.evaluation.spaceSketches[feature.id]?.points ?: return@flatMap emptyList()
            return@flatMap space.lines.filterNot { it.construction }.map { line ->
                SketchCurveKey(feature.id, line.id) to listOfNotNull(points[line.start], points[line.end]).mapNotNull { point ->
                    camera.project(point, size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
                }
            }
        }
        val solved = session.evaluation.sketches[feature.id] ?: return@flatMap emptyList()
        sketch.curves.filterNot { it.construction }.map { curve ->
            SketchCurveKey(feature.id, curve.id) to curvePoints(curve, solved).mapNotNull { point ->
                camera.project(lifted(solved.frame, point), size.first, size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            }
        }
    }

/**
 * While a field waits for curves, or the edit context of a feature with a path is open, every sketch's curves drawn over
 * the model: faint, the one under the pointer bold, those the path holds in the picked colour, as a sketch's picked
 * curves are.
 */
@Composable
fun CurvesOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val context = session.view.inContext?.takeIf { session.pathOf(it.feature) != null }
    val (feature, hovered) = session.view.pickingCurves?.let { it.feature to it.hovered }
        ?: context?.let { it.feature to (it.hovered as? Input.Curve)?.curve } ?: return
    val picked = (session.pathOf(feature) as? PathReference.Curves)?.let { path -> path.curves.map { SketchCurveKey(path.sketch, it) } }
        .orEmpty().toSet()
    val colours = androidx.compose.material3.MaterialTheme.colorScheme
    val curves = drawnCurves(session, camera(), width to height)
    Canvas(Modifier.fillMaxSize()) {
        curves.forEach { (key, screen) ->
            if (screen.size < 2) return@forEach
            val line = Path().apply {
                moveTo(screen.first().x, screen.first().y)
                screen.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val colour = if (key in picked) Picked else colours.primary.copy(alpha = if (key == hovered) 1f else FAINT)
            drawPath(line, colour, style = Stroke((if (key == hovered || key in picked) BOLD else THIN).toPx()))
        }
    }
}

private fun distanceToSegment(point: Offset, a: Offset, b: Offset): Float {
    val along = b - a
    val length = along.getDistanceSquared()
    if (length == 0f) return (point - a).getDistance()
    val t = (((point - a).x * along.x + (point - a).y * along.y) / length).coerceIn(0f, 1f)
    return (point - (a + along * t)).getDistance()
}

// How curves waiting to be picked are drawn: faint, and bold where lit or picked.
private const val FAINT = 0.55f
private val THIN = 1.5.dp
private val BOLD = 3.dp
