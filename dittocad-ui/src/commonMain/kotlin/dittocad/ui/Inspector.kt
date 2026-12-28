// It measures areas, lengths and centres where solids stand, which a placement does not change or is carried by ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.Checked
import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.exchange.step.Colour
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ExtrusionRoles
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
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
import dittocad.model.document.Element
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Keep
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.Material
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PatternFeature
import dittocad.model.document.PatternWay
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SolidShape
import dittocad.model.document.SweepFeature
import dittocad.model.document.TargetScope
import dittocad.model.document.holding
import dittocad.model.document.locating
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotationsHeld
import dittocad.model.document.snapLinksOf
import dittocad.model.document.sphere
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetDecision
import dittocad.model.evaluation.TargetReason
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.cuts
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
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.annotate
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
 * The inspector: what is selected, or with nothing selected the part. A feature shows its definition, every number in
 * the one number field, the volumes it acts on, and what failed; a face shows the feature that
 * made it; a body, what it is made of.
 */
@Composable
fun InspectorContent(session: Session) {
    SideEffect { PanelWork.seen("InspectorContent") }
    // What was just made opens the value it is made around here, where the model does not show it.
    val focusing = session.view.focusing
    val opening = session.view.opening?.takeIf {
        it.onModel == false
    }?.let { opening ->
        InspectorOpening(
            opening.field.label,
            close = { session.view.opening = null },
            escaped = { if (!session.backOutOfReach() && session.toolOpen) session.cancelTool() },
        )
    } ?: focusing?.label?.let { InspectorOpening(it, close = { session.view.focusing = null }) }
    // Nothing of it to type into, the inspector itself takes the keys: its first control, Tab on to the next.
    val inspector = remember { FocusRequester() }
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
    CompositionLocalProvider(LocalOpening provides opening) {
        Box(Modifier.focusRequester(inspector).focusGroup()) { Inspected(session, selection) }
    }
}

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
private fun Inspected(session: Session, selection: Selection) {
    SideEffect { PanelWork.seen(Language.spoken.inspected()) }
    HintedColumn(Modifier.padding(horizontal = 14.dp), after = PANEL_FOOT) {
        // The move or cut tool open is what the inspector shows until it is applied or cancelled; a pick waited for heads it.
        // Read by value: an edit that leaves the tool open as it was composes none of the inspector again from here.
        when (val open = watched(session) { session.openTool() }) {
            is OpenTool.Move -> {
                MoveToolInspector(session, open.tool)
                return@HintedColumn
            }
            is OpenTool.Cut -> {
                CutToolInspector(session, open.tool)
                return@HintedColumn
            }
            // A face rotation's Axis field waits in place, outlined and saying what it waits for: no head pushes it away.
            null, OpenTool.PickAxis -> Unit
            is OpenTool.Construct -> {
                ToolHead(session, open)
                ConstructWayField(session, open.tool)
            }
            else -> ToolHead(session, open)
        }
        // What a tool picks is its own: the panel stays the tool's, never what was clicked as if out of it.
        if (!watched(session) { session.inspectsPicks }) return@HintedColumn
        // In an open sketch, how defined it is stays at the top, its list open as its items are picked from it; under it
        // what is picked, in place of the sketch itself.
        session.view.sketch.feature?.let { open ->
            session.evaluation.sketches[open]?.let { SketchFreedom(session, it) }
            val picks = session.view.sketch.picked
            // Drawing in 3D with nothing picked: what a click does there.
            if (session.view.sketch.threeD && picks.isEmpty()) Caption(DRAWING_3D)
            val drawn = sketchOf(session, open)
            if (drawn != null && picks.isNotEmpty()) {
                SketchPicksInspector(session, open, drawn, picks)
                return@HintedColumn
            }
            // Nothing of it picked, the sketch itself, whatever stayed picked on the model as it opened.
            if (watched(session, open) { session.part.featureOrNull(open) != null }) {
                FeatureInspector(session, open)
                return@HintedColumn
            }
        }
        Selected(session, selection)
        // What the volumes, elements or features picked take up, or a cut takes away, under all that edits them.
        if (selection !is Selection.Faces && selection !is Selection.Edges && selection !is Selection.Vertices) VolumeReading(session)
    }
}

/** The volume a selection's volumes take up, or a cut's take away, where it picks any. */
@Composable
private fun VolumeReading(session: Session) {
    val (label, value) = session.view.netVolume?.reading(Units.shown) ?: return
    ReadOnlyRow(label, value)
}

