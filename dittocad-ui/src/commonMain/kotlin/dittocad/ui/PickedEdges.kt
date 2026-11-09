package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import kotlin.math.ceil

/**
 * The picked edges and vertices drawn over the model in the accent, and the edge or vertex under the pointer, [hovered],
 * fainter: an edge where it is seen, hidden where faces lie in front of it; a vertex as a dot, where it is seen.
 */
@Composable
fun PickedEdges(session: Session, pickables: Pickables, aim: Aim, hovered: Pick?) {
    val picked = session.view.selection
    val edges = picked.picks.edges
    val vertices = picked.picks.vertices
    // Each with whether it is picked, rather than only under the pointer.
    val shownEdges = edges.map { it to true } + listOfNotNull((hovered as? Pick.OnEdge)?.key?.takeIf { it !in edges }?.let { it to false })
    val shownVertices = vertices.map { it to true } +
        listOfNotNull((hovered as? Pick.OnVertex)?.key?.takeIf { it !in vertices }?.let { it to false })
    if (shownEdges.isEmpty() && shownVertices.isEmpty()) return
    val accent = MaterialTheme.colorScheme.primary
    val lines = remember(shownEdges, aim, pickables) {
        shownEdges.mapNotNull { (key, strong) -> pickables.drawn(key)?.let { seenRuns(it.points, aim) to strong } }
    }
    val dots = remember(shownVertices, aim) {
        shownVertices.mapNotNull { (key, strong) ->
            key.vertex.position.takeIf(aim::visible)?.let { at -> onScreen(at, aim)?.let { it to strong } }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        lines.forEach { (runs, strong) ->
            val colour = if (strong) accent else accent.copy(alpha = HOVERED_ALPHA)
            val width = (if (strong) PICKED_WIDTH else HOVERED_WIDTH).toPx()
            runs.forEach { run ->
                val path = Path().apply {
                    moveTo(run.first().x, run.first().y)
                    run.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        dots.forEach { (at, strong) ->
            drawCircle(if (strong) accent else accent.copy(alpha = HOVERED_ALPHA), (if (strong) PICKED_DOT else HOVERED_DOT).toPx(), at)
        }
    }
}

/**
 * The parts of the line through [points] that [aim] sees, each as the points it is drawn through on the screen: the
 * line is cut into pieces a few pixels long, and each piece is seen where its middle is.
 */
private fun seenRuns(points: List<Vec3>, aim: Aim): List<List<Offset>> {
    // Every piece: its ends on the screen and whether it is seen; null where it is not on the screen.
    val pieces = points.zipWithNext().flatMap { (a, b) ->
        val ends = onScreen(a, aim)?.let { pa -> onScreen(b, aim)?.let { pb -> pa to pb } }
        val count = ends?.let { (pa, pb) -> ceil((pb - pa).getDistance() / PIECE).toInt().coerceIn(1, MOST_PIECES) } ?: 1
        (0 until count).map { i -> ends?.let { piece(a to b, it, i.toFloat() / count to (i + 1).toFloat() / count, aim) } }
    }
    // Runs of seen pieces, each drawn through its pieces' ends.
    return pieces.fold(mutableListOf(mutableListOf<Offset>())) { runs, piece ->
        when {
            piece == null || !piece.third -> if (runs.last().isNotEmpty()) runs += mutableListOf<Offset>()
            runs.last().isEmpty() -> runs.last() += listOf(piece.first, piece.second)
            else -> runs.last() += piece.second
        }
        runs
    }.filter { it.size >= 2 }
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
private val PICKED_DOT = 4.5.dp
private val HOVERED_DOT = 4.dp

// How long, in pixels, the pieces an edge is cut into to find what of it is seen are at most; at most this many a piece of its line.
private const val PIECE = 6f
private const val MOST_PIECES = 400
