package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ItemList
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.makerOf

/** Marks each constraint's row in a sketch's inspector. */
const val CONSTRAINT_ROW = "constraint-row"

/**
 * A sketch itself in the inspector, with its declared plane and location: how defined it is, and what it is drawn in or
 * on. What is picked in it while it is open has its own inspector, [SketchPicksInspector].
 */
@Composable
internal fun SketchEditor(session: Session, feature: FeatureId, sketch: SketchDefinition) {
    val solved = session.evaluation.sketches[feature]
    // How defined it is; while it is open, the inspector shows it at its top, where a click lists what can still move.
    when {
        solved == null -> Caption(Language.spoken.notSolved())
        session.view.sketch.feature != feature -> Caption(freedomText(solved))
    }
    solved?.let { Caption(regionsText(it.regions)) }
    // Where it is drawn: in a sketch it is part of, on a face it follows, on a plane through the origin; moved from
    // there by its origin, in the axes of what it is on.
    val parent = sketch.parent?.let { id -> session.part.featureOrNull(id) }
    // A face by the feature that made it and the volume it is on, never by its name in the model.
    val face = sketch.faceLink?.let(session::describe)
        ?: sketch.face?.let { session.describe(FaceLink(BodyId(makerOf(FaceName(it.value)).value), it.value)) }
    when {
        parent != null -> Caption(Language.spoken.drawnInTheSketchWhichIt(parent.name))
        face != null -> {
            Caption(Language.spoken.drawnOnWhichItFollowsAs(face))
            Button(Language.spoken.drawItOnAPlaneInstead(), { session.editSketch(feature) { it.copy(face = null, faceLink = null) } })
        }
    }
}

/** The constraints of sketch [feature], [sketch], each a piece of one list: what it holds and of what, and its size to edit. */
@Composable
@NonRestartableComposable
internal fun PanelStack.SketchConstraints(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    shown: List<Int> = sketch.constraints.indices.toList(),
    fielded: Set<Int> = emptySet(),
    foot: @Composable ColumnScope.() -> Unit = {},
) {
    if (shown.isEmpty()) return
    val solved = session.evaluation.sketches[feature]
    val names = SketchNames(sketch, solved)
    val mode = session.view.sketch.takeIf { it.feature == feature }
    InspectorSection(Panel.CONSTRAINTS, Language.spoken.constraints(), actions = { Caption("${shown.size}") }) {
        ItemList(
            shown.map { index -> constraintItem(session, feature, sketch, solved, names, index, editable = index !in fielded) },
            picked = (mode?.picked?.singleOrNull() as? SketchItem.Constraint)?.index,
            onPick = { index -> mode?.pick(index?.let { SketchItem.Constraint(it) }, adding = false) },
        )
        foot()
    }
}

/** Marks what can be made of the regions picked in a sketch, in the inspector. */
const val REGIONS_SECTION = "regions-section"

/** The regions [picked] in sketch [feature], as [solved] has them: what they measure together, and what can be made of them. */
@Composable
internal fun RegionRows(session: Session, feature: FeatureId, solved: SolvedSketch, picked: List<String>) {
    val measures = measuresOf(regionsOf(solved).filter { it.name in picked })
    ActionRow(
        Sweep.entries.map { sweep ->
            // A sweep runs along another sketch's curves: without one, it can do nothing yet.
            Action(sweep.title, sweepIcon(sweep), enabled = sweep != Sweep.SWEEP || session.pathFor(feature) != null) {
                session.sweepSketch(feature, sweep)
            }
        },
        Modifier.testTag(REGIONS_SECTION),
    )
    // What they measure, to read, under what can be made of them (docs/ux-standards.md §13).
    ReadRow(Language.spoken.area(), Units.shown.area(measures.area))
    ReadRow(Language.spoken.perimeter(), Units.shown.length(measures.perimeter))
    ReadRow(Language.spoken.holes(), "${measures.holes}")
}

/**
 * What a sketch's curves enclose, in words: how many regions, or that none is closed yet, which is how every drawing
 * starts; a drawing whose loops branch or cross says so, as what is not built yet for it.
 */
fun regionsText(regions: Outcome<List<SketchRegion>>): String = when (regions) {
    is Outcome.Done -> when (val count = regions.value.size) {
        0 -> Language.spoken.nothingDrawnYet()
        1 -> Language.spoken.enclosesOneRegion()
        else -> Language.spoken.enclosesRegions(count)
    }
    is Outcome.Failed -> if (regions.failure.kind ==
        FailureKind.OPEN_BOUNDARY
    ) {
        Language.spoken.enclosesNoRegionYet()
    } else {
        Units.written(regions.failure.said)
    }
}
