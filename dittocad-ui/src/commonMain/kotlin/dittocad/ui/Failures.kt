package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.kernel.topology.FaceName
import dittocad.model.evaluation.Problem
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/** Marks each place a feature failed, drawn where it failed. */
const val FAILURE_MARKER = "failure-marker"

/** The faces the part's failures name: those a failing operation was working on. */
fun failedFaces(problems: List<Problem>): Set<FaceName> = problems.flatMap { it.faces }.toSet()

/**
 * A marker at each place a failure names, in the error colour, over the model: pointing at it says what failed and
 * how it may be fixed, and a click selects the feature that failed.
 */
@Composable
fun FailureMarkers(session: Session, camera: Camera, width: Int, height: Int) {
    val placed = session.evaluation.problems.flatMap { problem ->
        problem.at.mapNotNull { point -> camera.project(point, width, height)?.pixel?.let { problem to it } }
    }
    if (placed.isEmpty()) return
    Layout(
        content = {
            placed.forEach { (problem, _) ->
                HoverTooltip(tooltip = {
                    Tip(Units.written(problem.said) + problem.fix?.let { ". Fix: ${Units.written(it)}" }.orEmpty())
                }) {
                    Surface(
                        onClick = { problem.feature?.let { session.view.select(Selection.Feature(it)) } },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(MARKER).testTag(FAILURE_MARKER),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.PriorityHigh,
                                Units.written(problem.said),
                                Modifier.size(MARKER_ICON),
                                tint = MaterialTheme.colorScheme.onError,
                            )
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.zip(placed).forEach { (placeable, at) ->
                val (x, y) = at.second.x to at.second.y
                placeable.place(IntOffset((x - placeable.width / 2.0).roundToInt(), (y - placeable.height / 2.0).roundToInt()))
            }
        }
    }
}

private val MARKER = 22.dp
private val MARKER_ICON = 16.dp