/** The inspector of what [selection] picks. */
@Composable
private fun Selected(session: Session, selection: Selection) {
    when (selection) {
        Selection.Empty -> if (session.view.inPart) PartInspector(session, session.seenAs) else DocumentInspector(session)
        is Selection.Part -> PartInspector(session, selection.id)
        is Selection.Assembly -> AssemblyInspector(session, selection.id)
        // Read by value: an edit of another feature passes over the inspector of this one.
        is Selection.Feature -> if (watched(session, selection.id) { session.part.featureOrNull(selection.id) != null }) {
            FeatureInspector(session, selection.id)
        }
        is Selection.Body -> BodyInspector(session, selection.id)
        is Selection.Bodies -> selection.ids.forEach { body ->
            Heading(bodyName(session, body.value))
            BodyInspector(session, body)
        }
        is Selection.Faces -> FacesInspector(session, selection)
        is Selection.Edges -> EdgesInspector(session, selection)
        is Selection.Vertices -> VerticesInspector(session, selection)
        is Selection.Mixed -> MixedInspector(session, selection)
        is Selection.Element -> session.part.elementsById[selection.id]?.let { ElementInspector(session, it) }
        // Regions of a sketch picked on the model: what they measure, and what can be made of them (report 633).
        is Selection.Regions -> session.evaluation.sketches[selection.sketch]?.let { solved ->
            RegionsSection(session, selection.sketch, solved, selection.regions)
        }
        // Points of a sketch picked on the model, for construction to be placed from (CON-03).
        is Selection.SketchedPoints -> Heading(sketchedPointsInWords(session, selection))
        // Each row picked, by name, as the elements panel shows it: a link to it alone (regression case 620).
        is Selection.Rows -> {
            selection.rows.forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PickLink(session, row, inspectorTitle(session, row))
                    // An instance is marked, its settings its source's (regression case 623).
                    (row as? Selection.Part)?.let { part -> session.document.partsById[part.id]?.link?.source }
                        ?.let { source ->
                            InheritedMark(
                                session,
                                Selection.Part(source),
                                Icons.Outlined.Link,
                                instanceCaption(session.document.part(source).name),
                            )
                        }
                }
            }
            // What every one of them holds, set on all of them at once (regression case 623).
            SharedSettings(session, selection.rows)
            session.partClearanceText()?.let { ReadOnlyRow(Language.spoken.clearance(), it) }
            session.pickedCollision()?.let {
                ReadOnlyRow(
                    Language.spoken.overlap(),
                    if (it.volume.isNaN()) Language.spoken.beingMeasured() else "${Units.written.length(it.volume)}³",
                )
            }
        }
    }
}

/** A part: its name, its own parameters, its document's, and what failed in it. */
@Composable
private fun PartInspector(session: Session, part: PartId) {
    val shown = session.document.partsById[part] ?: return
    // An instance is made as its source is made, its origin and parameters the source's: marked by the link beside its
    // name, whose tooltip names the source and whose click selects it (report 621).
    val source = shown.link?.source?.let { linked -> session.document.partsById[linked] }
    // How it can move is a mark beside its name, never a row of the document's (regression case 622).
    NameField(shown.name, {
        Row(verticalAlignment = Alignment.CenterVertically) {
            source?.let { instanceMark(session, Selection.Part(it.id), it.name)() }
            if (shown.reflected) ReflectedMark()
            FreedomMark(session, part)
        }
    }) { session.renamePart(part, it) }
    // Imported from another file, which alone changes it: its title opens that file (report 516); a file that could not
    // be read is said here, with the ways out.
    shown.from?.let { from ->
        val openFile = LocalOpenFile.current
        HoverTooltip(tooltip = { Tip(IMPORTED_TIP) }) {
            TextButton(onClick = { openFile(from.file) }, modifier = Modifier.testTag(IMPORTED_FROM)) { Text("Imported from ${from.name}") }
        }
        val files = LocalPartFiles.current
        session.importFailureOf(shown, files?.unreadable.orEmpty()) { files?.request(it) }?.let { FailureCard(it, inline = true) }
    }
    if (source != null || shown.from != null) {
        MakeIndependentAction(session, session.document.whyNotUnlinkable(part).takeIf { shown.from == null })
    }
    // Where it stands among the document's parts, each instance on its own: its location and rotation.
    StandingFields(session, Selection.Part(part))
    SnapLinksSection(session, part, HandleOwner.Part)
    // What its volumes are made of, the part's colour where none is set; an instance's is its source's (report 574).
    if (shown.from == null) PartMaterialRow(session, part)
    // Where its overlaps are meant, as a press fit's or a spring's, they are warned of no more (regression case 573); an
    // instance follows its source, so its switch is its source's.
    // An assembly it is in with the switch on holds it on: shown so, marked where it is set, not to be switched here
    // (regression case 624).
    val owner = source ?: shown
    val held = session.ignoringAssemblyOf(owner.id)
    SwitchField(
        SKIP_OVERLAP_CHECK,
        owner.ignoreOverlaps || held != null,
        { session.ignoreOverlaps(owner.id, it) },
        tag = SKIP_OVERLAP_CHECK,
        mark =
        held?.let { { InheritedMark(session, Selection.Assembly(it)) } }
            ?: source?.let { { InheritedMark(session, Selection.Part(it.id)) } },
        enabled = held == null,
    )
    session.patternOf(part)?.let { PartPatternSection(session, it) }
    ParametersSection(session, ParameterScope.OfPart(part))
    // A problem names a feature of its own part, which is selected only where that part is being edited.
    Problems(session, session.resultOf(part), fixing = session.view.inPart && part == session.active)
    // The document's own, last, under its heading: nothing of the part's stands after it (regression case 622). Its overlap
    // warning threshold with them: the inspector shows nothing with nothing picked unless set to (report 639).
    ParametersSection(session, ParameterScope.OfDocument)
    DecimalsRow(session)
    if (session.document.parts.size > 1) {
        CheckOverlapsRow(session)
        OverlapThresholdRow(session)
    }
}

