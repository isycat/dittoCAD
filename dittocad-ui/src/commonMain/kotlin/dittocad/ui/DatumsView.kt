// It cuts the meshes drawn, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class)

package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.East
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Camera
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.drawnAt

/** The icon of construction geometry [datum], wherever it stands for it: a plane sheets, a line, a ray an arrow, a point. */
fun iconOf(datum: Datum): ImageVector = when (datum) {
    is Datum.AtAngle -> if (datum.line) Icons.Outlined.HorizontalRule else PlaneIcon
    is Datum.Plane, is Datum.ThroughPoints, is Datum.OnFace, is Datum.Fixed -> PlaneIcon
    is Datum.Line -> if (datum.runs == Direction.BOTH) Icons.Outlined.HorizontalRule else Icons.Outlined.East
    is Datum.OnAxis -> if (datum.runs == Direction.BOTH) Icons.Outlined.HorizontalRule else Icons.Outlined.East
    is Datum.FixedLine -> if (datum.runs == Direction.BOTH) Icons.Outlined.HorizontalRule else Icons.Outlined.East
    is Datum.Point, is Datum.Between, is Datum.Centroid -> Icons.Outlined.Adjust
    is Datum.Through -> when {
        datum.planar -> PlaneIcon
        datum.runs == Direction.BOTH -> Icons.Outlined.HorizontalRule
        else -> Icons.Outlined.East
    }
}

/**
 * The construction geometry of [session]'s part the view shows: only while the part is edited, that of every feature
 * not suppressed nor hidden in what is being edited, the part or the element edited in place, or in an element it is in.
 * A cutting plane shows only while it is selected, or the cut tool cuts with it; otherwise it is not seen, nor picked.
 */
fun shownDatums(session: Session): Map<FeatureId, DatumGeometry> {
    val view = session.view
    // Looked at whole, every part's show while a pattern or a mirror of parts waits for its plane or line.
    if (!view.inPart) return if (view.pickingForParts != null) session.assemblyDatums() else emptyMap()
    val part = session.part
    val around = listOf(null) + view.editing?.let { listOf(it) + part.ancestors(it) }.orEmpty()
    val selected = session.selectedDatums()
    // Hidden, it is drawn still while it is selected or pointed at (PartView.revealed).
    val revealed = view.revealed().datums
    return session.evaluation.datums.filterKeys { id ->
        (id !in view.hiddenDatums || id in revealed) && part.features.any { feature ->
            feature.id == id && !feature.suppressed && feature.element in around && (id in selected || !session.cuts(id))
        }
    }
}

/** The construction geometry selected: picked alone, with faces, edges and vertices, or as rows. */
internal fun Session.selectedDatums(): Set<FeatureId> =
    pickedDatums().toSet() + view.selection.rows.mapNotNull { (it as? Selection.Feature)?.id } + listOfNotNull(cuttingWith())

/**
 * The part's construction lines, rays and points as the view shows them, over the model, and where its construction
 * planes, which the model view paints in depth with the model ([DatumReach.sheetOf]), meet the model: a line through its point
 * across the model, dashed, a ray from its point its one way, with an arrow there, each fading out towards its open
 * ends, so it reads as without end; a point as a dot in a ring; a plane's meeting with the model as a line on the
 * faces, where [seen]. The selected one and the one under the pointer, [hovered], in the accent, the rest muted.
 */
