package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EquationCurve
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.makerOf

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
    val regions = session.view.sketch.picked.filterIsInstance<SketchItem.Region>().map { it.name }.takeIf { open }.orEmpty()
    if (solved != null && regions.isNotEmpty()) RegionsSection(session, feature, solved, regions)
    val equation = session.view.sketch.picked.singleOrNull()?.takeIf { open }?.let { picked ->
        sketch.curves.firstOrNull { SketchItem.Curve(it.id) == picked } as? EquationCurve
    }
    if (equation != null) EquationCurveSection(session, feature, equation)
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
    val parent = sketch.parent?.let { id -> session.part.featureOrNull(id) }
    // A face by the feature that made it and the volume it is on, never by its name in the model.
    val face = sketch.faceLink?.let(session::describe)
        ?: sketch.face?.let { session.describe(FaceLink(BodyId(makerOf(FaceName(it.value)).value), it.value)) }
    when {
        parent != null -> Caption("Drawn in the sketch ${parent.name}, which it moves with", Modifier.padding(vertical = 4.dp))
        face != null -> {
            Caption("Drawn on $face, which it follows as the part changes", Modifier.padding(vertical = 4.dp))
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
    XyzField(if (placed) "Offset" else "Origin", sketch.origin, length) { index, written ->
        session.editSketch(feature) { it.copy(origin = it.origin.mapIndexed { at, old -> if (at == index) written else old }) }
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

/** Marks the inspector's section on the regions picked in a sketch. */
const val REGIONS_SECTION = "regions-section"

/** The regions [picked] in sketch [feature], as [solved] has them: what they measure together, and what can be made of them. */
@Composable
private fun RegionsSection(session: Session, feature: FeatureId, solved: SolvedSketch, picked: List<String>) {
    val measures = measuresOf(regionsOf(solved).filter { it.name in picked })
    Column(Modifier.testTag(REGIONS_SECTION)) {
        Heading(if (picked.size == 1) "Region" else "${picked.size} regions")
        ReadOnlyRow("Area", Units.shown.area(measures.area))
        ReadOnlyRow("Perimeter", Units.shown.length(measures.perimeter))
        ReadOnlyRow("Holes", "${measures.holes}")
        // As many to a line as the panel holds, the rest on the next: none is ever cut off.
        FlowRow(
            Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Sweep.entries.forEach { sweep ->
                // A sweep runs along another sketch's curves: without one, it can do nothing yet.
                val can = sweep != Sweep.SWEEP || session.pathFor(feature) != null
                OutlinedButton(onClick = { session.sweepSketch(feature, sweep) }, enabled = can) { Text(sweep.title) }
            }
        }
    }
}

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
        "Encloses no region yet"
    } else {
        Units.written(regions.failure.said)
    }
}
