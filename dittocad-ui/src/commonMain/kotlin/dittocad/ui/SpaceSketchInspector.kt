package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Adjust
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Height
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.model.document.Axis
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchPointId
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.SpaceSketch
import dittocad.model.document.spaceConstrained
import dittocad.model.evaluation.SolvedSpaceSketch
import kotlin.math.acos

/** How defined a sketch in space is, in words: over-constrained, fully defined, or how many ways it can still move. */
fun spaceFreedomText(solved: SolvedSpaceSketch): String = when {
    solved.conflicting.isNotEmpty() -> "Over-constrained: ${solved.conflicting.size} constraints cannot all hold"
    solved.freedom == 0 -> "Fully defined"
    else -> "${solved.freedom} free"
}

/** One constraint a pick can take: its name, its icon and what it adds. */
class SpaceOffer(val title: String, val icon: ImageVector, val constraint: SpaceConstraint)

/**
 * What the points and lines [picked] in a sketch in space can be held by, from where [solved] has them: two points at
 * one place or their distance apart; a point fixed; a line along X, Y or Z, or its length; two lines parallel, square
 * or at their angle.
 */
fun spaceOffers(space: SpaceSketch, solved: SolvedSpaceSketch, picked: List<SketchItem>): List<SpaceOffer> {
    val points = picked.filterIsInstance<SketchItem.Point>().map { it.id }
    val lines = picked.filterIsInstance<SketchItem.Curve>().map { it.id }
    return when {
        points.size + lines.size != picked.size -> emptyList()
        lines.isEmpty() -> pointOffers(points, solved)
        points.isEmpty() -> lineOffers(lines) { spanOf(space, solved, it) }
        else -> emptyList()
    }
}

/** Where line [id] of [space] runs as [solved] has it, from its start to its end. */
private fun spanOf(space: SpaceSketch, solved: SolvedSpaceSketch, id: SketchCurveId): dittocad.kernel.math.Vec3? {
    val line = space.linesById[id] ?: return null
    val start = solved.points[line.start] ?: return null
    return solved.points[line.end]?.minus(start)
}

/** What one or two picked points can be held by: fixed; at one place, or their distance apart as they are now. */
private fun pointOffers(points: List<SketchPointId>, solved: SolvedSpaceSketch): List<SpaceOffer> = when (points.size) {
    1 -> listOf(SpaceOffer("Fix", Icons.Outlined.Lock, SpaceConstraint.Fixed(points[0])))
    2 -> {
        val (a, b) = points
        val apart = solved.points[a]?.let { p -> solved.points[b]?.distanceTo(p) } ?: 0.0
        listOf(
            SpaceOffer("Coincident", Icons.Outlined.Adjust, SpaceConstraint.Coincident(a, b)),
            SpaceOffer("Distance", Icons.Outlined.Straighten, SpaceConstraint.Distance(a, b, startingSize(apart))),
        )
    }
    else -> emptyList()
}

/** What one or two picked lines, each running [span], can be held by: along an axis or its length; parallel, square or at an angle. */
private fun lineOffers(lines: List<SketchCurveId>, span: (SketchCurveId) -> dittocad.kernel.math.Vec3?): List<SpaceOffer> =
    when (lines.size) {
        1 -> Axis.entries.map { axis ->
            SpaceOffer("Along ${axis.name}", Icons.Outlined.Height, SpaceConstraint.Along(lines[0], ModelPlace.OfAxis(axis)))
        } + SpaceOffer("Length", Icons.Outlined.Straighten, SpaceConstraint.Length(lines[0], startingSize(span(lines[0])?.length ?: 0.0)))
        2 -> {
            val (a, b) = lines
            val turn = span(a)?.let { p -> span(b)?.let { q -> acos(((p dot q) / (p.length * q.length)).coerceIn(-1.0, 1.0)) } } ?: 0.0
            listOf(
                SpaceOffer("Parallel", Icons.Outlined.Pause, SpaceConstraint.Parallel(a, b)),
                SpaceOffer("Perpendicular", Icons.Outlined.SquareFoot, SpaceConstraint.Perpendicular(a, b)),
                SpaceOffer("Angle", Icons.Outlined.SquareFoot, SpaceConstraint.Angle(a, b, startingAngle(turn))),
            )
        }
        else -> emptyList()
    }

