package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.SketchRegion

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
            else -> "${solved.freedom.count} free"
        },
    )
    solved?.let { Caption(regionsText(it.regions)) }
    if (!open) Button(onClick = { session.openSketch(feature) }, Modifier.padding(vertical = 8.dp)) { Text("Edit sketch") }
    // Where it is drawn: in a sketch it is part of, on a face it follows, on a plane through the origin; moved from
    // there by its origin, in the axes of what it is on.
    val parent = sketch.parent?.let { id -> session.part.features.firstOrNull { it.id == id } }
    val face = sketch.faceLink?.made ?: sketch.face?.value
    when {
        parent != null -> Caption("Drawn in the sketch ${parent.name}, which it moves with", Modifier.padding(vertical = 4.dp))
        face != null -> {
            Caption("Drawn on the face $face, which it follows as the part changes", Modifier.padding(vertical = 4.dp))
            TextButton(onClick = {
                session.editSketch(feature) { it.copy(face = null, faceLink = null) }
            }) { Text("Draw it on a plane instead") }
        }
        else -> Choice("Plane", SketchPlane.entries, sketch.plane, SketchPlane::name) { plane ->
            session.editSketch(feature) { it.copy(plane = plane) }
        }
    }
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    val placed = parent != null || face != null || sketch.on != null
    AXES.forEachIndexed { index, axis ->
        NumberField(if (placed) "Offset $axis" else "Origin $axis", sketch.origin[index], length, { written ->
            session.editSketch(feature) { it.copy(origin = it.origin.mapIndexed { at, old -> if (at == index) written else old }) }
        })
    }
    Heading("Constraints")
    if (sketch.constraints.isEmpty()) Caption("None")
    val names = SketchNames(sketch, solved)
    sketch.constraints.forEachIndexed { index, constraint ->
        val conflicting = solved?.conflicting?.contains(index) == true
        val redundant = solved?.redundant?.contains(index) == true
        Row(Modifier.fillMaxWidth().heightIn(min = 30.dp).testTag(CONSTRAINT_ROW), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}. ${names.constraint(constraint)}",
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

private val AXES = listOf("x", "y", "z")

/**
 * What a sketch's curves enclose, in words: how many regions, or that none is closed yet, which is how every drawing
 * starts; a drawing whose loops branch or cross says so, as what is not built yet for it.
 */
fun regionsText(regions: Outcome<List<SketchRegion>>): String = when (regions) {
    is Outcome.Done -> when (val count = regions.value.size) {
        0 -> "Nothing drawn yet"
        1 -> "Encloses one region"
        else -> "Encloses $count regions"
    }
    is Outcome.Failed -> if (regions.failure.kind ==
        FailureKind.OPEN_BOUNDARY
    ) {
        "Open: encloses no region yet"
    } else {
        Units.written(regions.failure.said)
    }
}
