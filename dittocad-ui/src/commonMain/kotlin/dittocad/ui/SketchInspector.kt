package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.kernel.diagnostics.Outcome
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Problem

/** Marks each constraint's row in a sketch's inspector. */
const val CONSTRAINT_ROW = "constraint-row"

/**
 * A sketch in the inspector: how defined it is, the way into it and to sweeping it, its plane and origin, and its
 * constraints, each with the size it holds, those that repeat others or cannot all hold marked, each removable.
 */
@Composable
fun SketchEditor(session: Session, feature: FeatureId, sketch: SketchDefinition) {
    val solved = session.evaluation.sketches[feature]
    val open = session.view.sketch.feature == feature
    Heading("Sketch")
    Caption(
        when {
            solved == null -> "Not solved"
            solved.conflicting.isNotEmpty() -> "Its constraints cannot all hold"
            solved.freedom.count == 0 -> "Fully defined"
            else -> "${solved.freedom.count} ${if (solved.freedom.count == 1) "way" else "ways"} it can still move, shown in the accent"
        },
    )
    (solved?.regions as? Outcome.Failed)?.let { failed ->
        ProblemCard(Problem(failed.failure.message, at = failed.failure.at, remedy = failed.failure.remedy))
    }
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open) {
            Button(onClick = { session.view.sketch.open(null) }) { Text("Finish") }
        } else {
            Button(onClick = { session.openSketch(feature) }) { Text("Edit sketch") }
        }
        OutlinedButton(onClick = { session.extrudeSketch(feature) }) { Text("Extrude") }
    }
    val face = sketch.face
    if (face != null) {
        Caption("Drawn on the face $face, which it follows as the part changes", Modifier.padding(vertical = 4.dp))
        TextButton(onClick = { session.editSketch(feature) { it.copy(face = null) } }) { Text("Draw it on a plane instead") }
    } else {
        Choice("Plane", SketchPlane.entries, sketch.plane, SketchPlane::name) { plane ->
            session.editSketch(feature) { it.copy(plane = plane) }
        }
        val length = expressionCheck(session.evaluation.parameters.document, Dimension.LENGTH)
        AXES.forEachIndexed { index, axis ->
            NumberField("Origin $axis", sketch.origin[index], length, { written ->
                session.editSketch(feature) { it.copy(origin = it.origin.mapIndexed { at, old -> if (at == index) written else old }) }
            })
        }
    }
    Heading("Constraints")
    if (sketch.constraints.isEmpty()) Caption("None yet: pick curves and points to constrain them")
    sketch.constraints.forEachIndexed { index, constraint ->
        val conflicting = solved?.conflicting?.contains(index) == true
        val redundant = solved?.redundant?.contains(index) == true
        Row(Modifier.fillMaxWidth().heightIn(min = 30.dp).testTag(CONSTRAINT_ROW), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}. ${describe(constraint)}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (conflicting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (redundant) Caption("repeats others", Modifier.padding(end = 4.dp))
            PanelButton(Icons.Outlined.Close, "Remove constraint ${index + 1}") {
                session.editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { at, _ -> at != index }) }
            }
        }
    }
}

/** A constraint in words, with the size it holds. */
fun describe(constraint: SketchConstraint): String = when (constraint) {
    is SketchConstraint.Coincident -> "${constraint.a} on ${constraint.b}"
    is SketchConstraint.Horizontal -> "${constraint.line} level"
    is SketchConstraint.Vertical -> "${constraint.line} upright"
    is SketchConstraint.Parallel -> "${constraint.a} parallel to ${constraint.b}"
    is SketchConstraint.Perpendicular -> "${constraint.a} square to ${constraint.b}"
    is SketchConstraint.Equal -> "${constraint.a} equal to ${constraint.b}"
    is SketchConstraint.OnCurve -> "${constraint.point} on ${constraint.curve}"
    is SketchConstraint.Tangent -> "${constraint.line} touching ${constraint.curve}"
    is SketchConstraint.Fixed -> "${constraint.point} fixed"
    is SketchConstraint.Distance -> "${constraint.a} to ${constraint.b}: ${constraint.value}"
    is SketchConstraint.HorizontalDistance -> "${constraint.a} to ${constraint.b} across: ${constraint.value}"
    is SketchConstraint.VerticalDistance -> "${constraint.a} to ${constraint.b} up: ${constraint.value}"
    is SketchConstraint.Radius -> "${constraint.curve} radius: ${constraint.value}"
}

private val AXES = listOf("x", "y", "z")
