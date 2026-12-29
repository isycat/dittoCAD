// It measures areas, lengths and centres where solids stand, which a placement does not change or is carried by ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.FieldButton
import com.isycat.compose.ditto.LabelColumn
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ReadValue
import com.isycat.compose.ditto.Tooltip
import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.exchange.step.Colour
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Across
import dittocad.model.document.AssemblyId
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.Element
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.Material
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PatternFeature
import dittocad.model.document.PatternWay
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotationsHeld
import dittocad.model.document.snapLinksOf
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetDecision
import dittocad.model.evaluation.TargetReason
import dittocad.model.evaluation.dissolvingPattern
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.isOverlapThreshold
import dittocad.model.evaluation.length
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.made
import dittocad.model.evaluation.moving
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.settingPatternWay
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.whyNotUnlinkable
import dittocad.model.evaluation.whyNotUnlinkableAssembly
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import kotlinx.coroutines.launch

/**
 * The inspector's title for [selection]: the feature, the body, the faces, the element or the part it shows, or with
 * nothing selected the part being edited, or [DOCUMENT] while the document is looked at as a whole.
 */
fun inspectorTitle(session: Session, selection: Selection): String = when (selection) {
    Selection.Empty -> if (session.view.inPart) session.part.name else DOCUMENT
    is Selection.Part -> session.document.partsById[selection.id]?.name ?: PART
    is Selection.Assembly -> session.document.assembliesById[selection.id]?.name ?: ASSEMBLY
    is Selection.Feature -> session.part.featureOrNull(selection.id)?.name ?: PART
    is Selection.Body -> bodyName(session, selection.id.value)
    is Selection.Bodies -> namesOf(session, selection)
    is Selection.Rows -> rowsInWords(selection)
    is Selection.Regions -> regionsInWords(session, selection)
    is Selection.SketchedPoints -> sketchedPointsInWords(session, selection)
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> describe(session, selection) ?: PART
    is Selection.Element -> session.part.elementsById[selection.id]?.name ?: PART
}

/** What the inspector is titled where what it shows is gone. */
val PART: String get() = Language.spoken.part()

/** What the inspector is titled with nothing selected while the document is looked at as a whole. */
val DOCUMENT: String get() = Language.spoken.document()

/** What drawing in 3D does, said while nothing is drawn yet. */
private val DRAWING_3D: String get() =
    Language.spoken.clickCornersEdgesAndFacesOf()

/**
 * The inspector's panels: what is selected, or with nothing selected the part, and what belongs to it. A feature shows its definition, every number in
 * the one number field, the volumes it acts on, and what failed; a face shows the feature that
 * made it; a body, what it is made of.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.InspectorPanels(session: Session) {
    SideEffect { PanelWork.seen("InspectorPanels") }
    val focusing = session.view.focusing
    // With no value of it to type into, the inspector itself takes the keys: its first control, Tab on to the next.
    val inspector = remember { FocusRequester() }
    keys = inspector
    if (focusing != null && focusing.label == null) {
        LaunchedEffect(focusing) {
            inspector.requestFocus()
            session.view.focusing = null
        }
    }
    // The model answers a pick in the frame it is made; what is said about it here follows in the next. The same picks
    // found again in an edit's result, as at each step of a drag, are said at once, beside that result: a frame later
    // they were the last result's faces read against this one's numbers, and a face's sizes dropped out (owner,
    // 2026-11-18: no size drops out for a frame).
    val later = aFrameLaterState { session.view.selection }
    val selection by remember(session, later) {
        derivedStateOf {
            val now = session.view.selection
            later.value.let { if (it != now && keyOf(it) == keyOf(now)) now else it }
        }
    }
    Inspected(session, selection)
}

/** The value of [session]'s inspector to open as it comes up: what was just made opens the one it is made around there, where the model does not show it. */
internal fun inspectorOpening(session: Session): InspectorOpening? = session.view.opening?.takeIf { it.onModel == false }?.let { opening ->
    InspectorOpening(
        opening.field.label,
        close = { session.view.opening = null },
        escaped = { if (!session.endWait() && session.toolOpen) session.cancelTool() },
        typing = { session.view.startingHold?.letGo() },
    )
} ?: session.view.focusing?.label?.let { InspectorOpening(it, close = { session.view.focusing = null }) }

/** What [selection] picks, by name: alike for the same picks found again in another result, whatever objects they are. */
private fun keyOf(selection: Selection): Any = when (selection) {
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> selection.picks.let { picks ->
        listOf(
            selection::class,
            picks.faces.map { it.body to it.name },
            picks.edges.map { it.body to it.faces },
            picks.vertices.map { it.body to it.faces },
            picks.datums,
        )
    }
    is Selection.Rows -> selection.rows.map(::keyOf)
    else -> selection
}

@Composable
@NonRestartableComposable
private fun PanelStack.Inspected(session: Session, selection: Selection) {
    SideEffect { PanelWork.seen(Language.spoken.inspected()) }
    // The tool open is what the inspector shows first until it is applied or cancelled.
    // Read by value: an edit that leaves the tool open as it was composes none of the inspector again from here.
    when (val open = watched(session) { session.openTool() }) {
        is OpenTool.Move -> return MoveToolInspector(session, open.tool)
        is OpenTool.Cut -> return CutToolInspector(session, open.tool)
        // A face rotation's Axis field waits in place, outlined and saying what it waits for; a feature open as a tool
        // is the first panel itself.
        null, OpenTool.PickAxis, is OpenTool.Operation -> Unit
        else -> if (watched(session) { session.awaitsItsPick == null }) WaitingPanel(session, open)
    }
    PlacingPanel(session)
    // What a tool picks is its own: the panel stays the tool's, never what was clicked as if out of it.
    if (!watched(session) { session.inspectsPicks }) return
    if (session.view.sketch.feature?.let { SketchInspected(session, it) } != true) Selected(session, selection)
}

/** The sketch [open] as the first panel, with how defined it is, and under it what is picked in it; false where the part has none such. */
@Composable
private fun PanelStack.SketchInspected(session: Session, open: FeatureId): Boolean {
    val picks = session.view.sketch.picked
    val drawn = sketchOf(session, open)
    if (drawn != null && picks.isNotEmpty()) {
        MainPanel(session, session.nameOf(open), iconOf(session, Selection.Feature(open)), named = Selection.Feature(open)) {
            OpenSketchState(session, open)
        }
        SketchPicksInspector(session, open, drawn, picks)
        return true
    }
    // Nothing of it picked, the sketch itself, whatever stayed picked on the model as it opened.
    val there = watched(session, open) { session.part.featureOrNull(open) != null }
    if (there) FeatureInspector(session, open) { OpenSketchState(session, open) }
    return there
}

/** How defined the open sketch [feature] is, and while it is drawn in 3D with nothing picked, what a click does there. */
@Composable
private fun OpenSketchState(session: Session, feature: FeatureId) {
    session.evaluation.sketches[feature]?.let { SketchFreedom(session, it) }
    if (session.view.sketch.threeD && session.view.sketch.picked.isEmpty()) Caption(DRAWING_3D)
}

/** The panel of a tool that waits for picks on the model: what it waits for, how many it has, and its own values. */
@Composable
@NonRestartableComposable
private fun PanelStack.WaitingPanel(session: Session, tool: OpenTool) = ToolPanel(session, tool, tool.title, tool.icon) {
    session.waitsFor(tool).takeIf { it.isNotEmpty() }?.let { Caption(it) }
    if (tool == OpenTool.Reach) ReachReading(session)
    if (tool is OpenTool.Construct) ConstructWayField(session, tool.tool)
    PickRows(session)
}

/** The size the handle clicked would get from what the pointer is over, the origin's three together. */
@Composable
private fun ReachReading(session: Session) {
    val reaching = session.view.reaching ?: return
    val reach = reaching.toward?.takeIf { it.reachable } ?: return
    val sizes = if (reaching.together.size > 1) {
        reaching.together.joinToString("  ") { sizeText(it, it.lengthReaching(reach.point)) }
    } else {
        sizeText(reaching.handle, reach.length)
    }
    ReadRow(Language.spoken.size(), sizes)
}

/** The panel of a new sketch waiting for its plane or flat face: what a click would start it on. */
@Composable
@NonRestartableComposable
private fun PanelStack.PlacingPanel(session: Session) {
    val sketch = session.view.sketch
    if (!sketch.placing) return
    WaitPanel(Language.spoken.newSketch(), Icons.Outlined.Draw, { sketch.place(false) }) {
        Caption(placingText(sketch.aimed, session::nameOf))
    }
}

/** The volume a selection's volumes take up, or a cut's take away, where it picks any. */
@Composable
private fun VolumeReading(session: Session) {
    val (label, value) = session.view.netVolume?.reading(Units.shown) ?: return
    ReadRow(label, value)
}