@Composable
fun DatumsOverlay(session: Session, camera: () -> Camera, width: Int, height: Int, hovered: FeatureId?, seen: (Vec3) -> Boolean) {
    SideEffect { PanelWork.seen("DatumsOverlay") }
    val datums = shownDatums(session)
    if (datums.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val picked = session.pickedDatums()
    val reach = DatumReach.of(session)
    val drawn = Drawn(reach) { point -> camera().project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
    val scene = session.view.shown
    val sections = remember(scene, datums) {
        datums.mapNotNull { (id, geometry) -> (geometry as? DatumGeometry.Plane)?.let { id to sectionOf(it, scene) } }
    }
    Canvas(Modifier.fillMaxSize()) {
        // A cutting plane, shown only while selected, in the colour of a cut; else picked or under the pointer, in the
        // accent; the rest muted.
        // Hidden, and drawn only while selected or pointed at, it is a ghost: faint, as what is behind the model is.
        fun colourOf(id: FeatureId) = when {
            session.cuts(id) -> CutRed
            id in picked || id == hovered -> colors.primary
            else -> colors.secondary.copy(alpha = MUTED)
        }.let { if (id in session.view.hiddenDatums) it.copy(alpha = it.alpha * HIDDEN_ALPHA) else it }
        sections.forEach { (id, pieces) ->
            pieces.filter { (a, b) -> seen((a + b) * HALF) }.forEach { (a, b) ->
                val (from, to) = (drawn.pixel(a) ?: return@forEach) to (drawn.pixel(b) ?: return@forEach)
                drawLine(colourOf(id), from, to, SECTION.toPx())
            }
        }
        datums.forEach { (id, geometry) ->
            when (geometry) {
                is DatumGeometry.Plane -> Unit
                is DatumGeometry.Line -> line(geometry, drawn, colourOf(id))
                is DatumGeometry.Point -> drawn.pixel(geometry.at)?.let { at ->
                    // One hidden behind the model shows faint, a ring alone: there, but not in front.
                    val colour = colourOf(id).let { if (seen(geometry.at)) it else it.copy(alpha = it.alpha * HIDDEN_ALPHA) }
                    if (seen(geometry.at)) drawCircle(colour, POINT.toPx(), at)
                    drawCircle(colour, POINT_RING.toPx(), at, style = Stroke(LINE.toPx()))
                }
            }
        }
    }
}

/**
 * The colour, as ARGB, of a construction plane's sheet: the accent where it is [lit], picked or pointed at, else muted;
 * a cutting plane's, [cuts], which shows only while selected, in the colour of a cut.
 */
fun sheetColour(lit: Boolean, colors: ColorScheme, cuts: Boolean = false, ghost: Boolean = false): Int = when {
    cuts -> CutRed.copy(alpha = SHEET_LIT)
    lit -> colors.primary.copy(alpha = SHEET_LIT)
    else -> colors.secondary.copy(alpha = SHEET)
}.let { if (ghost) it.copy(alpha = it.alpha * HIDDEN_ALPHA) else it }.toArgb()

/** Where [plane] meets the faces of [scene]: a piece of line across each triangle it passes through. */
internal fun sectionOf(plane: DatumGeometry.Plane, scene: Scene): List<Pair<Vec3, Vec3>> {
    val (origin, normal) = plane.frame.origin to plane.frame.z
    return scene.bodies.withIndex().flatMap { (at, body) ->
        body.mesh.faces.flatMap { face ->
            (face.triangles.indices step CORNERS).mapNotNull { t ->
                // Each where it is drawn: the other parts', standing where the assembly places them, carried there.
                val corners = (0 until CORNERS).map { scene.drawnAt(at, face.positions[face.triangles[t + it]]) }
                val off = corners.map { (it - origin) dot normal }
                val crossings = (0 until CORNERS).mapNotNull { a ->
                    val b = (a + 1) % CORNERS
                    if ((off[a] > 0.0) == (off[b] > 0.0)) null else corners[a] + (corners[b] - corners[a]) * (off[a] / (off[a] - off[b]))
                }
                crossings.takeIf { it.size == 2 }?.let { it[0] to it[1] }
            }
        }
    }
}

/** Where construction geometry is drawn, as [reach] says, at [pixel] on the screen. */
private class Drawn(val reach: DatumReach, val pixel: (Vec3) -> Offset?)

/**
 * A line or ray of [line], as far each way of its point nearest the model's middle as [DatumReach] says, the ray from its
 * own point on, drawn piece by piece so a part behind the eye is left out, fading out over the last stretch of each open
 * end; its point marked, a ray's way arrowed.
 */
private fun DrawScope.line(line: DatumGeometry.Line, drawn: Drawn, colour: Color) {
    val (from, to) = drawn.reach.spanOf(line)
    val points = (0..STEPS).map { step -> drawn.pixel(line.origin + line.direction * (from + (to - from) * step / STEPS)) }
    val dash = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx()))
    points.zipWithNext().forEachIndexed { step, (a, b) ->
        // How far in from its nearer open end, as a share of the whole: a ray's start is no open end.
        val along = (step + HALF) / STEPS
        val end = if (line.ray) 1 - along else minOf(along, 1 - along)
        val fade = (end / FADING).coerceIn(0.0, 1.0).toFloat()
        if (a != null &&
            b != null
        ) {
            drawLine(colour.copy(alpha = colour.alpha * fade), a, b, LINE.toPx(), pathEffect = if (line.ray) null else dash)
        }
    }
    val start = drawn.pixel(line.origin) ?: return
    drawCircle(colour, DOT.toPx(), start)
    val ahead = drawn.pixel(line.origin + line.direction)
    if (line.ray && ahead != null && ahead != start) rayArrow(start, ahead, colour)
}

/** The way a ray runs, at its [start] towards [ahead]: an arrow as long on the screen at any zoom. */
private fun DrawScope.rayArrow(start: Offset, ahead: Offset, colour: Color) {
    val along = (ahead - start).let { it / it.getDistance() }
    val tip = start + along * ARROW.toPx()
    val base = tip - along * HEAD.toPx()
    val square = Offset(-along.y, along.x) * (HEAD.toPx() / 2)
    drawPath(
        Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(base.x + square.x, base.y + square.y)
            lineTo(base.x - square.x, base.y - square.y)
            close()
        },
        colour,
    )
}

// How the lines show: muted; this wide, dashed so; drawn in this many pieces, fading out over this share of their
// length at each open end. A plane's sheet is as see-through as this, more so muted, and its meeting with the model a
// line this wide.
private const val MUTED = 0.7f
private const val STEPS = 48
private const val HALF = 0.5
private const val FADING = 0.25
private const val SHEET = 0.16f
private const val SHEET_LIT = 0.3f

// How strongly a construction point hidden behind the model shows, as a share of its colour's.
private const val HIDDEN_ALPHA = 0.45f
private const val CORNERS = 3
private val SECTION = 1.5.dp
private val LINE = 1.5.dp
private val DASH = 6.dp
private val DOT = 3.dp
private val POINT = 3.dp
private val POINT_RING = 7.dp
private val ARROW = 28.dp
private val HEAD = 9.dp
