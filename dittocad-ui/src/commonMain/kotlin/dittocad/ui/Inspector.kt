package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dittocad.model.document.sphere
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetReason
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.cuts
import dittocad.model.evaluation.dissolvingPattern
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.isOverlapThreshold
import dittocad.model.evaluation.length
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
import dittocad.viewport.annotate
import kotlinx.coroutines.launch

/**
 * The inspector's title for [selection]: the feature, the body, the faces, the element or the part it shows, or with
 * nothing selected the part being edited, or [DOCUMENT] while the document is looked at as a whole.
 */
fun inspectorTitle(session: Session, selection: Selection): String = when (selection) {
    Selection.Empty -> if (session.view.inPart) session.part.name else DOCUMENT
    is Selection.Part -> session.document.parts.firstOrNull { it.id == selection.id }?.name ?: PART
    is Selection.Assembly -> session.document.assemblies.firstOrNull { it.id == selection.id }?.name ?: ASSEMBLY
    is Selection.Feature -> session.part.featureOrNull(selection.id)?.name ?: PART
    is Selection.Body -> bodyName(session, selection.id.value)
    is Selection.Bodies -> namesOf(session, selection)
    is Selection.Rows -> rowsInWords(selection)
    is Selection.Regions -> regionsInWords(session, selection)
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> describe(session, selection) ?: PART
    is Selection.Element -> session.part.elements.firstOrNull { it.id == selection.id }?.name ?: PART
}

/** What the inspector is titled where what it shows is gone. */
const val PART = "Part"

/** What the inspector is titled with nothing selected while the document is looked at as a whole. */
const val DOCUMENT = "Document"

/**
 * The inspector: what is selected, or with nothing selected the part. A feature shows its definition, every number in
 * the one number field, the volumes it acts on, and what failed; a face shows the feature that
 * made it; a body, what it is made of.
 */