/** An assembly: its name, what it holds, and what it is an instance of where it is one. */
@Composable
private fun AssemblyInspector(session: Session, assembly: AssemblyId) {
    val shown = session.document.assembliesById[assembly] ?: return
    val source = shown.link?.source?.let { linked -> session.document.assembliesById[linked] }
    NameField(
        shown.name,
        source?.let {
            instanceMark(session, Selection.Assembly(it.id), it.name)
        },
    ) { session.renameAssembly(assembly, it) }
    // Imported from another file, its parts are made this document's own.
    val imported = source == null && session.importsWithin(assembly).isNotEmpty()
    if (source != null || imported) {
        MakeIndependentAction(session, session.document.whyNotUnlinkableAssembly(assembly).takeUnless { imported })
    }
    // Every part in it, at any depth, ignores its overlaps while this is on; one it is in holds it on (report 624).
    val held = shown.parent?.let { session.ignoringAssemblyAbove(it) }
    SwitchField(
        SKIP_OVERLAP_CHECK,
        shown.ignoreOverlaps || held != null,
        { session.ignoreOverlaps(assembly, it) },
        tag = SKIP_OVERLAP_CHECK,
        mark = held?.let { { InheritedMark(session, Selection.Assembly(it)) } },
        enabled = held == null,
    )
    val parts = session.document.partsWithin(assembly).size
    ReadOnlyRow(Language.spoken.parts(), if (parts == 1) Language.spoken.t1Part2() else "$parts parts")
    session.patternOfAssembly(assembly)?.let { PartPatternSection(session, it) }
    // Its own parameters, which every part in it reads (an instance's are its source's), then the document's, last.
    ParametersSection(session, ParameterScope.OfAssembly(source?.id ?: assembly))
    ParametersSection(session, ParameterScope.OfDocument)
}

