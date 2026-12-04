package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.drawnAt
import dittocad.viewport.drawnPoints
import kotlin.math.ceil

/** Whether [PickedEdges] has anything to draw: edges or vertices picked, or under the open tool, or under the pointer. */
fun edgesPicked(session: Session, pickables: Pickables, hovered: Pick?): Boolean =
    session.view.selection.picks.let { it.edges.isNotEmpty() || it.vertices.isNotEmpty() } || hovered is Pick.OnEdge ||
        hovered is Pick.OnVertex || session.underToolEdges(pickables).isNotEmpty()

/**
 * The picked edges and vertices drawn over the model in the accent, and the edge or vertex under the pointer, [hovered],
 * fainter: an edge where it is seen, a vertex as a dot; where faces lie in front of what is picked, faintly, as the view
 * menu shows the selection through, else not at all.
 */
@Composable
fun PickedEdges(session: Session, pickables: Pickables, aimOf: () -> Aim, hovered: Pick?) {
    SideEffect { PanelWork.seen("PickedEdges") }
    val picked = session.view.selection
    // Looking under a tool, the edges it acts on are lit as picked, where it took them away (report 648).
    // Read by value: an edit that leaves the tool's edges as they were composes none of this again.
    val underTool = watched(session, pickables) { session.underToolEdges(pickables) }
    val edges = picked.picks.edges + underTool.filter { it !in picked.picks.edges }
    val vertices = picked.picks.vertices
    // Each with whether it is picked, rather than only under the pointer.
    // Under the pointer, what a click there picks: with "Select tangent edges" on, the edge's whole run.
    val under = (hovered as? Pick.OnEdge)?.key
    val run = watched(session, under) { under?.let(session::edgesUnder).orEmpty() }
    val shownEdges = edges.map { it to true } + run.filter { it !in edges }.map { it to false }
    val shownVertices = vertices.map { it to true } +
        listOfNotNull((hovered as? Pick.OnVertex)?.key?.takeIf { it !in vertices }?.let { it to false })
    if (shownEdges.isEmpty() && shownVertices.isEmpty()) return
    val accent = MaterialTheme.colorScheme.primary
    val through = session.view.selectionThrough

    // What is hidden of a picked edge or vertex shows faintly; of one under the pointer, never.
    fun colourOf(seen: Boolean, strong: Boolean) = when {
        seen -> if (strong) accent else accent.copy(alpha = HOVERED_ALPHA)
        strong && through -> accent.copy(alpha = HIDDEN_ALPHA)
        else -> null
    }
    // Where they show, worked out as they are drawn: a turn of the view draws them again and composes nothing.
    Canvas(Modifier.fillMaxSize()) {
        val aim = aimOf()
        // An edge or a vertex stands where its volume does, drawn through the volume's placement.
        val lines = shownEdges.mapNotNull { (key, strong) ->
            pickables.drawn(key)?.let { drawn ->
                runsOf(aim.scene.asDrawn(key).drawnPoints(drawn.points), aim) to strong
            }
        }
        val dots = shownVertices.mapNotNull { (key, strong) ->
            val at = aim.scene.asDrawn(key).position
            onScreen(at, aim)?.let { Triple(it, aim.visible(at), strong) }
        }
        lines.forEach { (runs, strong) ->
            val width = (if (strong) PICKED_WIDTH else HOVERED_WIDTH).toPx()
            // The hidden runs first, so where the line comes into view its seen run is drawn over their round ends.
            runs.sortedBy { it.seen }.forEach { run ->
                val colour = colourOf(run.seen, strong) ?: return@forEach
                val path = Path().apply {
                    moveTo(run.points.first().x, run.points.first().y)
                    run.points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        dots.forEach { (at, seen, strong) ->
            colourOf(seen, strong)?.let { drawCircle(it, (if (strong) PICKED_DOT else HOVERED_DOT).toPx(), at) }
        }
    }
}

/** A run of an edge as it is drawn on the screen, through [points], all of it [seen] or all of it hidden. */
internal class Run(val points: List<Offset>, val seen: Boolean)

/**
 * The line through [points] as [aim] shows it, in runs each seen or hidden, each as the points it is drawn through on
 * the screen: the line is cut into pieces a few pixels long, and each piece is seen where its middle is.
 */
internal fun runsOf(points: List<Vec3>, aim: Aim): List<Run> {
    // Every piece: its ends on the screen and whether it is seen; null where it is not on the screen.
    val pieces = points.zipWithNext().flatMap { (a, b) ->
        val ends = onScreen(a, aim)?.let { pa -> onScreen(b, aim)?.let { pb -> pa to pb } }
        val count = ends?.let { (pa, pb) -> ceil((pb - pa).getDistance() / PIECE).toInt().coerceIn(1, MOST_PIECES) } ?: 1
        (0 until count).map { i -> ends?.let { piece(a to b, it, i.toFloat() / count to (i + 1).toFloat() / count, aim) } }
    }
    // Runs of pieces seen alike, each drawn through its pieces' ends; a piece off the screen ends a run.
    val runs = mutableListOf<Pair<MutableList<Offset>, Boolean>>()
    var open = false
    for (piece in pieces) {
        when {
            piece == null -> open = false
            open && runs.last().second == piece.third -> runs.last().first += piece.second
            else -> {
                runs += mutableListOf(piece.first, piece.second) to piece.third
                open = true
            }
        }
    }
    return runs.map { (drawn, seen) -> Run(drawn, seen) }
}

/**
 * The piece of the line between [ends] that runs between the shares [span] of the way along it, drawn between [drawn]:
 * its ends on the screen, and whether [aim] sees it.
 */
private fun piece(
    ends: Pair<Vec3, Vec3>,
    drawn: Pair<Offset, Offset>,
    span: Pair<Float, Float>,
    aim: Aim,
): Triple<Offset, Offset, Boolean> {
    val (a, b) = ends
    val (pa, pb) = drawn
    val (from, to) = span
    return Triple(pa + (pb - pa) * from, pa + (pb - pa) * to, aim.visible(a + (b - a) * ((from + to) / 2.0)))
}

private fun onScreen(point: Vec3, aim: Aim): Offset? =
    aim.camera.project(point, aim.size.first, aim.size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

// A picked edge is drawn this wide, one under the pointer this wide and this faint; vertices as dots of these radii.
private val PICKED_WIDTH = 3.dp
private val HOVERED_WIDTH = 2.5.dp
private const val HOVERED_ALPHA = 0.55f

// What is hidden of a picked edge or vertex: plainly there, plainly behind.
private const val HIDDEN_ALPHA = 0.4f
private val PICKED_DOT = 4.5.dp
private val HOVERED_DOT = 4.dp

// How long, in pixels, the pieces an edge is cut into to find what of it is seen are at most; at most this many a piece of its line.
private const val PIECE = 6f
private const val MOST_PIECES = 400