/** The panels of what [selection] picks. */
@Composable
@NonRestartableComposable
private fun PanelStack.Selected(session: Session, selection: Selection) {
    val icon = watched(session, selection) { iconOf(session, selection) }
    val title = watched(session, selection) { inspectorTitle(session, selection) }
    when (selection) {
        Selection.Empty -> if (session.view.inPart) PartInspector(session, session.seenAs) else DocumentInspector(session)
        is Selection.Part -> PartInspector(session, selection.id)
        is Selection.Assembly -> AssemblyInspector(session, selection.id)
        // Read by value: an edit of another feature passes over the inspector of this one.
        is Selection.Feature -> if (watched(session, selection.id) { session.part.featureOrNull(selection.id) != null }) {
            FeatureInspector(session, selection.id)
        }
        is Selection.Body -> BodyInspector(session, selection.id)
        is Selection.Bodies -> {
            MainPanel(session, title, icon) { VolumeReading(session) }
            InspectorSection(Panel.VOLUMES, Language.spoken.volumes()) {
                Pieces(
                    selection.ids.map { body ->
                        piece {
                            PieceLine { Text(bodyName(session, body.value), style = MaterialTheme.typography.bodyMedium) }
                            PieceRows { BodyRows(session, body) }
                        }
                    },
                )
            }
        }
        is Selection.Faces -> FacesInspector(session, selection)
        is Selection.Edges -> MainPanel(session, title, icon) {
            PickedOn(session, selection)
            EdgesInspector(session, selection)
        }
        is Selection.Vertices -> MainPanel(session, title, icon) {
            PickedOn(session, selection)
            VerticesInspector(session, selection)
        }
        is Selection.Mixed -> MainPanel(session, title, icon) {
            PickedOn(session, selection)
            MixedInspector(session, selection)
            VolumeReading(session)
        }
        is Selection.Element -> session.part.elementsById[selection.id]?.let { ElementInspector(session, it) }
        // Regions of a sketch picked on the model: what they measure, and what can be made of them (report 633).
        is Selection.Regions -> session.evaluation.sketches[selection.sketch]?.let { solved ->
            MainPanel(session, title, icon) { RegionRows(session, selection.sketch, solved, selection.regions) }
        }
        // Points of a sketch picked on the model, for construction to be placed from (CON-03).
        is Selection.SketchedPoints -> MainPanel(session, title, icon) {}
        is Selection.Rows -> MainPanel(session, title, icon) { RowsInspector(session, selection) }
    }
}

/** Several rows picked: each by name, a link to it alone (regression case 620), then what they share and measure. */
@Composable
private fun RowsInspector(session: Session, selection: Selection.Rows) {
    selection.rows.forEach { row ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            PickLink(session, row, inspectorTitle(session, row))
            // An instance is marked, its settings its source's (regression case 623).
            (row as? Selection.Part)?.let { part -> session.document.partsById[part.id]?.link?.source }?.let { source ->
                InheritedMark(session, Selection.Part(source), Icons.Outlined.Link, instanceCaption(session.document.part(source).name))
            }
        }
    }
    // What every one of them holds, set on all of them at once (regression case 623).
    SharedSettings(session, selection.rows)
    session.partClearanceText()?.let { ReadRow(Language.spoken.clearance(), it) }
    session.pickedCollision()?.let {
        ReadRow(
            Language.spoken.overlap(),
            if (it.volume.isNaN()) Language.spoken.beingMeasured() else "${Units.written.length(it.volume)}³",
        )
    }
    VolumeReading(session)
}

/** A part: where it stands and what it is made of, its links, its parameters, its document's, and what failed in it. */
@Composable
@NonRestartableComposable
private fun PanelStack.PartInspector(session: Session, part: PartId) {
    val shown = session.document.partsById[part] ?: return
    // An instance is made as its source is made, its origin and parameters the source's: marked by the link beside its
    // name, whose tooltip names the source and whose click selects it (report 621).
    val source = shown.link?.source?.let { linked -> session.document.partsById[linked] }
    val marks: @Composable RowScope.() -> Unit = {
        source?.let { InstanceMark(session, Selection.Part(it.id), it.name) }
        if (shown.reflected) ReflectedMark()
        // How it can move is a mark beside its name, never a row of the document's (regression case 622).
        FreedomMark(session, part)
    }
    MainPanel(session, shown.name, iconOf(session, Selection.Part(part)), marks, Selection.Part(part)) {
        // Imported from another file, which alone changes it; a file that could not be read is said here, with the ways out.
        if (shown.from != null) {
            val files = LocalPartFiles.current
            session.importFailureOf(shown, files?.unreadable.orEmpty()) { files?.request(it) }?.let { FailureCard(it, inline = true) }
        }
        if (source != null || shown.from != null) {
            ActionRow(listOf(independentAction(session, session.document.whyNotUnlinkable(part).takeIf { shown.from == null })))
        }
        // Where it stands among the document's parts, each instance on its own: its location and rotation.
        StandingFields(session, Selection.Part(part))
        // What its volumes are made of, the part's colour where none is set; an instance's is its source's (report 574).
        if (shown.from == null) PartMaterialRow(session, part)
        // Where its overlaps are meant, as a press fit's or a spring's, they are warned of no more (regression case 573); an
        // instance follows its source, so its switch is its source's. An assembly it is in with the switch on holds it on:
        // shown so, marked where it is set, not to be switched here (regression case 624).
        val owner = source ?: shown
        val held = session.ignoringAssemblyOf(owner.id)
        OnOffRow(
            SKIP_OVERLAP_CHECK,
            owner.ignoreOverlaps || held != null,
            { session.ignoreOverlaps(owner.id, it) },
            tag = SKIP_OVERLAP_CHECK,
            mark = held?.let { { InheritedMark(session, Selection.Assembly(it)) } }
                ?: source?.let { { InheritedMark(session, Selection.Part(it.id)) } },
            enabled = held == null,
        )
        VolumeReading(session)
    }
    session.patternOf(part)?.let { PartPatternSection(session, it) }
    ParametersSection(session, ParameterScope.OfPart(part))
    SnapLinksSection(session, part, HandleOwner.Part)
    // A problem names a feature of its own part, which is selected only where that part is being edited.
    Problems(session, session.resultOf(part), fixing = session.view.inPart && part == session.active)
    // The document's own, last, under its heading: nothing of the part's stands after it (regression case 622).
    DocumentSettings(session)
}

/** An assembly: what it holds, and what it is an instance of where it is one. */
@Composable
@NonRestartableComposable
private fun PanelStack.AssemblyInspector(session: Session, assembly: AssemblyId) {
    val shown = session.document.assembliesById[assembly] ?: return
    val source = shown.link?.source?.let { linked -> session.document.assembliesById[linked] }
    val marks: @Composable RowScope.() -> Unit = { source?.let { InstanceMark(session, Selection.Assembly(it.id), it.name) } }
    MainPanel(session, shown.name, iconOf(session, Selection.Assembly(assembly)), marks, Selection.Assembly(assembly)) {
        // Imported from another file, its parts are made this document's own.
        val imported = source == null && session.importsWithin(assembly).isNotEmpty()
        if (source != null || imported) {
            ActionRow(listOf(independentAction(session, session.document.whyNotUnlinkableAssembly(assembly).takeUnless { imported })))
        }
        // Every part in it, at any depth, ignores its overlaps while this is on; one it is in holds it on (report 624).
        val held = shown.parent?.let { session.ignoringAssemblyAbove(it) }
        OnOffRow(
            SKIP_OVERLAP_CHECK,
            shown.ignoreOverlaps || held != null,
            { session.ignoreOverlaps(assembly, it) },
            tag = SKIP_OVERLAP_CHECK,
            mark = held?.let { { InheritedMark(session, Selection.Assembly(it)) } },
            enabled = held == null,
        )
        val parts = session.document.partsWithin(assembly).size
        ReadRow(Language.spoken.parts(), if (parts == 1) Language.spoken.t1Part2() else "$parts parts")
        VolumeReading(session)
    }
    session.patternOfAssembly(assembly)?.let { PartPatternSection(session, it) }
    // Its own parameters, which every part in it reads (an instance's are its source's), then the document's, last.
    ParametersSection(session, ParameterScope.OfAssembly(source?.id ?: assembly))
    ParametersSection(session, ParameterScope.OfDocument)
}

/** The document's own under what is picked in it: the parameters every part reads, and how it shows and checks sizes. */
@Composable
@NonRestartableComposable
private fun PanelStack.DocumentSettings(session: Session) {
    ParametersSection(session, ParameterScope.OfDocument)
    InspectorSection(Panel.DOCUMENT, DOCUMENT) { DocumentRows(session) }
}

/** The places its sizes show to, and, with more than one part, what is said of parts that overlap. */
@Composable
private fun DocumentRows(session: Session) {
    // No name is cut short: the column is as wide as the longest.
    val measurer = rememberTextMeasurer()
    val longest =
        with(LocalDensity.current) { measurer.measure(labelText(OVERLAP_THRESHOLD), Ditto.type.body, maxLines = 1).size.width.toDp() }
    val names = maxOf(longest + NAME_GAP, Ditto.sizes.label)
    PropertyRows(column = remember(names) { LabelColumn(names) }) {
        DecimalsRow(session)
        // With one part there is nothing for it to overlap.
        if (session.document.parts.size > 1) CheckOverlapsRow(session)
        OverlapThresholdRow(session)
    }
}