@Composable
fun InspectorContent(session: Session) {
    SideEffect { PanelWork.seen("InspectorContent") }
    // What was just made opens the value it is made around here, where the model does not show it.
    val opening = session.view.opening?.takeIf {
        it.onModel == false
    }?.let { opening ->
        InspectorOpening(
            opening.field.label,
            close = { session.view.opening = null },
            escaped = { if (session.toolOpen) session.cancelTool() },
        )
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
    CompositionLocalProvider(LocalOpening provides opening) { Inspected(session, selection) }
}

/** What [selection] picks, by name: alike for the same picks found again in another result, whatever objects they are. */
private fun keyOf(selection: Selection): Any = when (selection) {
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> selection.picks.let { picks ->
        listOf(
            selection::class,
            picks.faces.map { it.body to it.face.name },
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
    SideEffect { PanelWork.seen("Inspected") }
    HintedColumn(Modifier.padding(horizontal = 14.dp), after = PANEL_FOOT) {
        // The move or cut tool open is what the inspector shows until it is applied or cancelled; a pick waited for heads it.
        when (val open = session.openTool()) {
            is OpenTool.Move -> {
                MoveToolInspector(session, open.tool)
                return@HintedColumn
            }
            is OpenTool.Cut -> {
                CutToolInspector(session, open.tool)
                return@HintedColumn
            }
            null -> Unit
            is OpenTool.Construct -> {
                ToolHead(session, open)
                ConstructWayField(session, open.tool)
            }
            else -> ToolHead(session, open)
        }
        // In an open sketch, how defined it is stays at the top, its list open as its items are picked from it; under it
        // what is picked, in place of the sketch itself.
        session.view.sketch.feature?.let { open ->
            // A sketch in space: how defined it is, what can hold what is picked, and its constraints.
            if (spaceOf(session, open) != null) {
                SpaceSketchInspector(session, open)
                return@HintedColumn
            }
            session.evaluation.sketches[open]?.let { SketchFreedom(session, it) }
            val picks = session.view.sketch.picked
            val drawn = sketchOf(session, open)
            if (drawn != null && picks.isNotEmpty()) {
                SketchPicksInspector(session, open, drawn, picks)
                return@HintedColumn
            }
            // Nothing of it picked, the sketch itself, whatever stayed picked on the model as it opened.
            session.part.featureOrNull(open)?.let {
                FeatureInspector(session, it)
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
        is Selection.Feature -> watched(session, selection.id) { session.part.featureOrNull(selection.id) }?.let {
            FeatureInspector(session, it)
        }
        is Selection.Body -> BodyInspector(session, selection.id)
        is Selection.Bodies -> selection.ids.forEach { body ->
            Heading(bodyName(session, body.value))
            BodyInspector(session, body)
        }
        is Selection.Faces -> FacesInspector(session, selection)
        is Selection.Edges -> EdgesInspector(session, selection)
        is Selection.Vertices -> VerticesInspector(session, selection)
        is Selection.Mixed -> MixedInspector(selection)
        is Selection.Element -> session.part.elements.firstOrNull { it.id == selection.id }?.let { ElementInspector(session, it) }
        // Regions of a sketch picked on the model: what they measure, and what can be made of them (report 633).
        is Selection.Regions -> session.evaluation.sketches[selection.sketch]?.let { solved ->
            RegionsSection(session, selection.sketch, solved, selection.regions)
        }
        // Each row picked, by name, as the elements panel shows it: a link to it alone (owner report 620).
        is Selection.Rows -> {
            selection.rows.forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PickLink(session, row, inspectorTitle(session, row))
                    // An instance is marked, its settings its source's (owner report 623).
                    (row as? Selection.Part)?.let { part -> session.document.parts.firstOrNull { it.id == part.id }?.link?.source }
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
            // What every one of them holds, set on all of them at once (owner report 623).
            SharedSettings(session, selection.rows)
            session.partClearanceText()?.let { ReadOnlyRow("Clearance", it) }
            session.pickedClash()?.let { ReadOnlyRow("Overlap", "${Units.written.length(it.volume)}³") }
        }
    }
}

/** A part: its name, its own parameters, its document's, and what failed in it. */
@Composable
private fun PartInspector(session: Session, part: PartId) {
    val shown = session.document.parts.firstOrNull { it.id == part } ?: return
    // An instance is made as its source is made, its origin and parameters the source's: marked by the link beside its
    // name, whose tooltip names the source and whose click selects it (report 621).
    val source = shown.link?.source?.let { linked -> session.document.parts.firstOrNull { it.id == linked } }
    // How it can move is a mark beside its name, never a row of the document's (owner report 622).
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
    // Where its overlaps are meant, as a press fit's or a spring's, they are warned of no more (owner report 573); an
    // instance follows its source, so its switch is its source's.
    // An assembly it is in with the switch on holds it on: shown so, marked where it is set, not to be switched here
    // (owner report 624).
    val owner = source ?: shown
    val held = session.ignoringAssemblyOf(owner.id)
    SwitchField(
        IGNORE_OVERLAPS,
        owner.ignoreOverlaps || held != null,
        { session.ignoreOverlaps(owner.id, it) },
        tag = IGNORE_OVERLAPS,
        mark =
        held?.let { { InheritedMark(session, Selection.Assembly(it)) } }
            ?: source?.let { { InheritedMark(session, Selection.Part(it.id)) } },
        enabled = held == null,
    )
    session.patternOf(part)?.let { PartPatternSection(session, it) }
    ParametersSection(session, ParameterScope.OfPart(part))
    // A problem names a feature of its own part, which is selected only where that part is being edited.
    Problems(session, session.resultOf(part), fixing = session.view.inPart && part == session.active)
    // The document's own, last, under its heading: nothing of the part's stands after it (owner report 622). Its overlap
    // warning threshold with them: the inspector shows nothing with nothing picked unless set to (report 639).
    ParametersSection(session, ParameterScope.OfDocument)
    DecimalsRow(session)
    if (session.document.parts.size > 1) OverlapThresholdRow(session)
}

/** An assembly: its name, what it holds, and what it is an instance of where it is one. */
@Composable
private fun AssemblyInspector(session: Session, assembly: AssemblyId) {
    val shown = session.document.assemblies.firstOrNull { it.id == assembly } ?: return
    val source = shown.link?.source?.let { linked -> session.document.assemblies.firstOrNull { it.id == linked } }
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
        IGNORE_OVERLAPS,
        shown.ignoreOverlaps || held != null,
        { session.ignoreOverlaps(assembly, it) },
        tag = IGNORE_OVERLAPS,
        mark = held?.let { { InheritedMark(session, Selection.Assembly(it)) } },
        enabled = held == null,
    )
    val parts = session.document.partsWithin(assembly).size
    ReadOnlyRow("Parts", if (parts == 1) "1 part" else "$parts parts")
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

/** What the document's overlap warning threshold is called, and what it must be. */
const val OVERLAP_THRESHOLD = "Overlap warning threshold"
private const val THRESHOLD_WANTED = "a length of nothing or more, written exactly, as 0.05 mm"

/** The part inspector's switch that stops a part's overlaps with other parts being warned of, and its tag. */
const val IGNORE_OVERLAPS = "Ignore overlaps"

/** The document's joints, each how it holds, at what size where it holds one, why where it cannot, and a way to remove it. */
@Composable
private fun JointsSection(session: Session) {
    val joints = session.document.joints
    if (joints.isEmpty()) return
    Heading("Joints")
    val joined = session.joined()
    joints.forEachIndexed { index, joint ->
        val set = { changed: Joint -> session.setJoints(joints.toMutableList().also { it[index] = changed }, index)?.let(session::refuse) }
        val named = { end: PartFace -> session.document.part(end.part).let { "${it.name}: ${Names.ofEnd(it, end)}" } }
        Caption("${joint.name}: ${named(joint.a)} to ${named(joint.b)}")
        // Each end its face, or the origin of its part or of one of the part's elements.
        listOf("First" to joint.a, "Second" to joint.b).forEachIndexed { which, (label, end) ->
            val origins = listOf(PartFace.origin(end.part)) +
                session.document.part(end.part).elements.map { PartFace.origin(end.part, it.id) }
            val ends = listOfNotNull(end.takeUnless { it.isOrigin }) + origins
            Choice(label, ends, end, { Names.ofEnd(session.document.part(it.part), it) }) {
                set(if (which == 0) joint.copy(a = it) else joint.copy(b = it))
            }
        }
        // Stops stay stops, and a joint that holds the parts stays one.
        val kinds = JointKind.entries.filter { it.stops == joint.holds.stops }
        Choice("Joint", kinds, joint.holds, { it.word.replaceFirstChar(Char::uppercase) }) { kind ->
            // A hinge or a slider starts free, its limits both nothing, in its own kind of size.
            val none = if (kind.length) startingSize(0.0) else Units.written.angle(0.0)
            set(if (kind.limits && kind != joint.holds) joint.copy(holds = kind, value = none, upTo = none) else joint.copy(holds = kind))
        }
        if (joint.holds.limits) {
            // Limits the same are none: it turns or slides freely.
            val check =
                expressionCheck(session.evaluation.parameters.ofDocument, if (joint.holds.length) Dimension.LENGTH else Dimension.ANGLE)
            NumberField("From", joint.value, check, { set(joint.copy(value = it)) })
            NumberField("To", joint.upTo, check, { set(joint.copy(upTo = it)) })
            Choice("Moves", listOf(false, true), joint.at != null, { if (it) "At a size" else "Freely between them" }) {
                session.drive(index, if (it) joint.value else null)
            }
            joint.at?.let { at -> NumberField("At", at, check, { session.drive(index, it) }) }
        }
        if (joint.holds.sized) {
            val dimension = if (joint.holds.length) Dimension.LENGTH else Dimension.ANGLE
            val check = expressionCheck(session.evaluation.parameters.ofDocument, dimension)
            val label = when {
                joint.holds.stops -> "From"
                joint.holds.length -> "Distance"
                else -> "Angle"
            }
            NumberField(label, joint.value, check, { set(joint.copy(value = it)) })
            if (joint.holds.stops) {
                NumberField("To", joint.upTo, check, { set(joint.copy(upTo = it)) })
                // Stops can hold the parts at a size between them: a hinge set to an angle, a slider to a travel.
                Choice("Moves", listOf(false, true), joint.at != null, { if (it) "At a size" else "Freely between them" }) {
                    session.drive(index, if (it) joint.value else null)
                }
                joint.at?.let { at -> NumberField("At", at, check, { session.drive(index, it) }) }
            }
        }
        joined.problems[index]?.let { FailureCard(Failure("${joint.name} does not hold", it.message, hint = it.remedy), inline = true) }
        if (index in joined.redundant) Caption(REDUNDANT)
        if (joint.holds.stops || joint.holds.limits) session.view.stopped?.let { Caption(it) }
        val scope = rememberCoroutineScope()
        InspectorButtons {
            if (joint.holds.stops ||
                (joint.holds.limits && joint.value != joint.upTo)
            ) {
                InspectorAction(SWEEP, Icons.Outlined.PlayArrow) { scope.launch { session.sweep(index) } }
            }
            DeleteButton("Delete this joint; the parts it held move freely") {
                session.setJoints(joints.filterIndexed { at, _ -> at != index })
            }
        }
    }
}

@Composable
private fun Problems(session: Session, result: Session.PartResult, fixing: Boolean) {
    if (result.evaluation.problems.isEmpty()) return
    Heading("Problems")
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
    }
    SnapLinksSection(session, session.active, HandleOwner.Element(element.id))
    Heading("Made of")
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
private fun FeatureInspector(session: Session, feature: Feature, face: FaceKey? = null, controls: @Composable () -> Unit = {}) {
    SideEffect { PanelWork.seen("FeatureInspector") }
    // What stands under here is given the feature's id and the one thing of it each shows, never the feature whole:
    // a number of it edited every frame, as a drag does, composes again only what shows that number.
    val id = feature.id
    // A linked copy, as Clone for each interaction makes, is marked as any instance is.
    val copied = feature.link?.let { session.part.featureOrNull(it.source) }
    if (face == null) {
        NameField(feature.name, copied?.let { instanceMark(session, Selection.Feature(it.id), it.name) }) { name ->
            session.update(id) { current -> current.copy(name = name) }
        }
    }
    FeatureButtons(session, id, feature.suppressed)
    if (feature.suppressed) Caption("Suppressed", Modifier.padding(vertical = 4.dp))
    // Read from the part in a scope of their own: an edit elsewhere composes this again only where what they read changed.
    val declares = feature.definition.values() != null
    if (declares) DeclaredValues(session, id, feature.definition, face)
    if (!declares) {
        when (val definition = feature.definition) {
            is CodeFeature -> CodeEditor(session, feature.id, definition)
            is SketchFeature -> SketchEditor(session, feature.id, definition.sketch)
            is FaceMoveFeature -> FaceMoveEditor(session, feature.id, definition)
            is ImportedFeature -> if (definition.fromFile) {
                ImportedEditor(session, feature.id, definition)
            } else {
                SphereEditor(session, feature.id, definition)
            }
            is FaceDeleteFeature -> FaceDeleteEditor(session, definition)
            // Only read from an older file, and made a link as it opens: nothing to edit.
            is FaceConstraintFeature -> Unit
            // Drawn from their declared values above.
            is BlendFeature, is ShellFeature, is DraftFeature, is ExtrudeFeature, is RevolveFeature, is SweepFeature, is PatternFeature,
            is MirrorFeature, is PlaneCutFeature, is ConstructionFeature,
            -> Unit
        }
    }
    // Why it failed under the values that make it, so the one typed first stays at the top; its edit, suppress and
    // delete are the buttons above already.
    watched(session, id) {
        session.evaluation.outcomes[id] as? FeatureOutcome.Failed
    }?.let { FailureCard(session.failureOf(it.problem), inline = true, actions = false) }
    // A face's rotation is an attribute of what it belongs to: edited where that is, never apart.
    FaceRotations(session, feature, face?.let { FaceReference(it.face.name.value) })
    if (face == null) StandingFields(session, Selection.Feature(feature.id))
    // A face picked has its own Material row, which says where the volume's comes from: one is shown, not two.
    if (face == null) VolumeMaterialRow(session, id, feature.material)
    LinksSection(session, id)
    controls()
    // Controls before calculations (docs/ux-standards.md §13): what it reads, under all that edits it.
    FeatureReadings(session, feature)
}

/** A solid read from a file: the file, and how many volumes it gave where it holds a whole file. */
@Composable
private fun FileReadings(session: Session, feature: FeatureId, definition: ImportedFeature) {
    ReadOnlyRow("From", definition.file)
    if (definition.placing != null) return
    watched(session, feature) {
        session.evaluation.outcomes[feature] as? FeatureOutcome.Done
    }?.let { ReadOnlyRow("Volumes", "${it.created.size}") }
}

/** What [feature] has that is read, not edited: what it acts on and how many of each, under every control of it. */
@Composable
private fun FeatureReadings(session: Session, feature: Feature) {
    when (val definition = feature.definition) {
        is ShellFeature -> ReadOnlyRow("Open faces", "${definition.open.size}")
        is ImportedFeature -> if (definition.fromFile) FileReadings(session, feature.id, definition)
        is FaceDeleteFeature -> ReadOnlyRow("Faces", "${definition.faces.size}")
        is FaceConstraintFeature -> ReadOnlyRow("Linked to", Names.ofFace(session.part, definition.held.value))
        is PatternFeature -> ReadOnlyRow("Repeats", session.repeatedName(definition.source, definition.body))
        is MirrorFeature -> ReadOnlyRow("Reflects", session.repeatedName(definition.source, definition.body))
        is BlendFeature -> {
            // What it blends, each kind always shown, so a pick of one kind moves none of them.
            ReadOnlyRow("Edges", "${definition.edgesNamed.size}")
            ReadOnlyRow("Faces", "${definition.faces.size}")
            ReadOnlyRow("Volumes", "${definition.bodies.size}")
        }
        else -> Unit
    }
}

/** What an element's inspector says it is: an element, in the element or the part that holds it. */
internal fun elementCaption(holder: String) = "Element in $holder"

/** An element's switch that makes its volumes one solid, and what its tooltip says it does. */
const val COMBINE_CHILDREN = "Combine children"
const val COMBINE_CHILDREN_TIP =
    "On: every volume inside this element joins into one solid where they touch or overlap. Off: each stays a separate volume."

/** The tag of an element's Combine children switch, before its id. */
const val COMBINE_CHILDREN_TAG = "combine-children"

/** What each of an element's actions says it does. */
const val ELEMENT_EDIT_TIP = "Open this element to edit what is inside it (or double-click it)"
const val ELEMENT_UNLINK_TIP = "Cut this element's links: an instance gets a copy of its own, and stops following its source"
const val FEATURE_UNLINK_TIP = "Cut this feature's links: it keeps what it reads now, where it is, and stops following it"
const val COPY_UNLINK_TIP = "Unlink a copy into a feature of its own: it stays where it is and stops following the pattern"
const val ELEMENT_RELINK_TIP = "Make this element's copies instances again, so an edit of one is an edit of all"
const val ELEMENT_DELETE_TIP = "Delete this element and everything inside it"

/** What an instance says it is: an instance of [source], edited there. */
fun instanceCaption(source: String) = "Instance of $source"

/** The mark beside an instance's name: the link, its tooltip naming [source], a click selecting it (owner report 621). */
private fun instanceMark(session: Session, source: Selection, name: String): @Composable () -> Unit =
    { InheritedMark(session, source, Icons.Outlined.Link, instanceCaption(name)) }

/** What an imported part's title says on pointing at it. */
private const val IMPORTED_TIP = "Not editable here, but its parameters: open its document to change it, then refresh imports"

/** Make independent, for the instance selected, beside what else can be done to it. */
@Composable
private fun MakeIndependentButton(session: Session, whyNot: String? = null) = InspectorAction(
    MAKE_INDEPENDENT_TITLE,
    Icons.Outlined.LinkOff,
    enabled = whyNot == null && session.instanceSelected(),
    // Why it cannot be, on the button itself, never a sentence under it (owner report 621).
    tip = whyNot?.let { "$CANNOT_MAKE_INDEPENDENT: $it" },
) { session.makeIndependent() }

/** What Make independent's tooltip says before why, where an instance cannot be made independent. */
const val CANNOT_MAKE_INDEPENDENT = "Cannot be made independent"

/**
 * The mark beside a reflected part's name, its tooltip saying what that means: an icon, never a sentence under the name
 * (owner report 621). Its sketches are drawn as its features make it, before the reflection.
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
private fun FeatureButtons(session: Session, feature: FeatureId, suppressed: Boolean) {
    InspectorButtons {
        // Into the feature's own edit context, as a double click on it goes (report 359).
        opening(session, Selection.Feature(feature))?.let { open -> EditAction("Open this feature to edit it (or double-click it)", open) }
        SuppressAction(suppressed) { session.update(feature) { it.copy(suppressed = !suppressed) } }
        if (session.part.featureOrNull(feature)?.link != null) MakeIndependentButton(session)
        if (session.isLinked(feature) || session.unlinkableCopies(feature).isNotEmpty()) {
            val tip = if (session.isLinked(feature)) FEATURE_UNLINK_TIP else COPY_UNLINK_TIP
            UnlinkButton(session, session.linkChoices(feature), tip) { session.unlink(feature) }
        }
        DeleteButton("Delete this feature") { session.delete(feature) }
    }
}

/** Whether [feature] makes a volume, which its Location row places. */
@Composable
private fun makesVolume(session: Session, feature: FeatureId): Boolean =
    watched(session, feature, "volume") { session.evaluation.bodies.keys.any { it.creator == feature } }

/**
 * What [read] finds in [session], read so that only a change of what it finds composes its reader again: an
 * evaluation made anew every frame of a drag that leaves this as it was composes nothing.
 */
@Composable
private fun <T> watched(session: Session, vararg keys: Any?, read: () -> T): T =
    remember(session, *keys) { derivedStateOf(structuralEqualityPolicy(), read) }.value

/**
 * What the volumes [feature] makes look like: the material the user chose, or else the colours a file gave them, or
 * else the part's colour, which they inherit. A feature that makes no volume has none.
 */
@Composable
private fun VolumeMaterialRow(session: Session, feature: FeatureId, material: Material?) {
    val body = watched(session, feature) { session.evaluation.bodies.keys.firstOrNull { it.creator == feature } } ?: return
    val group = session.painting.groupOf(body)
    val given = if (group == null) watched(session, body) { session.evaluation.givenColours[body]?.body } else null
    // Where the user chose one, what shows without it matters only to say where it would come from.
    MaterialRow(
        MATERIAL,
        material,
        given?.let(::Material) ?: inheritedMaterial(session.painting.partColour),
        if (given != null) "from the file" else "the part's",
        session::beginGesture,
        session::endGesture,
    ) { picked -> session.update(feature) { it.copy(material = picked) } }
}

/** What [face] looks like: the material the user chose, kept by the feature that made its volume, or else its volume's. */
@Composable
private fun FaceMaterialRow(session: Session, face: FaceKey) {
    val body = BodyId(face.body)
    val maker = session.part.featureOrNull(body.creator) ?: return
    val name = face.face.name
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
        if (fromFile != null) "from the file" else "the volume's",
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
internal const val MATERIAL = "Material"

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
        Text("Name", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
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

/** A solid made as a sphere: what it does, its radius, where its centre stands, and the volumes it acts on. */
@Composable
private fun SphereEditor(session: Session, feature: FeatureId, definition: ImportedFeature) {
    val ball = definition.sphere ?: return
    val operation = definition.operation ?: Operation.NewBody
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    fun set(changed: ImportedFeature) = session.update(feature) { it.copy(definition = changed) }
    Heading("Sphere")
    OperationChoice(session, feature, operation)
    NumberField("Radius", ball.radius, length, { set(definition.copy(shape = SolidShape.Sphere(it))) })
    XyzField("Centre", definition.origin, length) { index, written ->
        set(definition.copy(origin = definition.origin.mapIndexed { at, old -> if (at == index) written else old }))
    }
    Targets(session, feature, operation.targets)
}

/** A solid read from a file: the file it came from, where it was moved, and what the check found wrong with it. */
@Composable
private fun ImportedEditor(session: Session, feature: FeatureId, definition: ImportedFeature) {
    val outcome = watched(session, feature) { session.evaluation.outcomes[feature] }
    // A placed solid of a file moves by its origin from where the file puts it; a whole file's solids stand as it puts them.
    if (definition.placing != null) {
        val inScope = watched(session) { session.evaluation.parameters.inScope }
        val check = remember(inScope) { expressionCheck(inScope, Dimension.LENGTH) }
        XyzField("Moved by", definition.origin, check) { index, written ->
            session.dragTo(feature, listOf(Change(Target.Origin(index), written)))
        }
    }
    if (outcome !is FeatureOutcome.Failed) {
        watched(session, feature) {
            session.evaluation.problems.filter { it.feature == feature }
        }.forEach { FailureCard(session.failureOf(it), inline = true) }
    }
}

/**
 * The rotations of faces [holder] holds, attributes of what it makes or of the extension or cut it is: for each, the
 * face, the axis it rotates about, an edge or round face's axis it was picked about, X, Y or Z through a point, or a
 * construction line of the part, and how far.
 */
@Composable
private fun FaceRotations(session: Session, holder: Feature, only: FaceReference?) {
    val shown = holder.rotationsHeld.any { only == null || it.face == only } || holder.locationsHeld.any { only == null || it.face == only }
    // The list is named, each change a card of its own under it (report 672).
    if (shown) Heading(FACE_CHANGES)
    holder.rotationsHeld.forEachIndexed { index, rotation ->
        if (only != null && rotation.face != only) return@forEachIndexed
        val set = { changed: FaceRotation ->
            session.update(holder.id) { it.holding(it.rotationsHeld.mapIndexed { at, old -> if (at == index) changed else old }) }
        }
        // Each an item of its own: deleted, its face stands unrotated (report 664).
        val deleted = { session.update(holder.id) { it.holding(it.rotationsHeld.filterIndexed { at, _ -> at != index }) } }
        InspectorItem("Rotation of ${Names.ofFace(session.part, rotation.face.value)}", deleted) {
            FaceRotationEditor(session, holder.id, rotation, set)
        }
    }
    holder.locationsHeld.forEachIndexed { index, location ->
        if (only != null && location.face != only) return@forEachIndexed
        val placed = { next: List<FaceLocation> -> session.update(holder.id) { it.locating(next) } }
        // Deleted, its face stands where what made it put it.
        InspectorItem("Location of ${Names.ofFace(session.part, location.face.value)}", { placed(holder.locationsHeld - location) }) {
            XyzField("Location", location.location, expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)) {
                    axis,
                    written,
                ->
                val moved = location.copy(location = location.location.mapIndexed { at, old -> if (at == axis) written else old })
                placed(holder.locationsHeld.mapIndexed { at, old -> if (at == index) moved else old })
            }
        }
    }
}

@Composable
private fun FaceRotationEditor(session: Session, holder: FeatureId, rotation: FaceRotation, set: (FaceRotation) -> Unit) {
    val scope = session.evaluation.parameters.inScope
    val principal = Axis.entries.map { axis ->
        (rotation.about as? RotationAxis.Principal)?.takeIf { it.axis == axis } ?: RotationAxis.Principal(axis)
    }
    val lines = session.part.features.filter { (it.definition as? ConstructionFeature)?.datum is Datum.Line }
        .map { RotationAxis.Construction(it.id) }
    val axes = (listOf(rotation.about) + principal + lines).distinct()
    // Any axis input takes a round face's axis (docs/ux-standards.md §1, report 521), in the one field (report 672).
    val picking = session.pickingOnModel(holder, OnModel.ROUND_FACE)
    val pick = PickOnModel(OnModel.ROUND_FACE.pick, OnModel.ROUND_FACE.waiting, picking) { session.pickOnModel(holder, OnModel.ROUND_FACE) }
    SelectField("About", axes, rotation.about, { turnAxisName(session, it) }, pick) { set(rotation.copy(about = it)) }
    (rotation.about as? RotationAxis.Principal)?.let { through ->
        XyzField("Through", through.origin, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
            set(rotation.copy(about = through.copy(origin = through.origin.mapIndexed { at, old -> if (at == index) written else old })))
        }
    }
    NumberField("Angle", rotation.angle, expressionCheck(scope, Dimension.ANGLE), { set(rotation.copy(angle = it)) })
}

/** What the list of a volume's face changes, each a location or a rotation of one of its faces, is headed. */
const val FACE_CHANGES = "Face changes"

/** What [axis] is called in the inspector: the edge or the axis it was made about, X, Y or Z, or its construction line's name. */
internal fun turnAxisName(session: Session, axis: RotationAxis): String = when (axis) {
    is RotationAxis.Edge -> "Edge"
    is RotationAxis.OfFace -> "Axis of ${Names.ofFace(session.part, axis.face.value)}"
    is RotationAxis.Principal -> axis.axis.name
    is RotationAxis.Construction -> session.part.features.firstOrNull { it.id == axis.feature }?.name ?: axis.feature.value
    is RotationAxis.Fixed -> "Fixed line"
    is RotationAxis.OwnAxis -> "Own axis ${if (axis.which == 0) "U" else "V"} of ${Names.ofFace(session.part, axis.face.value)}"
}

/** Faces deleted from a solid, the gap healed: the faces it took out. */
@Composable
private fun FaceDeleteEditor(session: Session, definition: FaceDeleteFeature) {
    Caption("Deleted ${definition.faces.joinToString { Names.ofFace(session.part, it.value) }}")
}

/**
 * A face move, an extension where it takes its face out and a cut where it takes it in: the face it moves, which of the
 * two it is, and how far, a length never negative (owner report 283).
 */
@Composable
private fun FaceMoveEditor(session: Session, feature: FeatureId, definition: FaceMoveFeature, named: Boolean = true) {
    val values = session.evaluation.parameters.inScope
    val length = expressionCheck(values, Dimension.LENGTH)
    val positive = { text: String ->
        val checked = length(text)
        val value = lengthOf(definitionOf(text, Dimension.LENGTH, values), values)
        if (checked is FieldCheck.Valid && value != null && value < 0.0) FieldCheck.Invalid("a distance is never negative") else checked
    }
    // Every face it moves, as several picked together move; in a list of edits, the item's title says it.
    if (named) Caption(definition.faces.joinToString(", ") { Names.ofFace(session.part, it.value) })
    val kinds = listOf(Makes.ADD, Makes.CUT)
    val kind = if (definition.cuts) Makes.CUT else Makes.ADD
    Choice("Type", kinds, kind, { if (it == Makes.CUT) "Cut" else "Extend" }, Makes::icon) { chosen ->
        session.update(feature) { it.made(definition.moving(chosen == Makes.CUT, definition.length)) }
    }
    NumberField("Distance", definition.length, positive, { written ->
        session.update(feature) { it.made(definition.moving(definition.cuts, written)) }
    })
}

// Said of a joint the others already hold.
internal const val REDUNDANT = "Already fixed by the other joints: it changes nothing"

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

/** What [feature] makes with its volume, a sphere's or a script's, the choice keeping the targets it had. */
@Composable
private fun OperationChoice(session: Session, feature: FeatureId, operation: Operation) {
    Choice("Type", Makes.entries, Makes.of(operation), Makes::label, Makes::icon) { chosen ->
        val definition = checkNotNull(session.part.featureOrNull(feature)).definition
        session.setDefinition(feature, definition.withOperation(chosen.operation(operation.targets ?: TargetScope())))
    }
    // Beside what it does, where that can leave its volumes in pieces.
    ApartSwitch(session, feature, operation)
}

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
    val rows = session.evaluation.targetsOf(feature)?.decisions.orEmpty()
    if (rows.isEmpty()) return
    Heading("Volumes")
    rows.forEach { decision ->
        SwitchField(
            bodyName(session, decision.body.value),
            decision.included,
            { session.setActsOn(feature, decision.body, it) },
            tag = "$ACTS_ON:${decision.body.value}",
            note = { Caption(whyActsOn(decision.reason), Modifier.testTag("$ACTS_ON_WHY:${decision.body.value}")) },
            dim = !decision.included,
        )
    }
}

/** Marks the words saying why a volume is acted on, or not, by the volume's id. */
const val ACTS_ON_WHY = "acts-on-why"

/** Why an element acts on a volume, or does not, as its row in the inspector says it. */
internal fun whyActsOn(reason: TargetReason): String = when (reason) {
    TargetReason.OVERLAPS -> "Meets its tool volume"
    TargetReason.CROSSES -> "The plane crosses it"
    TargetReason.LISTED -> "Listed"
    TargetReason.FORCED_IN -> "Let in by you"
    TargetReason.EXCLUDED -> "Kept out by you"
    TargetReason.NOT_LISTED -> "Not listed"
    TargetReason.APART -> "Clear of its tool volume"
    TargetReason.SHARES_FACE -> "Shares a face with its tool volume"
    TargetReason.TOUCHES_ONLY -> "Only touches its tool volume"
}

/** A code volume: what it makes and with what, then the controls its code declares, then the code itself. */
@Composable
private fun CodeEditor(session: Session, feature: FeatureId, definition: CodeFeature) {
    val source = definition.source
    val drafted = session.drafts[feature]?.takeIf { it.source == source }?.value
    var text by remember(feature, source) { mutableStateOf(drafted ?: TextFieldValue(source)) }
    val write: (TextFieldValue) -> Unit = { value ->
        text = value
        if (value.text == source) session.drafts.remove(feature) else session.drafts[feature] = CodeDraft(source, value)
    }
    val run = {
        session.drafts.remove(feature)
        if (text.text != source) session.update(feature) { it.copy(definition = definition.copy(source = text.text)) }
    }
    OperationChoice(session, feature, definition.operation)
    // Where what it makes stands: its Location, as everything's; the script's own zero only while it makes nothing.
    if (!makesVolume(session, feature)) {
        XyzField(LOCATION_ROW, definition.origin, expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)) {
                index,
                written,
            ->
            session.dragTo(feature, listOf(Change(Target.Origin(index), written)))
        }
    }
    Targets(session, feature, definition.operation.targets)
    FaceInputs(session, feature, definition)
    SketchInputs(session, feature, definition)
    ControlsSection(session, feature)
    Heading("Code")
    ScriptEditor(
        text,
        write,
        session.scripts,
        session.evaluation.parameters.inScope,
        LocalCodeTheme.current,
        run,
        Modifier.fillMaxWidth().height(CODE_HEIGHT),
        toParameter = { session.goToParameter(it) },
        problem = session.evaluation.problems.firstOrNull { it.feature == feature && it.source != null }?.let { codeProblemOf(it, source) },
    )
    Button(onClick = run, enabled = text.text != source, modifier = Modifier.padding(vertical = 8.dp)) { Text("Run") }
}

/**
 * The faces [feature]'s code reads, each input it declares a slot: the face bound to it, or none yet, and a face picked
 * on the model to bind it to, linked as an extrusion from a face is, so the code follows the face.
 */
@Composable
private fun FaceInputs(session: Session, feature: FeatureId, definition: CodeFeature) {
    val inputs = session.scripts.inputNames(definition.source)
    if (inputs.isEmpty()) return
    Heading("Faces")
    inputs.forEach { input ->
        val picking = session.view.pickingFace == feature && session.view.pickingInput == input
        Row(Modifier.fillMaxWidth().testTag("$FACE_INPUT:$input"), verticalAlignment = Alignment.CenterVertically) {
            Text(input, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
            Caption(definition.inputs[input]?.let(session::describe) ?: "No face is picked", Modifier.weight(1f))
            TextButton(onClick = {
                session.view.pickingInput = input.takeIf { !picking }
                session.view.pickingFace = feature.takeIf { !picking }
            }) { Text(if (picking) "Picking a face" else "Pick a face") }
        }
    }
}

/** Marks a code feature's slot for each face input, followed by the input's name. */
const val FACE_INPUT = "face-input"

/** The controls [feature]'s code offers, each a value to set as what it holds is set. */
@Composable
private fun ControlsSection(session: Session, feature: FeatureId) {
    val controls = session.controls(feature)
    if (controls.isEmpty()) return
    Heading("Controls")
    controls.forEach { control -> ControlRow(control) { session.setControl(feature, control.id, it) } }
}

@Composable
private fun BodyInspector(session: Session, body: BodyId) {
    val composition = compositionOf(session.part, session.evaluation).firstOrNull { it.body == body } ?: return
    val hidden = body in session.view.hidden
    Caption(if (hidden) "Hidden" else "Shown", Modifier.padding(top = 6.dp))
    InspectorButtons {
        if (hidden) {
            InspectorAction(SHOW_TITLE, Icons.Outlined.Visibility) { session.view.setHidden(Showing(setOf(body)), false) }
        } else {
            InspectorAction(HIDE_TITLE, Icons.Outlined.VisibilityOff) { session.view.setHidden(Showing(setOf(body)), true) }
        }
        InspectorAction(ISOLATE_TITLE, Icons.Outlined.CenterFocusStrong) { session.view.isolate(Showing(setOf(body))) }
    }
    StandingFields(session, Selection.Feature(body.creator))
    Heading("Made of")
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
}

@Composable
private fun FacesInspector(session: Session, selection: Selection.Faces) {
    SideEffect { PanelWork.inspector++ }
    SideEffect { PanelWork.seen("FacesInspector") }
    val bodies = selection.faces.map { it.body }.distinct()
    // Several faces: what relates two of them, and what they measure together.
    if (selection.faces.size > 1) {
        Caption(
            "${selection.faces.size} faces on ${bodies.size} ${if (bodies.size == 1) "volume" else "volumes"}",
            Modifier.padding(top = 6.dp),
        )
        Heading("Measures")
        val shown = session.view.shown
        remember(shown, selection.faces) {
            relationsOf(shown, selection.faces, Units.shown)
        }.forEach { ReadOnlyRow(it.kind.label, it.text) }
        // Three or more: how they all stand, where alike, and where their middle is.
        if (selection.faces.size > 2) {
            remember(selection.faces) { sharedArrangement(selection.faces, Units.shown) }?.let {
                ReadOnlyRow(RelationKind.ARRANGEMENT.label, "All ${it.word.lowercase()}")
            }
        }
        val measures = session.view.faceMeasures
        val faces = remember(selection.faces) { selection.faces.map { it.face } }
        ReadOnlyRow(CENTROID, measures.centroidOf(faces)?.let { pointText(it, Units.shown) } ?: MEASURING)
        ReadOnlyRow("Total area", measures.areaOf(faces)?.let(Units.shown::area) ?: MEASURING)
        ReadOnlyRow("Outline", Units.shown.length(remember(selection.faces) { outlineOf(selection.faces) }))
        return
    }
    // Read so that an edit of another feature, as each frame of a drag elsewhere, composes none of this again.
    val maker = watched(session, selection) { featureOf(selection)?.let { id -> session.part.featureOrNull(id) } } ?: return
    val face = selection.faces.singleOrNull() ?: return
    // A face is not its element: the element's own actions, kind and profile are the element's, picked by the link
    // in the title (report 531). Only the element's numbers that
    // move this face stand here, under the element's name: an extrusion's far end its extent and distance (on no other
    // face: "extend and distance are relevant for the \"opposite\" face of an extrude"), any face the sizes of it its
    // element's numbers drive.
    FaceSizeRows(session, maker, face)
    // A flat round face: where its centre is and which way it faces, against the model's axes. A curved one shows
    // neither, nor its diameter: its radius stands among its sizes already (report 673).
    val measures = session.view.faceMeasures
    if (face.face.surface is Plane && remember(face) { isRound(face) }) {
        val round = roundOf(face) { measures.centroidOf(listOf(it.face)) }
        ReadOnlyRow(CENTRE, round?.let { pointText(it.centre, Units.shown) } ?: MEASURING)
        remember(face) { roundAxisOf(face) }?.let { axis ->
            ReadOnlyRow(NORMAL, axisAnglesText(axis, Units.shown))
            // Against its own sketch's axes too, where that sketch leans: the angles it was drawn to.
            session.localAxesOf(maker)?.let { local -> ReadOnlyRow(LOCAL_NORMAL, axisAnglesText(axis, local, Units.shown)) }
        }
    }
    // Any face's area and perimeter, to read: too rarely wanted to stand on the model.
    ReadOnlyRow("Area", measures.areaOf(listOf(face.face))?.let(Units.shown::area) ?: MEASURING)
    ReadOnlyRow("Perimeter", Units.shown.length(remember(face) { outlineOf(listOf(face)) }))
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
private fun FaceSizeRows(session: Session, maker: Feature, face: FaceKey) {
    val rows = watched(session, face) {
        var side = 0
        session.faceSizeFields(face).map { (own, size) ->
            if (size != null && !size.measured) {
                FaceSizeRow(size.label, size.expression, size)
            } else {
                val label = when {
                    own is Annotation.Radius -> "Radius"
                    // A curved face's other size runs along it: a cylinder's height.
                    face.face.surface !is Plane -> "Height"
                    else -> FACE_SIDES.getOrElse(side++) { "Size" }
                }
                FaceSizeRow(label, own.text, null)
            }
        }
    }
    val (driven, own) = rows.partition { it.size != null }
    val numbers = driven.distinctBy { it.label }.filterNot { it.label == DISTANCE }
    val extrusion = maker.definition as? ExtrudeFeature
    val farEnd = extrusion != null && isFarEnd(face)
    if (farEnd || numbers.isNotEmpty()) Heading(maker.name)
    numbers.forEach { row ->
        val size = checkNotNull(row.size)
        NumberField(row.label, row.text, expressionCheck(session.evaluation.parameters.inScope, size.dimension), {
            session.setDrivenSize(maker.id, size, it)
        })
    }
    if (farEnd) DeclaredFields(session, maker.id, checkNotNull(extrusion).extentValues(session))
    Heading("Face")
    FaceMaterialRow(session, face)
    own.forEach { ReadOnlyRow(it.label, it.text) }
}

private const val DISTANCE = "Distance"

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
            measures.radius?.let { ReadOnlyRow("Radius", units.length(it)) }
            measures.sweep?.takeIf { !selection.edges.single().edge.isClosed }?.let { ReadOnlyRow("Angle", units.angle(it)) }
            ReadOnlyRow("Length", units.length(measures.length))
            EdgeDetails(session, selection.edges.single())
        }
        2 -> relationOf(selection.edges[0].edge, selection.edges[1].edge)?.let { relation ->
            relation.angle?.let { ReadOnlyRow("Angle", units.angle(it)) }
            if (!relation.meets()) ReadOnlyRow("Distance", units.length(relation.distance))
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
        1 -> selection.vertices.single().vertex.position.let { at ->
            ReadOnlyRow("X", units.length(at.x))
            ReadOnlyRow("Y", units.length(at.y))
            ReadOnlyRow("Z", units.length(at.z))
            VertexDetails(session, selection.vertices.single())
        }
        else -> {
            val points = selection.vertices.map { it.vertex.position }
            if (points.size == 2) ReadOnlyRow("Distance", units.length(points[0].distanceTo(points[1])))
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
private const val CENTROID = "Centroid"
private const val MIDPOINT = "Midpoint"
private const val TOTAL_LENGTH = "Total length"
private const val CENTRE = "Centre"

// What a reading shows while it is still being measured.
private const val MEASURING = "…"
private const val LOCAL_NORMAL = "Normal to its sketch"
private const val NORMAL = "Normal"
private const val PLANE_NORMAL = "Plane normal"

/** Picks of several kinds: for two, the angle between them where they have one, and the distance between them where it is one. */
@Composable
private fun MixedInspector(selection: Selection.Mixed) {
    val picks = selection.each().takeIf { it.size == 2 } ?: return
    val measured = between(picks[0], picks[1], Units.shown)
    if (measured.isNotEmpty()) Heading("Measures")
    measured.forEach { ReadOnlyRow(if (it is Annotation.Angle) "Angle" else "Distance", it.text) }
}

/** A value to read, not to edit, on the inspector's grid. */
@Composable
internal fun ReadOnlyRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag(READING), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Marks each value the inspector shows to read, which comes under every control (docs/ux-standards.md §13). */
const val READING = "reading"

// A face's own sizes, in the order its main sizes come.
private val FACE_SIDES = listOf("Width", "Height")

/** Marks the link from a picked face to what made it. */
const val MADE_BY = "made-by"

private val CODE_HEIGHT = 220.dp

// Sweeps a pair of stops from one to the other and back, the parts moving with it.
private const val SWEEP = "Sweep between stops"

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
            NumberField("Spacing", way.spacing, lengths, { set(way.copy(spacing = it)) })
        }
        is PatternWay.Round -> {
            PatternCountField(way.count) { set(way.copy(count = it)) }
            NumberField("Angle", way.angle, expressionCheck(emptyMap(), Dimension.ANGLE), { set(way.copy(angle = it)) })
        }
        is PatternWay.Mirror -> {
            ReadOnlyRow("Across", acrossName(way.normal))
            NumberField("At", way.at, lengths, { set(way.copy(at = it)) })
        }
    }
    // Its plane or line taken from a click on the model, as a pattern or a mirror of a part's volumes takes its own.
    val picking = session.view.pickingForParts == pattern.name
    TextButton(onClick = { session.view.pickingForParts = if (picking) null else pattern.name }) {
        Text(
            when {
                picking -> "Picking"
                pattern.way is PatternWay.Mirror -> "Pick a flat face to mirror in"
                else -> "Pick a face or an edge to repeat along or round"
            },
        )
    }
    InspectorButtons {
        DeleteButton("Dissolve ${pattern.name}; its copies stay as instances") {
            session.changeDocument(session.document.dissolvingPattern(pattern.name))
        }
    }
}

/** How many places a pattern has, set to a whole number from 1 to [MAX_PATTERN]. */
@Composable
private fun PatternCountField(count: Int, set: (Int) -> Unit) {
    NumberField("Count", count.toString(), expressionCheck(emptyMap(), Dimension.NONE), { written ->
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
const val REFLECTED_TIP = "A mirror image: made as its elements make it, then reflected in its own YZ plane"

// How near a mirror's normal lies to an axis to be named by it.
private const val SQUARE_TO_AXIS = 1e-9