/** The document as a whole: the parameters every part reads. */
@Composable
private fun DocumentInspector(session: Session) {
    ParametersSection(session, ParameterScope.OfDocument)
    DecimalsRow(session)
    // With one part there is nothing for it to overlap.
    if (session.document.parts.size > 1) CheckOverlapsRow(session)
    OverlapThresholdRow(session)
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
private fun CheckOverlapsRow(session: Session) = SwitchField(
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
private fun SetElsewhereMark(where: String) = HoverTooltip(tooltip = { Tip(where) }) {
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

/** The document's joints, each how it holds, at what size where it holds one, why where it cannot, and a way to remove it. */
@Composable
private fun JointsSection(session: Session) {
    val joints = session.document.joints
    if (joints.isEmpty()) return
    Heading(Language.spoken.joints())
    val joined = session.joined()
    joints.forEachIndexed { index, joint ->
        val set = { changed: Joint -> session.setJoints(joints.toMutableList().also { it[index] = changed }, index)?.let(session::refuse) }
        val named = { end: PartFace -> session.document.part(end.part).let { "${it.name}: ${Names.ofEnd(it, end)}" } }
        Caption("${joint.name}: ${named(joint.a)} to ${named(joint.b)}")
        // Each end its face, or the origin of its part or of one of the part's elements.
        listOf(Language.spoken.first() to joint.a, Language.spoken.second() to joint.b).forEachIndexed { which, (label, end) ->
            val origins = listOf(PartFace.origin(end.part)) +
                session.document.part(end.part).elements.map { PartFace.origin(end.part, it.id) }
            val ends = listOfNotNull(end.takeUnless { it.isOrigin }) + origins
            Choice(label, ends, end, { Names.ofEnd(session.document.part(it.part), it) }) {
                set(if (which == 0) joint.copy(a = it) else joint.copy(b = it))
            }
        }
        // Stops stay stops, and a joint that holds the parts stays one.
        val kinds = JointKind.entries.filter { it.stops == joint.holds.stops }
        Choice(Language.spoken.joint(), kinds, joint.holds, { it.word.replaceFirstChar(Char::uppercase) }) { kind ->
            // A hinge or a slider starts free, its limits both nothing, in its own kind of size.
            val none = if (kind.length) startingSize(0.0) else Units.written.angle(0.0)
            set(if (kind.limits && kind != joint.holds) joint.copy(holds = kind, value = none, upTo = none) else joint.copy(holds = kind))
        }
        if (joint.holds.limits) {
            // Limits the same are none: it turns or slides freely.
            val check =
                expressionCheck(session.evaluation.parameters.ofDocument, if (joint.holds.length) Dimension.LENGTH else Dimension.ANGLE)
            NumberField(Language.spoken.from(), joint.value, check, { set(joint.copy(value = it)) })
            NumberField("To", joint.upTo, check, { set(joint.copy(upTo = it)) })
            TippedSwitch(HOLD_AT_SIZE, HOLD_AT_SIZE_TIP, joint.at != null) { session.drive(index, if (it) joint.value else null) }
            joint.at?.let { at -> NumberField("At", at, check, { session.drive(index, it) }) }
        }
        if (joint.holds.sized) {
            val dimension = if (joint.holds.length) Dimension.LENGTH else Dimension.ANGLE
            val check = expressionCheck(session.evaluation.parameters.ofDocument, dimension)
            val label = when {
                joint.holds.stops -> Language.spoken.from()
                joint.holds.length -> Language.spoken.distance()
                else -> Language.spoken.angle()
            }
            NumberField(label, joint.value, check, { set(joint.copy(value = it)) })
            if (joint.holds.stops) {
                NumberField("To", joint.upTo, check, { set(joint.copy(upTo = it)) })
                // Stops can hold the parts at a size between them: a hinge set to an angle, a slider to a travel.
                TippedSwitch(HOLD_AT_SIZE, HOLD_AT_SIZE_TIP, joint.at != null) { session.drive(index, if (it) joint.value else null) }
                joint.at?.let { at -> NumberField("At", at, check, { session.drive(index, it) }) }
            }
        }
        joined.problems[index]?.let {
            FailureCard(
                Failure(Language.spoken.doesNotHold(joint.name), FailureWords.said(it.message), hint = it.remedy?.let(FailureWords::said)),
                inline = true,
            )
        }
        if (index in joined.redundant) Caption(REDUNDANT)
        if (joint.holds.stops || joint.holds.limits) session.view.stopped?.let { Caption(it) }
        val scope = rememberCoroutineScope()
        InspectorButtons {
            if (joint.holds.stops ||
                (joint.holds.limits && joint.value != joint.upTo)
            ) {
                InspectorAction(SWEEP, Icons.Outlined.PlayArrow) { scope.launch { session.sweep(index) } }
            }
            DeleteButton(Language.spoken.deleteThisJointThePartsIt()) {
                session.setJoints(joints.filterIndexed { at, _ -> at != index })
            }
        }
    }
}

@Composable
private fun Problems(session: Session, result: Session.PartResult, fixing: Boolean) {
    if (result.evaluation.problems.isEmpty()) return
    Heading(PROBLEMS)
    result.evaluation.problems.forEach { FailureCard(session.failureOf(it, result.part, fixing), inline = true) }
}

/** An element: what it is and where, what can be done to it, what it is composed of, and the way into it. */
@Composable
private fun ElementInspector(session: Session, element: Element) {
    val part = session.part
    // An instance is an element as its source is, linked to it: what it holds is the source's, edited there.
    val source = part.sourceOf(element.id).takeIf { it != element.id }?.let(part::element)
    NameField(
        element.name,
        source?.let {
            instanceMark(session, Selection.Element(it.id), it.name)
        },
    ) { session.renameElement(element.id, it) }
    Caption(elementCaption(element.parent?.let { part.element(it).name } ?: part.name), Modifier.padding(top = 2.dp))
    InspectorButtons {
        EditAction(ELEMENT_EDIT_TIP) { session.view.enter(element.id) }
        if (source != null) {
            MakeIndependentButton(session, part.whyNotUnlinkable(element.id))
        } else if (session.hasLinks(element.id)) {
            UnlinkButton(session, session.linkChoices(element.id), ELEMENT_UNLINK_TIP) { session.unlink(element.id) }
        }
        if (session.canRelink(element.id)) {
            InspectorAction(RELINK_TITLE, Icons.Outlined.Link, tip = ELEMENT_RELINK_TIP) { session.relink(element.id) }
        }
        DeleteButton(ELEMENT_DELETE_TIP) { session.deleteElement(element.id) }
    }
    // Where all it holds stands, from where what holds it stands: its location and rotation.
    StandingFields(session, Selection.Element(element.id))
    // Its volumes one solid wherever they meet, or each its own, the tooltip saying which; an instance's as its source's.
    if (source == null) {
        HoverTooltip(tooltip = { Tip(COMBINE_CHILDREN_TIP) }) {
            SwitchField(COMBINE_CHILDREN, element.joined, {
                session.setJoined(element.id, it)
            }, tag = "$COMBINE_CHILDREN_TAG:${element.id.value}")
        }
        // What its one volume does, as a volume's Type says, and the volumes it acts on (owner, 2026-11-25).
        Box(Modifier.testTag("$ELEMENT_MAKES_TAG:${element.id.value}")) {
            Choice(ELEMENT_MAKES, Makes.entries, Makes.of(element.operation), Makes::label, Makes::icon) {
                session.setElementMakes(element.id, it)
            }
        }
        if (element.operation.targets != null) {
            TargetRows(session, (session.evaluation.acted[element.id] as? FeatureOutcome.Done)?.targets?.decisions.orEmpty()) { body, on ->
                session.setElementActsOn(element.id, body, on)
            }
        }
    }
    SnapLinksSection(session, session.active, HandleOwner.Element(element.id))
    Heading(Language.spoken.madeOf())
    val holder = source?.id ?: element.id
    val elements = part.elements.filter { it.parent == holder }
    val features = part.features.filter { it.element == holder }
    elements.forEach { inner ->
        ContentRow(inner.name, "element") { session.view.select(Selection.Element(inner.id)) }
    }
    features.forEach { feature ->
        ContentRow(shownName(feature, session.wayOf(feature)), kindOf(feature, session.wayOf(feature))) {
            session.view.select(Selection.Feature(feature.id))
        }
    }
    val inside = part.within(holder)
    ProblemsFoot(session) { problem -> part.featureOrNull(problem.feature)?.element in inside }
}

@Composable
private fun ContentRow(name: String, kind: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(30.dp).pointerTarget().clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Caption(kind)
    }
}

/**
 * [feature]'s definition to edit. Selected itself, also its name and what places it and its pieces; reached through
 * [face], one it made, only what bears on that face (owner, 2026-11-16).
 */
@Composable
private fun FeatureInspector(session: Session, id: FeatureId, face: FaceKey? = null, controls: @Composable () -> Unit = {}) {
    SideEffect { PanelWork.seen("FeatureInspector") }
    // Taken by its id, and what stands here reads by value the one thing of it each shows: a number of it edited every
    // frame, as a drag does, composes again only what shows that number.
    val head = watched(session, id) { session.part.featureOrNull(id)?.let { FeatureHead.of(session, it) } } ?: return
    if (face == null) {
        NameField(head.name, head.copied?.let { (source, name) -> instanceMark(session, Selection.Feature(source), name) }) { name ->
            session.update(id) { current -> current.copy(name = name) }
        }
    }
    // A failure's card has its edit, suppress and delete, as icons: they are not shown above it again.
    FeatureButtons(session, id, head.suppressed, head.failing)
    if (head.suppressed) Caption(Language.spoken.suppressed(), Modifier.padding(vertical = 4.dp))
    DefinitionEditor(session, id, face)
    // Why it failed under the values that make it, so the one typed first stays at the top, with its edit, suppress
    // and delete as icons, once.
    head.failed?.let { FailureCard(session.failureOf(it), inline = true) }
    // A face's rotation is an attribute of what it belongs to: edited where that is, never apart.
    if (head.adjusts) FeatureFaceAdjustments(session, id, face)
    if (face == null && head.stands) StandingFields(session, Selection.Feature(id))
    if (face == null) head.heldAt?.let { ReadOnlyRow(LOCATION_ROW, it) }
    if (face == null) head.heldTurned?.let { ReadOnlyRow(ROTATION_ROW, it) }
    // A face picked has its own Material row, which says where the volume's comes from: one is shown, not two.
    if (face == null && head.makes) VolumeMaterialRow(session, id, head.material)
    if (head.links) LinksSection(session, id)
    controls()
    // Controls before calculations (docs/ux-standards.md §13): what it reads, under all that edits it.
    FeatureReadingsOf(session, id)
    // Made, but with a problem a check of what it made found: said at its foot, as every failure is somewhere it can be read.
    if (!head.failing && head.problems) ProblemsFoot(session) { it.feature == id }
}

/**
 * What a feature's inspector shows of it apart from its definition, compared by value: an edit of its numbers leaves
 * this as it was. Whether it has links, problems or anything it stands at says whether those sections are composed at
 * all, so none of them is composed again for an edit while it shows nothing.
 */
private data class FeatureHead(
    val name: String,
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

/** What edits [id]'s definition: its declared values, a sketch's editor, a face delete's faces; composed again as it changes. */
@Composable
private fun DefinitionEditor(session: Session, id: FeatureId, face: FaceKey?) {
    val definition = watched(session, id) { session.part.featureOrNull(id)?.definition } ?: return
    SideEffect { PanelWork.seen("DefinitionEditor") }
    // Read from the part in a scope of their own: an edit elsewhere composes this again only where what they read changed.
    val declares = definition.values() != null
    if (declares) DeclaredValues(session, id, definition, face)
    (definition as? LoftFeature)?.let { LoftProfiles(session, id, it) }
    // A sketch's state, the way into it and its constraints, under its values.
    (definition as? SketchFeature)?.let { SketchEditor(session, id, it.sketch) }
    if (!declares) {
        when (definition) {
            is FaceDeleteFeature -> FaceDeleteEditor(session, definition)
            // Only read from an older file, and made a link as it opens: nothing to edit.
            is FaceConstraintFeature -> Unit
            // Drawn from their declared values above.
            is BlendFeature, is ShellFeature, is DraftFeature, is ExtrudeFeature, is RevolveFeature, is SweepFeature, is PatternFeature,
            is LoftFeature, is MirrorFeature, is PlaneCutFeature, is ConstructionFeature, is ImportedFeature, is FaceMoveFeature,
            is CodeFeature, is SketchFeature,
            -> Unit
        }
    }
}

/** The adjustments of faces [id] holds, those of [face] alone where it is reached through one. */
@Composable
private fun FeatureFaceAdjustments(session: Session, id: FeatureId, face: FaceKey?) {
    val feature = watched(session, id) { session.part.featureOrNull(id) } ?: return
    FaceAdjustments(session, listOf(feature)) { adjusted, _ -> face == null || FaceName(adjusted.value) in face.origins }
}

/**
 * The problems found in what is selected that [ours] takes, each the failure card that says what, where, why and what
 * may mend it, under all else (report 694): where a marker, a row's icon or the status line said one, it is read here.
 */
@Composable
private fun ProblemsFoot(session: Session, ours: (Problem) -> Boolean) {
    val problems = watched(session) { session.failedProblems().filter(ours) }
    if (problems.isEmpty()) return
    Heading(PROBLEMS)
    problems.forEach { FailureCard(session.failureOf(it), inline = true, actions = false) }
}

/** What the list of problems found in what is selected is headed. */
internal val PROBLEMS: String get() = Language.spoken.problems()

/** A solid read from a file: the file, and how many volumes it gave where it holds a whole file. */
@Composable
private fun FileReadings(session: Session, feature: FeatureId, definition: ImportedFeature) {
    ReadOnlyRow(Language.spoken.from(), definition.file)
    if (definition.placing != null) return
    watched(session, feature) {
        session.evaluation.outcomes[feature] as? FeatureOutcome.Done
    }?.let { ReadOnlyRow(Language.spoken.volumes(), "${it.created.size}") }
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
    rows.forEach { (label, value) -> ReadOnlyRow(label, value) }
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

/** What an element's inspector says it is: an element, in the element or the part that holds it. */
internal fun elementCaption(holder: String) = Language.spoken.elementIn(holder)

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
private fun instanceMark(session: Session, source: Selection, name: String): @Composable () -> Unit =
    { InheritedMark(session, source, Icons.Outlined.Link, instanceCaption(name)) }

/** What an imported part's title says on pointing at it. */
private val IMPORTED_TIP: String get() = Language.spoken.notEditableHereButItsParameters()

/** Make independent, for the instance selected, beside what else can be done to it. */
@Composable
private fun MakeIndependentButton(session: Session, whyNot: String? = null) = InspectorAction(
    MAKE_INDEPENDENT_TITLE,
    Icons.Outlined.LinkOff,
    enabled = whyNot == null && session.instanceSelected(),
    // Why it cannot be, on the button itself, never a sentence under it (regression case 621).
    tip = whyNot?.let { "$CANNOT_MAKE_INDEPENDENT: $it" },
) { session.makeIndependent() }

/** What Make independent's tooltip says before why, where an instance cannot be made independent. */
val CANNOT_MAKE_INDEPENDENT: String get() = Language.spoken.cannotBeMadeIndependent()

/**
 * The mark beside a reflected part's name, its tooltip saying what that means: an icon, never a sentence under the name
 * (regression case 621). Its sketches are drawn as its features make it, before the reflection.
 */
@Composable
private fun ReflectedMark() = HoverTooltip(tooltip = { Tip(REFLECTED_TIP) }) {
    Icon(
        Icons.Outlined.Flip,
        REFLECTED_TIP,
        Modifier.padding(horizontal = 6.dp).size(16.dp).testTag(REFLECTED_MARK),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Marks a reflected part's mark. */
const val REFLECTED_MARK = "reflected-mark"

/** Make independent on a row of its own, where an inspector has no row of actions. */
@Composable
private fun MakeIndependentAction(session: Session, whyNot: String?) = InspectorButtons { MakeIndependentButton(session, whyNot) }

/** What can be done to [feature], small and under its name, before what defines it (report 373). */
@Composable
private fun FeatureButtons(session: Session, feature: FeatureId, suppressed: Boolean, failing: Boolean) {
    // One being made now has nothing yet to suppress or delete: Cancel takes its making back (UX-30).
    val making = session.operationMaking && session.view.operation == feature
    InspectorButtons {
        // Into the feature's own edit context, as a double click on it goes (report 359).
        if (!failing) {
            // Whether it opens, by value: what opens it is found again as it is clicked.
            if (watched(session, feature) { opening(session, Selection.Feature(feature)) != null }) {
                EditAction(FEATURE_EDIT_TIP) { opening(session, Selection.Feature(feature))?.invoke() }
            }
            if (!making) SuppressAction(suppressed) { session.update(feature) { it.copy(suppressed = !suppressed) } }
        }
        // Read by value: an edit that leaves which of these it has as they were composes none of the row again.
        val independent = watched(session, feature) { session.part.featureOrNull(feature)?.link != null }
        val read = watched(session) { session.selectedIsRead() }
        val linked = watched(session, feature) { session.isLinked(feature) }
        val copies = watched(session, feature) { session.unlinkableCopies(feature).isNotEmpty() }
        if (independent) MakeIndependentButton(session)
        if (read) ConvertReadButton(session)
        if (linked || copies) {
            val tip = if (linked) FEATURE_UNLINK_TIP else COPY_UNLINK_TIP
            UnlinkButton(session, session.linkChoices(feature), tip) { session.unlink(feature) }
        }
        if (!failing && !making) DeleteButton(Language.spoken.deleteThisElement()) { session.delete(feature) }
    }
}

/**
 * Convert, for a solid read from a file: what it is made again as on pointing at it, or, shown disabled, why it cannot
 * be, on the button itself (regression case 621); while that is worked out, disabled without a reason.
 */
@Composable
private fun ConvertReadButton(session: Session) {
    InspectorAction(
        CONVERT_TITLE,
        Icons.Outlined.Autorenew,
        enabled = session.selectedConverts(),
        worded = false,
        tip = session.convertTip(),
    ) { session.convertSelected() }
}

/** What a feature's Edit says on pointing at it. */
private val FEATURE_EDIT_TIP: String get() = Language.spoken.openThisElementToEditIt()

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

/** A name, taken on Enter or when the field is left; an empty name is not taken. */
@Composable
internal fun NameField(name: String, mark: (@Composable () -> Unit)? = null, onRename: (String) -> Unit) {
    var text by remember(name) { mutableStateOf(name) }
    fun commit() {
        if (text.isNotBlank() && text.trim() != name) onRename(text.trim()) else text = name
    }
    val enter = Modifier.valueKeys(LocalHome.current, take = { commit() }, putBack = { text = name })
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(Language.spoken.name())
        Field(
            text,
            { text = it },
            Modifier.weight(1f).then(enter).onFocusChanged { state ->
                if (focused && !state.isFocused) commit()
                focused = state.isFocused
            },
        )
        mark?.invoke()
    }
}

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
 * The volumes [feature] acts on, found from where it stands, each saying why it is in or out and with a switch that
 * keeps it out, or lets in one its tool volume only touches, whatever stands there; one kept out or only touched stays
 * listed, to be let in. Nothing for an element that makes a volume of its own, nor for a volume it neither meets nor is
 * kept from: a part of hundreds lists the few it is about.
 */
@Composable
internal fun Targets(session: Session, feature: FeatureId, targets: TargetScope?) {
    if (targets == null) return
    TargetRows(session, session.evaluation.targetsOf(feature)?.decisions.orEmpty()) { body, on -> session.setActsOn(feature, body, on) }
}

/** The volumes [rows] decided on, a volume's or a composite element's, each switched in or out by [switch]. */
@Composable
private fun TargetRows(session: Session, rows: List<TargetDecision>, switch: (BodyId, Boolean) -> Unit) {
    if (rows.isEmpty()) return
    Heading(Language.spoken.volumes())
    rows.forEach { decision ->
        SwitchField(
            bodyName(session, decision.body.value),
            decision.included,
            { switch(decision.body, it) },
            tag = "$ACTS_ON:${decision.body.value}",
            note = { Caption(whyActsOn(decision.reason), Modifier.testTag("$ACTS_ON_WHY:${decision.body.value}")) },
            dim = !decision.included,
        )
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
private fun BodyInspector(session: Session, body: BodyId) {
    val composition = compositionOf(session.part, session.evaluation).firstOrNull { it.body == body } ?: return
    val hidden = body in session.view.hidden
    Caption(if (hidden) Language.spoken.hidden() else Language.spoken.shown(), Modifier.padding(top = 6.dp))
    InspectorButtons {
        if (hidden) {
            InspectorAction(SHOW_TITLE, Icons.Outlined.Visibility) { session.view.setHidden(Showing(setOf(body)), false) }
        } else {
            InspectorAction(HIDE_TITLE, Icons.Outlined.VisibilityOff) { session.view.setHidden(Showing(setOf(body)), true) }
        }
        InspectorAction(ISOLATE_TITLE, Icons.Outlined.CenterFocusStrong) { session.view.isolate(Showing(setOf(body))) }
    }
    StandingFields(session, Selection.Feature(body.creator))
    Heading(Language.spoken.madeOf())
    composition.volumes.forEach { volume ->
        val feature = session.part.featureOrNull(volume.feature) ?: return@forEach
        Row(
            Modifier.fillMaxWidth().height(30.dp).pointerTarget().clickable { session.view.select(Selection.Feature(feature.id)) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (volume.adds) "+" else "−",
                color = if (volume.adds) Included else MaterialTheme.colorScheme.error,
                modifier = Modifier.width(20.dp),
            )
            Text(feature.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Caption(kindOf(feature))
        }
    }
    session.part.featureOrNull(body.creator)?.let { VolumeMaterialRow(session, it.id, it.material) }
    val makers = composition.volumes.map { it.feature }.toSet() + body.creator
    ProblemsFoot(session) { it.feature in makers }
}

@Composable
private fun FacesInspector(session: Session, selection: Selection.Faces) {
    SideEffect { PanelWork.inspector++ }
    SideEffect { PanelWork.seen("FacesInspector") }
    val bodies = selection.faces.map { it.body }.distinct()
    // Several faces: what relates two of them, and what they measure together.
    if (selection.faces.size > 1) {
        // On one volume the title links it; on several it says how many.
        if (bodies.size > 1) Caption(Language.spoken.facesOnVolumes(selection.faces.size, bodies.size), Modifier.padding(top = 6.dp))
        Heading(Language.spoken.measures())
        val shown = session.view.shown
        remember(shown, selection.faces) {
            relationsOf(shown, selection.faces, Units.shown)
        }.forEach { ReadOnlyRow(it.kind.label, it.text) }
        // Three or more: how they all stand, where alike, and where their middle is.
        if (selection.faces.size > 2) {
            remember(shown, selection.faces) { sharedArrangement(selection.faces.map(shown::asDrawn), Units.shown) }?.let {
                ReadOnlyRow(RelationKind.ARRANGEMENT.label, "All ${it.word.lowercase()}")
            }
        }
        val measures = session.view.faceMeasures
        val faces = remember(selection.faces) { selection.faces.map { it.face } }
        // Where they are drawn: a part placed among others draws its solid's own volume moved.
        val drawn = remember(shown, selection.faces) { selection.faces.map(shown::asDrawn) }
        ReadOnlyRow(CENTROID, measures.drawnCentroidOf(drawn)?.let { pointText(it, Units.shown) } ?: MEASURING)
        ReadOnlyRow(Language.spoken.totalArea(), measures.areaOf(faces)?.let(Units.shown::area) ?: MEASURING)
        ReadOnlyRow(Language.spoken.outline(), Units.shown.length(remember(selection.faces) { outlineOf(selection.faces) }))
        return
    }
    // Read so that an edit of another feature, as each frame of a drag elsewhere, composes none of this again.
    val maker = watched(session, selection) { session.featureShownFor(selection)?.let { id -> session.part.featureOrNull(id) } } ?: return
    val face = selection.faces.singleOrNull() ?: return
    // A face is not its element: the element's own actions, kind and profile are the element's, picked by the link
    // in the title (report 531). Only the element's numbers that
    // move this face stand here, under the element's name: an extrusion's far end its extent and distance (on no other
    // face: "extend and distance are relevant for the \"opposite\" face of an extrude"), any face the sizes of it its
    // element's numbers drive.
    FaceSizeRows(session, maker, face) {
        // What adjusts this face, wherever it is held: what made it, or an extension or cut of it (report 672).
        val shows = { adjusted: FaceReference, body: BodyId? ->
            FaceName(adjusted.value) in face.origins && (body == null || body.value == face.body)
        }
        val holders = watched(session, face) {
            session.part.features.filter { holder ->
                holder.rotationsHeld.any { shows(it.face, it.body) } || holder.locationsHeld.any { shows(it.face, it.body) }
            }
        }
        FaceAdjustments(session, holders, shows)
    }
    // A flat round face: where its centre is and which way it faces, against the model's axes. A curved one shows
    // neither, nor its diameter: its radius stands among its sizes already (report 673).
    val measures = session.view.faceMeasures
    if (face.isOn(Plane::class) && remember(face) { isRound(face) }) {
        // Where it is drawn: a part placed among others draws its solid's own volume moved.
        val drawn = session.view.shown.asDrawn(face)
        val round = roundOf(face) { measures.centroidOf(listOf(it.face)) }
        ReadOnlyRow(CENTRE, round?.let { pointText(drawn.drawnAt(it.centre), Units.shown) } ?: MEASURING)
        remember(face) { roundAxisOf(face) }?.let(drawn::drawnAlong)?.let { axis ->
            ReadOnlyRow(NORMAL, axisAnglesText(axis, Units.shown))
            // Against its own sketch's axes too, where that sketch leans: the angles it was drawn to.
            session.localAxesOf(maker)?.let { local -> ReadOnlyRow(LOCAL_NORMAL, axisAnglesText(axis, local, Units.shown)) }
        }
    }
    // Any face's area and perimeter, to read: too rarely wanted to stand on the model.
    ReadOnlyRow(Language.spoken.area(), measures.areaOf(listOf(face.face))?.let(Units.shown::area) ?: MEASURING)
    ReadOnlyRow(Language.spoken.perimeter(), Units.shown.length(remember(face) { outlineOf(listOf(face)) }))
}

/** One size of a picked face: what it is called, its value as shown, and the element's number it is, where one drives it. */
private class FaceSizeRow(val label: String, val text: String, val size: DrivenSize?) {
    // Alike where what is shown is: a size worked out again, as at each turn of the view, composes nothing again.
    override fun equals(other: Any?) =
        other is FaceSizeRow && other.label == label && other.text == text && other.size?.expression == size?.expression

    override fun hashCode() = label.hashCode() * HASH + text.hashCode()
}

private const val HASH = 31

/**
 * [face]'s sizes: those [maker]'s numbers drive, to edit, under its name, an extrusion's far end its extent and distance
 * (on no other face: "extend and distance are relevant for the \"opposite\" face of an extrude"); then, under the
 * face's own heading, its material and the sizes nothing drives, to read.
 */
@Composable
private fun FaceSizeRows(session: Session, maker: Feature, face: FaceKey, adjustments: @Composable () -> Unit) {
    val rows = watched(session, face) {
        var side = 0
        session.faceSizeFields(face).map { (own, size) ->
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
    val (driven, own) = rows.partition { it.size != null }
    val chamfer = (maker.definition as? BlendFeature)?.takeIf { it.shape == BlendShape.CHAMFER }
    val numbers = driven.distinctBy { it.label }.filterNot { it.label == DISTANCE || it.label == SizeField.SECOND_DISTANCE.label }
    val extrusion = maker.definition as? ExtrudeFeature
    val farEnd = extrusion != null && isFarEnd(face)
    if (farEnd || numbers.isNotEmpty() || chamfer != null) Heading(maker.name)
    if (chamfer != null) ChamferFields(session, maker.id, chamfer, driven.firstOrNull()?.size?.half)
    numbers.forEach { row ->
        val size = checkNotNull(row.size)
        NumberField(row.label, row.text, expressionCheck(parametersInScope(session), size.dimension), {
            session.setDrivenSize(maker.id, size, it, on = face)
        })
    }
    if (farEnd) DeclaredFields(session, maker.id, checkNotNull(extrusion).extentValues(session))
    adjustments()
    Heading(Language.spoken.face())
    FaceMaterialRow(session, face)
    own.forEach { ReadOnlyRow(it.label, it.text) }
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
            measures.radius?.let { ReadOnlyRow(Language.spoken.radius(), units.length(it)) }
            measures.sweep?.takeIf { !selection.edges.single().isClosed }?.let { ReadOnlyRow(Language.spoken.angle(), units.angle(it)) }
            ReadOnlyRow(Language.spoken.length(), units.length(measures.length))
            EdgeDetails(session, selection.edges.single())
        }
        2 -> session.view.shown.let { shown ->
            val (a, b) = selection.edges
            relationOf(shown.asDrawn(a), shown.asDrawn(b))
        }?.let { relation ->
            relation.angle?.let { ReadOnlyRow(Language.spoken.angle(), units.angle(it)) }
            if (!relation.meets()) ReadOnlyRow(Language.spoken.distance(), units.length(relation.distance))
        } ?: TotalLength(selection)
        // Their count is the inspector's title already: what they measure together, as a chain double-clicked does.
        else -> TotalLength(selection)
    }
}

/** How long [selection]'s edges are together. */
@Composable
private fun TotalLength(selection: Selection.Edges) =
    ReadOnlyRow(TOTAL_LENGTH, Units.shown.length(selection.edges.sumOf { measuresOf(it.edge).length }))

/** Where picked vertices are: one its x, y and z and the faces that meet there; two the distance between them. */
@Composable
private fun VerticesInspector(session: Session, selection: Selection.Vertices) {
    val units = Units.shown
    when (selection.vertices.size) {
        1 -> session.view.shown.asDrawn(selection.vertices.single()).position.let { at ->
            ReadOnlyRow("X", units.length(at.x))
            ReadOnlyRow("Y", units.length(at.y))
            ReadOnlyRow("Z", units.length(at.z))
            VertexDetails(session, selection.vertices.single())
        }
        else -> {
            val points = selection.vertices.map { session.view.shown.asDrawn(it).position }
            if (points.size == 2) ReadOnlyRow(Language.spoken.distance(), units.length(points[0].distanceTo(points[1])))
            val middle = points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
            ReadOnlyRow(if (points.size == 2) MIDPOINT else CENTROID, pointText(middle, units))
            // Three fix a plane, where they are not on one line: which way it faces.
            ConstructionPicks.planeThrough(points)?.let {
                val (a, b, c) = points
                ReadOnlyRow(PLANE_NORMAL, axisAnglesText((b - a) cross (c - a), units))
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
    if (measured.isNotEmpty()) Heading(Language.spoken.measures())
    measured.forEach { ReadOnlyRow(if (it is Annotation.Angle) Language.spoken.angle() else Language.spoken.distance(), it.text) }
}

/** A value to read, not to edit, on the inspector's grid. */
@Composable
internal fun ReadOnlyRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag(READING), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(label)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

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
private fun PartPatternSection(session: Session, pattern: PartPattern) {
    Heading(pattern.name)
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
            ReadOnlyRow(Language.spoken.across(), acrossName(way.normal))
            NumberField("At", way.at, lengths, { set(way.copy(at = it)) })
        }
    }
    // Its plane or line taken from a click on the model, as a pattern or a mirror of a part's volumes takes its own.
    val picking = session.view.pickingForParts == pattern.name
    TextButton(onClick = { session.view.pickingPattern = if (picking) null else pattern }) {
        Text(
            when {
                picking -> Language.spoken.picking()
                pattern.way is PatternWay.Mirror -> Language.spoken.pickAFlatFaceToMirror()
                else -> Language.spoken.pickAFaceOrAnEdge()
            },
        )
    }
    InspectorButtons {
        DeleteButton(Language.spoken.dissolveItsCopiesStayAsInstances(pattern.name)) {
            session.changeDocument(session.document.dissolvingPattern(pattern.name))
        }
    }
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