// What stands between a name and its value.
private val NAME_GAP = 12.dp

/** The document as a whole: how it shows and checks sizes, the parameters every part reads, and its joints. */
@Composable
@NonRestartableComposable
private fun PanelStack.DocumentInspector(session: Session) {
    MainPanel(session, DOCUMENT, iconOf(session, Selection.Empty)) { DocumentRows(session) }
    ParametersSection(session, ParameterScope.OfDocument)
    JointsSection(session)
}

/**
 * The document's overlap warning threshold, a length typed like any other: overlaps no thicker than it are not warned
 * of; at 0 mm, every one is. Kept as typed and read exactly ([overlapThresholdOf]).
 */
@Composable
private fun OverlapThresholdRow(session: Session) = NumberField(
    OVERLAP_THRESHOLD,
    session.document.overlapThreshold,
    { text ->
        when (val checked = expressionCheck(emptyMap(), Dimension.LENGTH)(text)) {
            is FieldCheck.Valid -> if (isOverlapThreshold(checked.definition)) checked else FieldCheck.Invalid(THRESHOLD_WANTED)
            else -> checked
        }
    },
    session::setOverlapThreshold,
)

/**
 * Whether the document's parts are checked for overlaps: off, none is looked for, at no cost. Off in the settings, it
 * is off here too and not switched here.
 */
@Composable
private fun CheckOverlapsRow(session: Session) = OnOffRow(
    CHECK_OVERLAPS,
    session.checksCollisions && !session.document.ignoreOverlaps,
    session::checkOverlaps,
    tag = CHECK_OVERLAPS,
    // Why it cannot be switched here is a mark beside it, its tooltip saying where it is set (docs/ux-standards.md).
    mark = if (session.checksCollisions) null else ({ SetElsewhereMark(OVERLAPS_OFF_IN_SETTINGS) }),
    enabled = session.checksCollisions,
)