/** A constraint of a sketch in space in words. */
fun spaceConstraintText(constraint: SpaceConstraint): String = when (constraint) {
    is SpaceConstraint.Coincident -> "${constraint.a.value} on ${constraint.b.value}"
    is SpaceConstraint.Distance -> "${constraint.a.value} to ${constraint.b.value}: ${constraint.value}"
    is SpaceConstraint.Length -> "${constraint.line.value} ${constraint.value} long"
    is SpaceConstraint.Along -> "${constraint.line.value} along ${placeText(constraint.place)}"
    is SpaceConstraint.Parallel -> "${constraint.a.value} parallel to ${constraint.b.value}"
    is SpaceConstraint.Perpendicular -> "${constraint.a.value} perpendicular to ${constraint.b.value}"
    is SpaceConstraint.Angle -> "${constraint.a.value} at ${constraint.value} to ${constraint.b.value}"
    is SpaceConstraint.On -> "${constraint.point.value} on ${placeText(constraint.place)}" + constraint.value?.let { ", $it off" }.orEmpty()
    is SpaceConstraint.AlongFace -> "${constraint.line.value} along ${placeText(constraint.place)}"
    is SpaceConstraint.Fixed -> "${constraint.point.value} fixed"
}

private fun placeText(place: ModelPlace): String = when (place) {
    is ModelPlace.OfAxis -> place.axis.name
    is ModelPlace.Face -> "face ${place.link.made}"
    is ModelPlace.Edge -> "an edge of ${place.edge.edge.first.value}"
}

/**
 * The open sketch in space in the inspector: how defined it is and why not, what the picks can be held by, and its
 * constraints, each lit in the drawing while the pointer is on what it holds and deleted by its own action.
 */
@Composable
fun SpaceSketchInspector(session: Session, feature: FeatureId) {
    val space = spaceOf(session, feature)
    val solved = session.evaluation.spaceSketches[feature]
    if (space == null || solved == null || space.points.isEmpty()) return Caption(DRAWING_3D)
    val colors = MaterialTheme.colorScheme
    Text(
        spaceFreedomText(solved),
        style = MaterialTheme.typography.bodyMedium,
        color = if (solved.conflicting.isNotEmpty()) colors.error else colors.onSurface,
    )
    solved.problems.forEach { Caption(it.message + (it.remedy?.let { remedy -> ": $remedy" }.orEmpty())) }
    val offers = spaceOffers(space, solved, session.view.sketch.picked)
    if (offers.isNotEmpty()) {
        InspectorButtons {
            offers.forEach { offer ->
                InspectorAction(offer.title, offer.icon) { session.editSketch(feature) { it.spaceConstrained(offer.constraint) } }
            }
        }
    }
    if (space.constraints.isNotEmpty()) Heading("Constraints")
    space.constraints.forEachIndexed { index, constraint ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}. ${spaceConstraintText(constraint)}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (index in solved.conflicting) colors.error else colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            PanelButton(Icons.Outlined.Delete, DELETE_TITLE, onClick = {
                session.editSketch(feature) { sketch ->
                    sketch.space?.let { now ->
                        sketch.copy(
                            space = now.copy(
                                constraints = now.constraints.filterIndexed { at, _ ->
                                    at !=
                                        index
                                },
                            ),
                        )
                    }
                        ?: sketch
                }
            })
        }
    }
    if (solved.redundant.isNotEmpty()) Caption(repeatsText(solved.redundant.size))
}

/** What drawing in 3D does, said while nothing is drawn yet. */
private const val DRAWING_3D =
    "Click corners, edges and faces of the model, or points of the sketch, to draw lines from point to point. Near X, Y or " +
        "Z from the last point the line runs along it; tap X, Y or Z to hold it there, and type a length."