/** A mark beside a control whose value is set elsewhere, [where] its tooltip. */
@Composable
private fun SetElsewhereMark(where: String) = Tooltip(where) {
    Icon(Icons.Outlined.Settings, where, Modifier.padding(horizontal = 4.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Why the document's Check for overlaps cannot be switched on: the settings have it off. */
val OVERLAPS_OFF_IN_SETTINGS: String get() = Language.spoken.offInSettingsModelling()

/** The document's switch, and the settings', that has its parts' overlaps looked for, and its tag. */
val CHECK_OVERLAPS: String get() = Language.spoken.checkForOverlaps()

/** What the document's overlap warning threshold is called, and what it must be. */
val OVERLAP_THRESHOLD: String get() = Language.spoken.overlapWarningThreshold()
private val THRESHOLD_WANTED: String get() = Language.spoken.aLengthOfNothingOrMore()

/** The switch that holds a hinge, a slider or stops at one size, set at At, and what it does. */
val HOLD_AT_SIZE: String get() = Language.spoken.holdAtASize()
private val HOLD_AT_SIZE_TIP: String get() = Language.spoken.theJointStaysAtTheSize()

/** The switch that leaves a part, or every part in an assembly, out of the check for overlaps with other parts, and its tag. */
val SKIP_OVERLAP_CHECK: String get() = Language.spoken.skipOverlapCheck()

/** The document's joints, each a piece of one list, named with the parts it joins; pressed, it unfolds to how it holds them. */
@Composable
@NonRestartableComposable
private fun PanelStack.JointsSection(session: Session) {
    val joints = session.document.joints
    if (joints.isEmpty()) return
    val joined = session.joined()
    var open by remember(session) { mutableStateOf<Int?>(0) }
    InspectorSection(Panel.JOINTS, Language.spoken.joints()) {
        Pieces(
            joints.mapIndexed { index, joint ->
                {
                    PieceLine(Modifier.pointerTarget().clickable { open = index.takeIf { open != index } }) {
                        Text(joint.name, style = MaterialTheme.typography.bodyMedium)
                        val between = listOf(joint.a, joint.b).joinToString { session.document.part(it.part).name }
                        Caption(between, Modifier.weight(1f).wrapContentWidth(Alignment.End))
                        FieldButton(DittoIcons.Close, Language.spoken.deleteThisJointThePartsIt()) {
                            session.setJoints(joints.filterIndexed { at, _ -> at != index })
                        }
                    }
                    joined.problems[index]?.let { problem ->
                        PieceRows {
                            val hint = problem.remedy?.let(FailureWords::said)
                            FailureCard(
                                Failure(Language.spoken.doesNotHold(joint.name), FailureWords.said(problem.message), hint = hint),
                                inline = true,
                            )
                        }
                    }
                    if (open == index) PieceRows { JointRows(session, index, joint, redundant = index in joined.redundant) }
                }
            },
        )
    }
}

/** How [joint], the document's one at [index], holds its two ends: what they are, what kind it is, and how far it lets them go. */
@Composable
private fun JointRows(session: Session, index: Int, joint: Joint, redundant: Boolean) {
    val set = { changed: Joint ->
        val next = session.document.joints.mapIndexed { at, old -> if (at == index) changed else old }
        session.setJoints(next, index)?.let(session::refuse) ?: Unit
    }
    // Each end its face, or the origin of its part or of one of the part's elements.
    listOf(Language.spoken.first() to joint.a, Language.spoken.second() to joint.b).forEachIndexed { which, (label, end) ->
        val origins = listOf(PartFace.origin(end.part)) + session.document.part(end.part).elements.map { PartFace.origin(end.part, it.id) }
        val ends = listOfNotNull(end.takeUnless { it.isOrigin }) + origins
        ListChoice(label, ends, end, { Names.ofEnd(session.document.part(it.part), it) }) {
            set(if (which == 0) joint.copy(a = it) else joint.copy(b = it))
        }
    }
    // Stops stay stops, and a joint that holds the parts stays one.
    val kinds = JointKind.entries.filter { it.stops == joint.holds.stops }
    ListChoice(Language.spoken.joint(), kinds, joint.holds, { it.word.replaceFirstChar(Char::uppercase) }) { kind ->
        // A hinge or a slider starts free, its limits both nothing, in its own kind of size.
        val none = if (kind.length) startingSize(0.0) else Units.written.angle(0.0)
        set(if (kind.limits && kind != joint.holds) joint.copy(holds = kind, value = none, upTo = none) else joint.copy(holds = kind))
    }
    val ranges = joint.holds.limits || joint.holds.stops
    val check = expressionCheck(session.evaluation.parameters.ofDocument, if (joint.holds.length) Dimension.LENGTH else Dimension.ANGLE)
    if (ranges) {
        // Limits the same are none: it turns or slides freely.
        PropertyRow(Language.spoken.range()) {
            ValueField(Language.spoken.from(), joint.value, check, { set(joint.copy(value = it)) }, Modifier.weight(1f))
            ValueField(Language.spoken.to(), joint.upTo, check, { set(joint.copy(upTo = it)) }, Modifier.weight(1f))
        }
        // It can hold the parts at a size between them: a hinge set to an angle, a slider to a travel.
        OnOffRow(HOLD_AT_SIZE, joint.at != null, { session.drive(index, if (it) joint.value else null) }, tip = HOLD_AT_SIZE_TIP)
        joint.at?.let { at -> NumberField(Language.spoken.at(), at, check, { session.drive(index, it) }) }
    } else if (joint.holds.sized) {
        val label = if (joint.holds.length) Language.spoken.distance() else Language.spoken.angle()
        NumberField(label, joint.value, check, { set(joint.copy(value = it)) })
    }
    if (redundant) Caption(REDUNDANT)
    if (ranges) session.view.stopped?.let { Caption(it) }
    if (joint.holds.stops || (joint.holds.limits && joint.value != joint.upTo)) {
        val scope = rememberCoroutineScope()
        Button(SWEEP, { scope.launch { session.sweep(index) } }, icon = Icons.Outlined.PlayArrow)
    }
}

@Composable
@NonRestartableComposable
private fun PanelStack.Problems(session: Session, result: Session.PartResult, fixing: Boolean) {
    if (result.evaluation.problems.isEmpty()) return
    InspectorSection(Panel.PROBLEMS, PROBLEMS) {
        result.evaluation.problems.forEach { FailureCard(session.failureOf(it, result.part, fixing), inline = true) }
    }
}

/** An element: where it is, what can be done to it, what its volumes do, what it acts on and what it follows. */
@Composable
@NonRestartableComposable
private fun PanelStack.ElementInspector(session: Session, element: Element) {
    val part = session.part
    // An instance is an element as its source is, linked to it: what it holds is the source's, edited there.
    val source = part.sourceOf(element.id).takeIf { it != element.id }?.let(part::element)
    val marks: @Composable RowScope.() -> Unit = { source?.let { InstanceMark(session, Selection.Element(it.id), it.name) } }
    MainPanel(session, element.name, iconOf(session, Selection.Element(element.id)), marks, Selection.Element(element.id)) {
        val unlinking = when {
            source != null -> independentAction(session, part.whyNotUnlinkable(element.id))
            session.hasLinks(element.id) -> unlinkAction(session, session.linkChoices(element.id)) { session.unlink(element.id) }
            else -> null
        }
        LinkChoicesMenu(session, session.linkChoices(element.id), { session.unlink(element.id) }) {
            ActionRow(
                listOfNotNull(
                    Action(EDIT_TITLE, DittoIcons.Edit) { session.view.enter(element.id) },
                    unlinking,
                    Action(RELINK_TITLE, Icons.Outlined.Link) { session.relink(element.id) }.takeIf { session.canRelink(element.id) },
                    Action(DELETE_TITLE, DittoIcons.Delete, ButtonKind.Delete) { session.deleteElement(element.id) },
                ),
            )
        }
        // Where all it holds stands, from where what holds it stands: its location and rotation.
        StandingFields(session, Selection.Element(element.id))
        // Its volumes one solid wherever they meet, or each its own, the tooltip saying which; an instance's as its source's.
        if (source == null) {
            OnOffRow(COMBINE_CHILDREN, element.joined, {
                session.setJoined(element.id, it)
            }, "$COMBINE_CHILDREN_TAG:${element.id.value}", COMBINE_CHILDREN_TIP)
            // What its one volume does, as a volume's Type says, and the volumes it acts on (owner, 2026-11-25).
            Box(Modifier.testTag("$ELEMENT_MAKES_TAG:${element.id.value}")) {
                Choice(ELEMENT_MAKES, Makes.entries, Makes.of(element.operation), Makes::label, Makes::icon, Makes::colour) {
                    session.setElementMakes(element.id, it)
                }
            }
        }
        VolumeReading(session)
    }
    if (source == null && element.operation.targets != null) {
        TargetsSection(session, (session.evaluation.acted[element.id] as? FeatureOutcome.Done)?.targets?.decisions.orEmpty()) { body, on ->
            session.setElementActsOn(element.id, body, on)
        }
    }
    SnapLinksSection(session, session.active, HandleOwner.Element(element.id))
    val inside = part.within(source?.id ?: element.id)
    ProblemsFoot(session) { problem -> part.featureOrNull(problem.feature)?.element in inside }
}

/** [id]'s definition to edit, with what places it and its pieces, then what it acts on, holds and follows; [above] stands first. */
@Composable
@NonRestartableComposable
private fun PanelStack.FeatureInspector(session: Session, id: FeatureId, above: @Composable ColumnScope.() -> Unit = {}) {
    SideEffect { PanelWork.seen("FeatureInspector") }
    // Taken by its id, and what stands here reads by value the one thing of it each shows: a number of it edited every
    // frame, as a drag does, composes again only what shows that number.
    val head = watched(session, id) { session.part.featureOrNull(id)?.let { FeatureHead.of(session, it) } } ?: return
    val declared = rememberDeclared(session, id)
    val marks: @Composable RowScope.() -> Unit = {
        head.copied?.let { (source, name) -> InstanceMark(session, Selection.Feature(source), name) }
    }
    // Controls before calculations (docs/ux-standards.md §13): what it reads, under all that edits it, in the last panel.
    val last = watched(session, id) { session.lastPartOf(id, head.links, declared.value) }
    val readings: @Composable ColumnScope.() -> Unit = {
        FeatureReadingsOf(session, id)
        VolumeReading(session)
    }
    val awaits = watched(session, id) { session.awaitsItsPick == id }
    val tool = watched(session) { session.openTool() is OpenTool.Operation } || awaits
    // A tool shows what it sets; where what it makes stands, its material and its readings show once it is applied.
    val whole = watched(session, id) { !tool || session.part.featureOrNull(id)?.definition?.placedByItself != false }
    MainPanel(session, head.name, head.icon, marks, Selection.Feature(id)) {
        above()
        if (head.suppressed) Caption(Language.spoken.suppressed())
        // Why it failed stands over the values that may mend it; its card has its edit, suppress and delete.
        // Code that failed says so under itself, where it is; one that waits for a pick has not failed.
        head.failed?.takeIf { it.source == null && !awaits }?.let { FailureCard(session.failureOf(it), inline = true) }
        if (whole) FeatureButtons(session, id, head)
        if (awaits) Caption(watched(session) { session.openTool()?.let(session::waitsFor).orEmpty() })
        PickRows(session)
        DefinitionEditor(session, id, declared)
        if (whole && head.stands) StandingFields(session, Selection.Feature(id))
        head.heldAt?.let { ReadRow(LOCATION_ROW, it) }
        head.heldTurned?.let { ReadRow(ROTATION_ROW, it) }
        if (whole && head.makes) VolumeMaterialRow(session, id, head.material)
        if (whole && last == InspectorPart.MAIN) readings()
        if (tool) CodeParts(session, id, declared, inTool = true)
    }
    if (!tool) CodeParts(session, id, declared, inTool = false)
    DefinitionSections(session, id, declared, last, if (whole) readings else ({}))
    // A face's rotation is an attribute of what it belongs to: edited where that is, never apart.
    if (head.adjusts) FeatureFaceAdjustments(session, id)
    if (whole && head.links) LinksSection(session, id, readings)
    // Made, but with a problem a check of what it made found: said at its foot, as every failure is somewhere it can be read.
    if (!head.failing && head.problems) ProblemsFoot(session) { it.feature == id }
}

/** Whether what this makes is placed by its own location, as a box, a solid from a file or code is, not by what an operation works on. */
private val FeatureDefinition.placedByItself: Boolean
    get() = when (this) {
        is ExtrudeFeature -> profile is ProfileDefinition.Drawn
        is BlendFeature, is ShellFeature, is DraftFeature, is PatternFeature, is MirrorFeature, is SweepFeature, is LoftFeature -> false
        is RevolveFeature -> profile is ProfileDefinition.Drawn
        else -> true
    }

/**
 * What a feature's inspector shows of it apart from its definition, compared by value: an edit of its numbers leaves
 * this as it was. Whether it has links, problems or anything it stands at says whether those sections are composed at
 * all, so none of them is composed again for an edit while it shows nothing.
 */
private data class FeatureHead(
    val name: String,
    val icon: ImageVector,
    val sketch: Boolean,
    val copied: Pair<FeatureId, String>?,
    val suppressed: Boolean,
    val failing: Boolean,
    val failed: Problem?,
    val adjusts: Boolean,
    val stands: Boolean,
    /** Where construction its links hold stands, shown and not set: they say where. */
    val heldAt: String?,
    val heldTurned: String?,
    val makes: Boolean,
    val material: Material?,
    val links: Boolean,
    val problems: Boolean,
) {
    companion object {
        fun of(session: Session, feature: Feature): FeatureHead {
            val part = session.part
            val id = feature.id
            return FeatureHead(
                feature.name,
                iconOf(feature, session.wayOf(feature)),
                feature.definition is SketchFeature,
                feature.link?.let { part.featureOrNull(it.source) }?.let { it.id to it.name },
                feature.suppressed,
                session.failsOrWarns(feature),
                (session.evaluation.outcomes[id] as? FeatureOutcome.Failed)?.problem,
                feature.rotationsHeld.isNotEmpty() || feature.locationsHeld.isNotEmpty(),
                session.moversOf(Selection.Feature(id)).size == 1 && !session.constructionAsMade(id),
                session.heldPlaceOf(id),
                session.heldRotationOf(id),
                session.evaluation.bodies.keys.any { it.creator == id },
                feature.material,
                part.linksOf(id).isNotEmpty() || part.frozenOf(id).isNotEmpty() ||
                    session.document.snapLinksOf(part.id, HandleOwner.Feature(id)).isNotEmpty(),
                session.failedProblems().any { it.feature == id },
            )
        }
    }
}

/** What edits [id]'s [definition]: its [declared] values, a sketch's state, a face delete's faces. */
@Composable
private fun DefinitionEditor(session: Session, id: FeatureId, declared: State<DeclaredInputs?>) {
    SideEffect { PanelWork.seen("DefinitionEditor") }
    val definition = watched(session, id) { session.part.featureOrNull(id)?.definition } ?: return
    declared.value?.let { DeclaredValues(session, id, definition, it) }
    if (definition is SketchFeature) SketchEditor(session, id, definition.sketch)
    if (definition is FaceDeleteFeature) FaceDeleteEditor(session, definition)
}

/** The parts of the definition of [id] that are panels of their own: what it acts on, its constraints, its profiles. */
@Composable
@NonRestartableComposable
private fun PanelStack.DefinitionSections(
    session: Session,
    id: FeatureId,
    declared: State<DeclaredInputs?>,
    last: InspectorPart,
    readings: @Composable ColumnScope.() -> Unit,
) {
    fun footOf(part: InspectorPart): @Composable ColumnScope.() -> Unit = if (part == last) readings else ({})
    rememberThose(declared) {
        it.constrains || it.scoped
    }.value?.let { DeclaredSections(session, id, it, footOf(InspectorPart.VOLUMES), footOf(InspectorPart.HELD)) }
    watched(session, id) {
        session.part.featureOrNull(id)?.definition as? LoftFeature
    }?.let { LoftProfiles(session, id, it, footOf(InspectorPart.PROFILES)) }
    watched(session, id) { session.part.featureOrNull(id)?.definition as? SketchFeature }?.let {
        SketchConstraints(session, id, it.sketch, foot = footOf(InspectorPart.CONSTRAINTS))
    }
}

/** The panels a feature's inspector is made of, top to bottom. */
private enum class InspectorPart { MAIN, VOLUMES, HELD, PROFILES, CONSTRAINTS, LINKS }

/** The last panel the inspector of [id] has, with [links] or not, for what it [declared]. */
private fun Session.lastPartOf(id: FeatureId, links: Boolean, declared: DeclaredInputs?): InspectorPart {
    val definition = part.featureOrNull(id)?.definition
    val targets = declared?.values.orEmpty().any { it.scoped }
    return when {
        links -> InspectorPart.LINKS
        (definition as? SketchFeature)?.sketch?.constraints?.isNotEmpty() == true -> InspectorPart.CONSTRAINTS
        (definition as? LoftFeature)?.profiles?.isNotEmpty() == true -> InspectorPart.PROFILES
        declared?.those { it.constrains }?.isNotEmpty() == true -> InspectorPart.HELD
        targets && evaluation.targetsOf(id)?.decisions?.isNotEmpty() == true -> InspectorPart.VOLUMES
        else -> InspectorPart.MAIN
    }
}

/** The adjustments of faces [id] holds. */
@Composable
@NonRestartableComposable
private fun PanelStack.FeatureFaceAdjustments(session: Session, id: FeatureId) {
    val feature = watched(session, id) { session.part.featureOrNull(id) } ?: return
    FaceAdjustments(session, listOf(feature), { _, _ -> true })
}

/**
 * The problems found in what is selected that [ours] takes, each the failure card that says what, where, why and what
 * may mend it, under all else (report 694): where a marker, a row's icon or the status line said one, it is read here.
 */
@Composable
@NonRestartableComposable
private fun PanelStack.ProblemsFoot(session: Session, ours: (Problem) -> Boolean) {
    val problems = watched(session) { session.failedProblems().filter(ours) }
    if (problems.isEmpty()) return
    InspectorSection(Panel.PROBLEMS, PROBLEMS) {
        problems.forEach { FailureCard(session.failureOf(it), inline = true, actions = false) }
    }
}

/** What the list of problems found in what is selected is headed. */
internal val PROBLEMS: String get() = Language.spoken.problems()

/** A solid read from a file: the file, and how many volumes it gave where it holds a whole file. */
@Composable
private fun FileReadings(session: Session, feature: FeatureId, definition: ImportedFeature) {
    ReadRow(Language.spoken.from(), definition.file)
    if (definition.placing != null) return
    watched(session, feature) {
        session.evaluation.outcomes[feature] as? FeatureOutcome.Done
    }?.let { ReadRow(Language.spoken.volumes(), "${it.created.size}") }
}

/** What [feature] has that is read, not edited: what it acts on and how many of each, under every control of it. */
@Composable
private fun FeatureReadingsOf(session: Session, id: FeatureId) {
    // Read by value, what each row says: an edit of a number of it that leaves them as they were composes none of them again.
    val imported = watched(session, id) { (session.part.featureOrNull(id)?.definition as? ImportedFeature)?.takeIf { it.fromFile } }
    if (imported != null) {
        FileReadings(session, id, imported)
        ImportProblems(session, id)
        return
    }
    val rows = watched(session, id) { session.part.featureOrNull(id)?.let { readingsOf(session, it) }.orEmpty() }
    rows.forEach { (label, value) -> ReadRow(label, value) }
}

/** What [feature] has that is read, not edited, each a label and what it says: what it acts on and how many of each. */
private fun readingsOf(session: Session, feature: Feature): List<Pair<String, String>> = when (val definition = feature.definition) {
    is ShellFeature -> listOf(Language.spoken.openFaces() to "${definition.open.size}")
    is FaceDeleteFeature -> listOf(Language.spoken.faces() to "${definition.faces.size}")
    is FaceConstraintFeature -> listOf(Language.spoken.linkedTo() to Names.ofFace(session.part, definition.held.value, session.evaluation))
    is PatternFeature -> listOf(Language.spoken.repeats() to session.repeatedName(definition.source, definition.body))
    is MirrorFeature -> listOf(Language.spoken.reflects() to session.repeatedName(definition.source, definition.body))
    is BlendFeature -> {
        // What it rounds, and the faces it made and the volumes they are on, as the model shows them.
        val made = facesMadeBy(session, feature.id)
        listOf(
            Language.spoken.edges() to "${definition.edgesNamed.size}",
            Language.spoken.faces() to "${made.size}",
            Language.spoken.volumes() to "${made.distinctBy { it.body }.size}",
        )
    }
    else -> emptyList()
}

/** An element's switch that makes its volumes one solid, and what its tooltip says it does. */
val COMBINE_CHILDREN: String get() = Language.spoken.combineChildren()

/** The label of what a composite element's one volume does, as a volume's is. */
val ELEMENT_MAKES: String get() = Language.spoken.type()

/** The tag of an element's Type, before its id. */
const val ELEMENT_MAKES_TAG = "element-makes"
val COMBINE_CHILDREN_TIP: String get() =
    Language.spoken.onEveryVolumeInsideThisElement()

/** The tag of an element's Combine children switch, before its id. */
const val COMBINE_CHILDREN_TAG = "combine-children"

/** What each of an element's actions says it does. */
val ELEMENT_EDIT_TIP: String get() = Language.spoken.openThisElementToEditWhat()
val ELEMENT_UNLINK_TIP: String get() = Language.spoken.cutThisElementSLinksAn()
val FEATURE_UNLINK_TIP: String get() = Language.spoken.cutThisElementSLinksIt()
val COPY_UNLINK_TIP: String get() = Language.spoken.unlinkACopyIntoAnElement()
val ELEMENT_RELINK_TIP: String get() = Language.spoken.makeThisElementSCopiesInstances()
val ELEMENT_DELETE_TIP: String get() = Language.spoken.deleteThisElementAndEverythingInside()

/** What an instance says it is: an instance of [source], edited there. */
fun instanceCaption(source: String) = Language.spoken.instanceOf(source)

/** The mark beside an instance's name: the link, its tooltip naming [source], a click selecting it (regression case 621). */
@Composable
private fun InstanceMark(session: Session, source: Selection, name: String) =
    InheritedMark(session, source, Icons.Outlined.Link, instanceCaption(name))

/** Make independent, for the instance selected; why it cannot be stands in its own words (regression case 621). */
private fun independentAction(session: Session, whyNot: String? = null) = Action(
    whyNot?.let { "$CANNOT_MAKE_INDEPENDENT: $it" } ?: MAKE_INDEPENDENT_TITLE,
    Icons.Outlined.LinkOff,
    enabled = whyNot == null && session.instanceSelected(),
) { session.makeIndependent() }

/** What an instance that cannot be made independent says before why. */
val CANNOT_MAKE_INDEPENDENT: String get() = Language.spoken.cannotBeMadeIndependent()

/** The mark beside a reflected part's name, whose tooltip says what that is. */
@Composable
private fun ReflectedMark() = Tooltip(REFLECTED_TIP) {
    Icon(
        Icons.Outlined.Flip,
        REFLECTED_TIP,
        Modifier.padding(horizontal = 6.dp).size(16.dp).testTag(REFLECTED_MARK),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Marks a reflected part's mark. */
const val REFLECTED_MARK = "reflected-mark"

/** What can be done to [feature], under its name, before what defines it (report 373); its failure's card has the rest where it failed. */
@Composable
private fun FeatureButtons(session: Session, feature: FeatureId, head: FeatureHead) {
    // One being made now has nothing yet to suppress or delete: Cancel takes its making back (UX-30).
    val making = session.operationMaking && session.view.operation == feature
    // Read by value: an edit that leaves which of these it has as they were composes none of the row again.
    val opens = watched(session, feature) { opening(session, Selection.Feature(feature)) != null }
    val independent = watched(session, feature) { session.part.featureOrNull(feature)?.link != null }
    val read = watched(session) { session.selectedIsRead() }
    val linked = watched(session, feature) { session.isLinked(feature) || session.unlinkableCopies(feature).isNotEmpty() }
    val cuts =
        watched(session, feature) { session.part.featureOrNull(feature)?.let { session.linkChoices(feature) }.orEmpty().map { it.label } }
    val choices = cuts.mapIndexed { at, label -> LinkChoice(label) { session.linkChoices(feature).getOrNull(at)?.cut?.invoke() } }
    val converts = watched(session) { if (read) session.selectedConverts() to session.convertTip() else null }
    val actions = listOfNotNull(
        // Into the feature's own edit context, as a double click on it goes (report 359).
        Action(EDIT_TITLE, DittoIcons.Edit, if (head.sketch) ButtonKind.Main else ButtonKind.Plain) {
            opening(session, Selection.Feature(feature))?.invoke()
        }.takeIf { opens && !head.failing },
        suppressAction(head.suppressed) { session.update(feature) { it.copy(suppressed = !head.suppressed) } }.takeIf {
            !making &&
                !head.failing
        },
        // What it is made again as, or why it cannot be, in the button's own words (regression case 621).
        converts?.let { (can, tip) -> Action(tip ?: CONVERT_TITLE, Icons.Outlined.Autorenew, enabled = can) { session.convertSelected() } },
        if (independent) independentAction(session) else null,
        unlinkAction(session, choices) { session.unlink(feature) }.takeIf { linked },
        Action(DELETE_TITLE, DittoIcons.Delete, ButtonKind.Delete) { session.delete(feature) }.takeIf { !making && !head.failing },
    )
    if (actions.isEmpty()) return
    LinkChoicesMenu(session, choices, { session.unlink(feature) }) { ActionRow(actions) }
}

/**
 * Whether [feature] shows a failure card in the inspector, which has its edit, suppress and delete: it failed, or it is a
 * solid read from a file in which the check found something wrong.
 */
private fun Session.failsOrWarns(feature: Feature): Boolean = evaluation.outcomes[feature.id] is FeatureOutcome.Failed ||
    ((feature.definition as? ImportedFeature)?.fromFile == true && evaluation.problems.any { it.feature == feature.id })

/**
 * What the volumes [feature] makes look like: the material the user chose, or else the colours a file gave them, or
 * else the part's colour, which they inherit. A feature that makes no volume has none.
 */
@Composable
private fun VolumeMaterialRow(session: Session, feature: FeatureId, material: Material?) {
    val body = watched(session, feature) { session.evaluation.bodies.keys.firstOrNull { it.creator == feature } } ?: return
    val group = watched(session, body) { session.painting.groupOf(body) }
    val given = if (group == null) watched(session, body) { session.evaluation.givenColours[body]?.body } else null
    // Where the user chose one, what shows without it matters only to say where it would come from.
    MaterialRow(
        MATERIAL,
        material,
        given?.let(::Material) ?: inheritedMaterial(watched(session) { session.painting.partColour }),
        if (given != null) Language.spoken.fromTheFile() else Language.spoken.thePartS(),
        session::beginGesture,
        session::endGesture,
    ) { picked -> session.update(feature) { it.copy(material = picked) } }
}

/** What [face] looks like: the material the user chose, kept by the feature that made its volume, or else its volume's. */
@Composable
private fun FaceMaterialRow(session: Session, face: FaceKey) {
    val body = BodyId(face.body)
    val maker = session.part.featureOrNull(body.creator) ?: return
    val name = face.name
    val fromFile = if (session.painting.groupOf(body) == null) session.evaluation.givenColours[body]?.faces?.get(name) else null
    val volume = session.painting.materialOf(body)
        ?: session.scene.body(face.body)?.let {
            Material(Colour(it.color.red, it.color.green, it.color.blue), it.finish.metallic, it.finish.roughness)
        }
        ?: return
    MaterialRow(
        MATERIAL,
        maker.faceMaterials[name.value],
        fromFile?.let(::Material) ?: volume,
        if (fromFile != null) Language.spoken.fromTheFile() else Language.spoken.theVolumeS(),
        session::beginGesture,
        session::endGesture,
    ) { picked ->
        session.update(maker.id) { current ->
            val faces = if (picked == null) current.faceMaterials - name.value else current.faceMaterials + (name.value to picked)
            current.copy(faceMaterials = faces)
        }
    }
}

/** What the inspector calls a volume's or a face's material. */
internal val MATERIAL: String get() = Language.spoken.material()

/** What the check found wrong with a solid read from a file, where it was made. */
@Composable
private fun ImportProblems(session: Session, feature: FeatureId) {
    val outcome = watched(session, feature) { session.evaluation.outcomes[feature] }
    if (outcome is FeatureOutcome.Failed) return
    watched(session, feature) {
        session.evaluation.problems.filter { it.feature == feature }
    }.forEachIndexed { index, problem -> FailureCard(session.failureOf(problem), inline = true, actions = index == 0) }
}

/** Faces deleted from a solid, the gap healed: the faces it took out. */
@Composable
private fun FaceDeleteEditor(session: Session, definition: FaceDeleteFeature) {
    Caption(Language.spoken.deleted(definition.faces.joinToString { Names.ofFace(session.part, it.value, session.evaluation) }))
}

// Said of a joint the others already hold.
internal val REDUNDANT: String get() = Language.spoken.alreadyFixedByTheOtherJoints()

/**
 * The second direction [pattern]'s rows go first: square to a row along X or Z, Y; to one along Y, X; the rows half as
 * far again apart as what it repeats is wide that way, so they stand apart as its copies do.
 */
internal fun Session.rowsAcross(pattern: PatternFeature): Across {
    val axis = if ((pattern.placement as? Placement.Along)?.axis == Axis.Y) Axis.X else Axis.Y
    val bounds = volumesOf(Repeated(pattern.source, pattern.body)).map { it.bounds }.reduceOrNull(Aabb::union)
    return bounds?.let { Across(axis = axis, spacing = "${spacingOf(it, axis)} mm") } ?: Across(axis = axis)
}

/** What a pattern or a mirror repeats, as the elements panel names it: the body picked, or the feature. */
private fun Session.repeatedName(source: FeatureId, body: BodyId?): String =
    body?.let { bodyName(this, it.value) } ?: part.featureOrNull(source)?.name ?: source.value

/** Marks the switch of a volume an element acts on, or is kept from, by the volume's id. */
const val ACTS_ON = "acts-on"

/**
 * The volumes an element or a feature acts on, [rows], found from where it stands, each saying why it is in or out and
 * with a switch that keeps it out, or lets in one its tool volume only touches, whatever stands there; one kept out or
 * only touched stays listed, to be let in. A part of hundreds lists the few it is about. [foot] stands under them.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.TargetsSection(
    session: Session,
    rows: List<TargetDecision>,
    foot: @Composable ColumnScope.() -> Unit = {},
    switch: (BodyId, Boolean) -> Unit,
) {
    if (rows.isEmpty()) return
    InspectorSection(Panel.VOLUMES, Language.spoken.volumes()) {
        Pieces(
            rows.map { decision ->
                {
                    val name = bodyName(session, decision.body.value)
                    val ink = MaterialTheme.colorScheme.run { if (decision.included) onSurface else onSurfaceVariant }
                    PieceLine {
                        Text(
                            name,
                            Modifier.weight(1f),
                            ink,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Caption(whyActsOn(decision.reason), Modifier.testTag("$ACTS_ON_WHY:${decision.body.value}"))
                        OnOff(decision.included, { switch(decision.body, it) }, name, Modifier.testTag("$ACTS_ON:${decision.body.value}"))
                    }
                }
            },
        )
        foot()
    }
}

/** Marks the words saying why a volume is acted on, or not, by the volume's id. */
const val ACTS_ON_WHY = "acts-on-why"

/** Why an element acts on a volume, or does not, as its row in the inspector says it: of the volume, in a few plain words. */
internal fun whyActsOn(reason: TargetReason): String = when (reason) {
    TargetReason.OVERLAPS -> Language.spoken.overlaps()
    TargetReason.CROSSES -> Language.spoken.crossedByThePlane()
    TargetReason.LISTED -> Language.spoken.listed()
    TargetReason.FORCED_IN -> Language.spoken.switchedOnByYou()
    TargetReason.EXCLUDED -> Language.spoken.switchedOffByYou()
    TargetReason.NOT_LISTED -> Language.spoken.notListed()
    TargetReason.APART -> Language.spoken.doesNotOverlap()
    TargetReason.SHARES_FACE -> Language.spoken.sharesAFace()
    TargetReason.TOUCHES_ONLY -> Language.spoken.onlyTouches()
}

@Composable
@NonRestartableComposable
private fun PanelStack.BodyInspector(session: Session, body: BodyId) {
    val composition = compositionOf(session.part, session.evaluation).firstOrNull { it.body == body } ?: return
    MainPanel(session, bodyName(session, body.value), iconOf(session, Selection.Body(body))) {
        BodyRows(session, body)
        VolumeReading(session)
    }
    val makers = composition.volumes.map { it.feature }.toSet() + body.creator
    ProblemsFoot(session) { it.feature in makers }
}

/** Whether volume [body] shows, with what shows it alone or not at all, where it stands and what it is made of. */
@Composable
private fun BodyRows(session: Session, body: BodyId) {
    val hidden = body in session.view.hidden
    val showing = Showing(setOf(body))
    Caption(if (hidden) Language.spoken.hidden() else Language.spoken.shown())
    ActionRow(
        listOf(
            Action(if (hidden) SHOW_TITLE else HIDE_TITLE, if (hidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff) {
                session.view.setHidden(showing, !hidden)
            },
            Action(ISOLATE_TITLE, Icons.Outlined.CenterFocusStrong) { session.view.isolate(showing) },
        ),
    )
    StandingFields(session, Selection.Feature(body.creator))
    session.part.featureOrNull(body.creator)?.let { VolumeMaterialRow(session, it.id, it.material) }
}

@Composable
@NonRestartableComposable
private fun PanelStack.FacesInspector(session: Session, selection: Selection.Faces) {
    SideEffect { PanelWork.inspector++ }
    SideEffect { PanelWork.seen("FacesInspector") }
    val title = watched(session, selection) { inspectorTitle(session, selection) }
    val icon = watched(session, selection) { iconOf(session, selection) }
    // Several faces: what relates two of them, and what they measure together.
    if (selection.faces.size > 1) {
        return MainPanel(session, title, icon) {
            PickedOn(session, selection)
            FacesTogether(session, selection)
        }
    }
    val face = selection.faces.singleOrNull() ?: return
    // Read so that an edit of another feature, as each frame of a drag elsewhere, composes none of this again.
    val maker = watched(session, selection) { session.featureShownFor(selection)?.let { id -> session.part.featureOrNull(id) } }
    // What adjusts this face, wherever it is held: what made it, or an extension or cut of it (report 672).
    val shows = { adjusted: FaceReference, body: BodyId? ->
        FaceName(adjusted.value) in face.origins &&
            (body == null || body.value == face.body)
    }
    val holders = watched(session, face) {
        session.part.features.filter { holder ->
            holder.rotationsHeld.any { shows(it.face, it.body) } || holder.locationsHeld.any { shows(it.face, it.body) }
        }
    }
    val sizes = watched(session, face) { faceSizesOf(session, face) }
    val readings: @Composable ColumnScope.() -> Unit = { FaceReadings(session, maker, face, sizes.filter { it.size == null }) }
    // A face is not its element: only the element's numbers that move this face stand here (report 531): an extrusion's
    // far end its extent and distance, any face the sizes of it its element's numbers drive.
    MainPanel(session, title, icon) {
        PickedOn(session, selection)
        // A face of elements that are one solid is that solid's: no one of them gives it a size.
        maker?.let { FaceSizeRows(session, it, face, sizes.filter { size -> size.size != null }) }
        if (holders.isEmpty()) readings()
    }
    FaceAdjustments(session, holders, shows, readings)
}

/** What several faces picked are to each other, and what they measure together. */
@Composable
private fun FacesTogether(session: Session, selection: Selection.Faces) {
    val bodies = selection.faces.map { it.body }.distinct()
    // On one volume its row names it; on several, how many there are.
    if (bodies.size > 1) Caption(Language.spoken.facesOnVolumes(selection.faces.size, bodies.size))
    val shown = session.view.shown
    remember(shown, selection.faces) { relationsOf(shown, selection.faces, Units.shown) }.forEach { ReadRow(it.kind.label, it.text) }
    // Three or more: how they all stand, where alike, and where their middle is.
    if (selection.faces.size > 2) {
        remember(shown, selection.faces) { sharedArrangement(selection.faces.map(shown::asDrawn), Units.shown) }?.let {
            ReadRow(RelationKind.ARRANGEMENT.label, "All ${it.word.lowercase()}")
        }
    }
    val measures = session.view.faceMeasures
    val faces = remember(selection.faces) { selection.faces.map { it.face } }
    // Where they are drawn: a part placed among others draws its solid's own volume moved.
    val drawn = remember(shown, selection.faces) { selection.faces.map(shown::asDrawn) }
    ReadRow(CENTROID, measures.drawnCentroidOf(drawn)?.let { pointText(it, Units.shown) } ?: MEASURING)
    ReadRow(Language.spoken.totalArea(), measures.areaOf(faces)?.let(Units.shown::area) ?: MEASURING)
    ReadRow(Language.spoken.outline(), Units.shown.length(remember(selection.faces) { outlineOf(selection.faces) }))
}

/** What [face] is to look at and to read: its material, the [own] sizes nothing drives, where it stands and what it measures. */
@Composable
private fun FaceReadings(session: Session, maker: Feature?, face: FaceKey, own: List<FaceSizeRow>) {
    FaceMaterialRow(session, face)
    own.forEach { ReadRow(it.label, it.text) }
    // A flat round face: where its centre is and which way it faces, against the model's axes. A curved one shows
    // neither, nor its diameter: its radius stands among its sizes already (report 673).
    val measures = session.view.faceMeasures
    if (face.isOn(Plane::class) && remember(face) { isRound(face) }) {
        // Where it is drawn: a part placed among others draws its solid's own volume moved.
        val drawn = session.view.shown.asDrawn(face)
        val round = roundOf(face) { measures.centroidOf(listOf(it.face)) }
        ReadRow(CENTRE, round?.let { pointText(drawn.drawnAt(it.centre), Units.shown) } ?: MEASURING)
        remember(face) { roundAxisOf(face) }?.let(drawn::drawnAlong)?.let { axis ->
            ReadRow(NORMAL, axisAnglesText(axis, Units.shown))
            // Against its own sketch's axes too, where that sketch leans: the angles it was drawn to.
            maker?.let(session::localAxesOf)?.let { local -> ReadRow(LOCAL_NORMAL, axisAnglesText(axis, local, Units.shown)) }
        }
    }
    // Any face's area and perimeter, to read: too rarely wanted to stand on the model.
    ReadRow(Language.spoken.area(), measures.areaOf(listOf(face.face))?.let(Units.shown::area) ?: MEASURING)
    ReadRow(Language.spoken.perimeter(), Units.shown.length(remember(face) { outlineOf(listOf(face)) }))
}

/** One size of a picked face: what it is called, its value as shown, and the element's number it is, where one drives it. */
private class FaceSizeRow(val label: String, val text: String, val size: DrivenSize?) {
    // Alike where what is shown is: a size worked out again, as at each turn of the view, composes nothing again.
    override fun equals(other: Any?) =
        other is FaceSizeRow && other.label == label && other.text == text && other.size?.expression == size?.expression

    override fun hashCode() = label.hashCode() * HASH + text.hashCode()
}

private const val HASH = 31

/** [face]'s sizes, main ones first: those its element's numbers drive, each with the number, and those only read. */
private fun faceSizesOf(session: Session, face: FaceKey): List<FaceSizeRow> {
    var side = 0
    return session.faceSizeFields(face).map { (own, size) ->
        if (size != null && !size.measured) {
            FaceSizeRow(size.label, size.expression, size)
        } else {
            val label = when {
                own is Annotation.Radius -> Language.spoken.radius()
                // A curved face's other size runs along it: a cylinder's height.
                !face.isOn(Plane::class) -> Language.spoken.height()
                else -> FACE_SIDES.getOrElse(side++) { Language.spoken.size() }
            }
            FaceSizeRow(label, own.text, null)
        }
    }
}

/** The numbers of [maker] that move [face], [driven], to edit: an extrusion's far end its extent and distance, and no other face. */
@Composable
private fun FaceSizeRows(session: Session, maker: Feature, face: FaceKey, driven: List<FaceSizeRow>) {
    val chamfer = (maker.definition as? BlendFeature)?.takeIf { it.shape == BlendShape.CHAMFER }
    if (chamfer != null) ChamferFields(session, maker.id, chamfer, driven.firstOrNull()?.size?.half)
    driven.distinctBy { it.label }.filterNot { it.label == DISTANCE || it.label == SizeField.SECOND_DISTANCE.label }.forEach { row ->
        val size = checkNotNull(row.size)
        NumberField(row.label, row.text, expressionCheck(parametersInScope(session), size.dimension), {
            session.setDrivenSize(maker.id, size, it, on = face)
        })
    }
    val extrusion = maker.definition as? ExtrudeFeature
    if (extrusion != null && isFarEnd(face)) DeclaredFields(session, maker.id, DeclaredInputs(extrusion.extentValues(session)))
}

@Composable
internal fun ChamferFields(session: Session, id: FeatureId, blend: BlendFeature, half: FaceReference?) {
    val scope = parametersInScope(session)
    val sizes = ChamferDistances(blend, half, scope)
    var mode by remember(session, id, half) { mutableStateOf(SizeField.SECOND_DISTANCE) }
    val length = expressionCheck(scope, Dimension.LENGTH)
    val shown = if (sizes.angle == null) SizeField.SECOND_DISTANCE else mode
    NumberField(DISTANCE, sizes.first, length, { written ->
        val set = { text: String -> session.dragTo(id, sizes.firstChanges(text, shown)) }
        if (half == null && shown == SizeField.SECOND_DISTANCE && sizes.first.trim() in scope) {
            session.writeSize(sizes.first, written, set)
        } else {
            set(written)
        }
    })
    if (sizes.angle != null) {
        Choice(Language.spoken.size(), listOf(SizeField.SECOND_DISTANCE, SizeField.ANGLE), shown, { it.label }) { mode = it }
    }
    key(shown) {
        val angle = shown == SizeField.ANGLE
        NumberField(
            shown.label,
            if (angle) checkNotNull(sizes.angle) else sizes.second,
            if (angle) sizes::checkAngle else length,
            { session.dragTo(id, listOf(sizes.edit(shown, it))) },
        )
    }
}

private val DISTANCE: String get() = Language.spoken.distance()

/**
 * What picked edges measure: one its length, where it is round its radius and, for an arc, its angle, then where it
 * runs and the faces it lies between; two straight edges the angle between them, and the distance between their lines
 * where they do not meet.
 */
@Composable
private fun EdgesInspector(session: Session, selection: Selection.Edges) {
    val units = Units.shown
    when (selection.edges.size) {
        1 -> {
            val measures = measuresOf(selection.edges.single().edge)
            measures.radius?.let { ReadRow(Language.spoken.radius(), units.length(it)) }
            measures.sweep?.takeIf { !selection.edges.single().isClosed }?.let { ReadRow(Language.spoken.angle(), units.angle(it)) }
            ReadRow(Language.spoken.length(), units.length(measures.length))
            EdgeDetails(session, selection.edges.single())
        }
        2 -> session.view.shown.let { shown ->
            val (a, b) = selection.edges
            relationOf(shown.asDrawn(a), shown.asDrawn(b))
        }?.let { relation ->
            relation.angle?.let { ReadRow(Language.spoken.angle(), units.angle(it)) }
            if (!relation.meets()) ReadRow(Language.spoken.distance(), units.length(relation.distance))
        } ?: TotalLength(selection)
        // Their count is the inspector's title already: what they measure together, as a chain double-clicked does.
        else -> TotalLength(selection)
    }
}

/** How long [selection]'s edges are together. */
@Composable
private fun TotalLength(selection: Selection.Edges) =
    ReadRow(TOTAL_LENGTH, Units.shown.length(selection.edges.sumOf { measuresOf(it.edge).length }))

/** Where picked vertices are: one its x, y and z and the faces that meet there; two the distance between them. */
@Composable
private fun VerticesInspector(session: Session, selection: Selection.Vertices) {
    val units = Units.shown
    when (selection.vertices.size) {
        1 -> session.view.shown.asDrawn(selection.vertices.single()).position.let { at ->
            ReadRow("X", units.length(at.x))
            ReadRow("Y", units.length(at.y))
            ReadRow("Z", units.length(at.z))
            VertexDetails(session, selection.vertices.single())
        }
        else -> {
            val points = selection.vertices.map { session.view.shown.asDrawn(it).position }
            if (points.size == 2) ReadRow(Language.spoken.distance(), units.length(points[0].distanceTo(points[1])))
            val middle = points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
            ReadRow(if (points.size == 2) MIDPOINT else CENTROID, pointText(middle, units))
            // Three fix a plane, where they are not on one line: which way it faces.
            ConstructionPicks.planeThrough(points)?.let {
                val (a, b, c) = points
                ReadRow(PLANE_NORMAL, axisAnglesText((b - a) cross (c - a), units))
            }
        }
    }
}

// What the inspector calls the middles and directions it reads off picks.
private val CENTROID: String get() = Language.spoken.centroid()
private val MIDPOINT: String get() = Language.spoken.midpoint()
private val TOTAL_LENGTH: String get() = Language.spoken.totalLength()
private val CENTRE: String get() = Language.spoken.centre()

// What a reading shows while it is still being measured.
private const val MEASURING = "…"
private val LOCAL_NORMAL: String get() = Language.spoken.normalToItsSketch()
private val NORMAL: String get() = Language.spoken.normal()
private val PLANE_NORMAL: String get() = Language.spoken.planeNormal()

/** Picks of several kinds: for two, the angle between them where they have one, and the distance between them where it is one. */
@Composable
private fun MixedInspector(session: Session, selection: Selection.Mixed) {
    val picks = selection.each().takeIf { it.size == 2 } ?: return
    val measured = between(session.view.shown.asDrawn(picks[0]), session.view.shown.asDrawn(picks[1]), Units.shown)
    measured.forEach { ReadRow(if (it is Annotation.Angle) Language.spoken.angle() else Language.spoken.distance(), it.text) }
}

/** A value to read, not to edit, on the inspector's grid. */
@Composable
internal fun ReadRow(label: String, value: String) = PropertyRow(label, Modifier.testTag(READING)) { ReadValue(value) }

/** Marks each value the inspector shows to read, which comes under every control (docs/ux-standards.md §13). */
const val READING = "reading"

// A face's own sizes, in the order its main sizes come.
private val FACE_SIDES get() = listOf(Language.spoken.width(), Language.spoken.height())

/** Marks the link from a picked face to what made it. */
const val MADE_BY = "made-by"

// Sweeps a pair of stops from one to the other and back, the parts moving with it.
private val SWEEP: String get() = Language.spoken.sweepBetweenStops()

/**
 * How often the panels composed what they show: work counted, as a test asks that a drag elsewhere composes none of it
 * (owner rule: performance is counted in work, never in time).
 */
internal object PanelWork {
    var inspector = 0L
    var actions = 0L
    val by = HashMap<String, Int>()

    fun seen(name: String) {
        by[name] = (by[name] ?: 0) + 1
    }
}

/** A pattern of parts and assemblies: how many places, how far apart, and the way to dissolve it, leaving its copies as instances. */
@Composable
@NonRestartableComposable
private fun PanelStack.PartPatternSection(session: Session, pattern: PartPattern) = InspectorSection(Panel.PATTERN, pattern.name) {
    val set = { way: PatternWay -> session.changeDocument(session.document.settingPatternWay(pattern.name, way)) }
    // A size written out, as a pattern places its copies from no parameters.
    val lengths = expressionCheck(emptyMap(), Dimension.LENGTH)
    when (val way = pattern.way) {
        is PatternWay.Row -> {
            PatternCountField(way.count) { set(way.copy(count = it)) }
            NumberField(Language.spoken.spacing(), way.spacing, lengths, { set(way.copy(spacing = it)) })
        }
        is PatternWay.Round -> {
            PatternCountField(way.count) { set(way.copy(count = it)) }
            NumberField(Language.spoken.angle(), way.angle, expressionCheck(emptyMap(), Dimension.ANGLE), { set(way.copy(angle = it)) })
        }
        is PatternWay.Mirror -> {
            ReadRow(Language.spoken.across(), acrossName(way.normal))
            NumberField(Language.spoken.at(), way.at, lengths, { set(way.copy(at = it)) })
        }
    }
    // Its plane or line taken from a click on the model, as a pattern or a mirror of a part's volumes takes its own.
    val picking = session.view.pickingForParts == pattern.name
    val word = when {
        picking -> Language.spoken.picking()
        pattern.way is PatternWay.Mirror -> Language.spoken.pickAFlatFaceToMirror()
        else -> Language.spoken.pickAFaceOrAnEdge()
    }
    if (picking) {
        Caption(if (pattern.way is PatternWay.Mirror) Language.spoken.clickAFlatFaceOrA() else Language.spoken.clickARoundFaceToRepeat())
    }
    Button(word, { session.view.pickingPattern = if (picking) null else pattern }, kind = ButtonKind.Text)
    Button(
        Language.spoken.dissolveItsCopiesStayAsInstances(pattern.name),
        { session.changeDocument(session.document.dissolvingPattern(pattern.name)) },
        kind = ButtonKind.Delete,
        icon = DittoIcons.Delete,
    )
}

/** How many places a pattern has, set to a whole number from 1 to [MAX_PATTERN]. */
@Composable
private fun PatternCountField(count: Int, set: (Int) -> Unit) {
    NumberField(Language.spoken.count(), count.toString(), expressionCheck(emptyMap(), Dimension.NONE), { written ->
        val value = (evaluateExpression(written, emptyMap()) as? Checked.Accepted)?.value?.value
        value?.let { kotlin.math.round(it).toInt() }?.takeIf { n -> n in 1..MAX_PATTERN }?.let(set)
    })
}

// The most places a pattern of parts is set to here.
private const val MAX_PATTERN = 1000

/** The direction a mirror's plane lies across: the axis it is square to, or its three numbers. */
private fun acrossName(normal: List<Double>): String {
    val axis = listOf("X", "Y", "Z").filterIndexed { index, _ -> kotlin.math.abs(kotlin.math.abs(normal[index]) - 1.0) < SQUARE_TO_AXIS }
    return axis.singleOrNull() ?: normal.joinToString(", ") { Units.onModel.number(it) }
}

/** What a part made reflected says in the inspector. */
val REFLECTED_TIP: String get() = Language.spoken.aMirrorImageMadeAsIts()

// How near a mirror's normal lies to an axis to be named by it.
private const val SQUARE_TO_AXIS = 1e-9
