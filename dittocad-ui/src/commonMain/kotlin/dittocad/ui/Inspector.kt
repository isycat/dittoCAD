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
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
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
    // Imported from another document, which alone changes it: its title opens that document (report 516).
    shown.from?.let { from ->
        val openFile = LocalOpenFile.current
        HoverTooltip(tooltip = { Tip(IMPORTED_TIP) }) {
            TextButton(onClick = { openFile(from.file) }, modifier = Modifier.testTag(IMPORTED_FROM)) { Text("Imported from ${from.name}") }
        }
    }
    if (source != null) MakeIndependentAction(session, session.document.whyNotUnlinkable(part))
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
    if (source != null) MakeIndependentAction(session, session.document.whyNotUnlinkableAssembly(assembly))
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
    when (val definition = feature.definition) {
        is ExtrudeFeature -> ExtrudeEditor(session, feature.id, definition, face)
        is CodeFeature -> CodeEditor(session, feature.id, definition)
        is SketchFeature -> SketchEditor(session, feature.id, definition.sketch)
        is FaceMoveFeature -> FaceMoveEditor(session, feature.id, definition)
        is BlendFeature -> BlendEditor(session, feature.id, definition)
        is RevolveFeature -> RevolveEditor(session, feature.id, definition)
        is SweepFeature -> SweepEditor(session, feature.id, definition)
        is PatternFeature -> PatternEditor(session, feature.id, definition)
        is MirrorFeature -> MirrorEditor(session, feature.id, definition)
        is PlaneCutFeature -> PlaneCutEditor(session, feature.id, definition)
        is ShellFeature -> ShellEditor(session, feature.id, definition)
        is DraftFeature -> DraftEditor(session, feature.id, definition)
        is ConstructionFeature -> ConstructionEditor(session, feature.id, definition)
        is ImportedFeature -> if (definition.fromFile) {
            ImportedEditor(session, feature.id, definition)
        } else {
            SphereEditor(session, feature.id, definition)
        }
        is FaceDeleteFeature -> FaceDeleteEditor(session, definition)
        // Only read from an older file, and made a link as it opens: nothing to edit.
        is FaceConstraintFeature -> Unit
    }
    // Why it failed under the values that make it, so the one typed first stays at the top; its edit, suppress and
    // delete are the buttons above already.
    watched(session, id) {
        session.evaluation.outcomes[id] as? FeatureOutcome.Failed
    }?.let { FailureCard(session.failureOf(it.problem), inline = true, actions = false) }
    // A face's rotation is an attribute of what it belongs to: edited where that is, never apart.
    FaceRotations(session, feature, face?.let { FaceReference(it.face.name.value) })
    if (face == null) StandingFields(session, Selection.Feature(feature.id))
    // What a feature leaves in pieces that do not touch goes on as one volume, or as one per piece.
    if (face == null && feature.definition !is SketchFeature && feature.definition !is ConstructionFeature) {
        // A sweep of separate regions comes apart as a sweep each in a composed element, never as pieces within it (316).
        Choice("Pieces", PIECES, feature.apart, { if (it) "Separate" else "Together" }) { apart ->
            if (apart && session.regionGroupsOf(id) != null) session.splitByRegions(id) else session.setApart(id, apart)
        }
    }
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

/** Whether a feature's pieces stay together or go on apart. */
private val PIECES = listOf(false, true)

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
    val shown = given ?: session.painting.partColour.let { Colour(it.red, it.green, it.blue) }
    MaterialRow(
        MATERIAL,
        material,
        Material(shown),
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
        ?: session.scene.body(face.body)?.color?.let { Material(Colour(it.red, it.green, it.blue)) }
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

/** What a feature makes, each drawn as its icon: the elements panel's for adding and cutting, and their kin. */
private enum class Makes(val label: String, val icon: ImageVector) {
    NEW_BODY("New volume", Icons.Outlined.ViewInAr),
    ADD("Add", Icons.Outlined.AddCircleOutline),
    CUT("Cut", Icons.Outlined.RemoveCircleOutline),
    INTERSECT("Intersect", Icons.Outlined.JoinInner),
}

private enum class Outline(val label: String) { RECTANGLE("Rectangle"), CIRCLE("Circle") }

/** How far an extrusion runs: as far as its distance, or without end. */
private enum class Runs(val label: String) { DISTANCE("Distance"), THROUGH_ALL("Infinite"), UP_TO("Up to") }

/** Which way a line runs from its point: both ways, or as a ray along its axis or against it. */
private fun runsLabel(direction: Direction): String = when (direction) {
    Direction.ALONG -> "Along"
    Direction.AGAINST -> "Against"
    Direction.BOTH -> "Both ways"
}

private fun directionLabel(direction: Direction): String = when (direction) {
    Direction.ALONG -> "Along"
    Direction.AGAINST -> "Against"
    Direction.BOTH -> "Both ways"
}

@Composable
private fun ExtrudeEditor(session: Session, feature: FeatureId, definition: ExtrudeFeature, face: FaceKey?) {
    val values = session.evaluation.parameters.inScope
    val length = expressionCheck(values, Dimension.LENGTH)
    fun set(changed: ExtrudeFeature) = session.update(feature) { it.copy(definition = changed) }
    Heading("Extrusion")
    OperationChoice(session, feature, definition.operation)
    when (val profile = definition.profile) {
        is ProfileDefinition.Rectangle -> {
            Choice("Profile", Outline.entries, Outline.RECTANGLE, Outline::label) {
                set(definition.copy(profile = ProfileDefinition.Circle("(${profile.width}) / 2")))
            }
            NumberField("Width", profile.width, length, { set(definition.copy(profile = profile.copy(width = it))) })
            NumberField("Height", profile.height, length, { set(definition.copy(profile = profile.copy(height = it))) })
        }
        is ProfileDefinition.Circle -> {
            Choice("Profile", Outline.entries, Outline.CIRCLE, Outline::label) {
                set(definition.copy(profile = ProfileDefinition.Rectangle("2 * (${profile.radius})", "2 * (${profile.radius})")))
            }
            NumberField("Radius", profile.radius, length, { set(definition.copy(profile = profile.copy(radius = it))) })
        }
        is ProfileDefinition.Sketched -> SketchRow("Profile", session, profile.sketch)
        is ProfileDefinition.Face -> {
            Caption("Sweeps ${session.describe(profile.link)}, following it", Modifier.padding(vertical = 4.dp))
            // Unlinked, it keeps the outline it sweeps now: none while its face is gone.
            TextButton(onClick = { session.unlink(feature) }, enabled = session.canUnlink(feature)) { Text("Unlink") }
        }
        is ProfileDefinition.Frozen -> Caption("Sweeps the outline it kept when unlinked", Modifier.padding(vertical = 4.dp))
    }
    // How far it runs bears on its far end alone; where it is placed, on none of its faces.
    if (face == null || isFarEnd(face)) ExtentRows(session, feature, definition)
    // Only a rectangle or a circle is placed by a plane and an origin: a sketch's regions and a face's outline lie where
    // they are drawn.
    val placed = definition.profile is ProfileDefinition.Rectangle || definition.profile is ProfileDefinition.Circle
    if (face == null && placed) {
        Choice("Plane", SketchPlane.entries, definition.plane, SketchPlane::name) { set(definition.copy(plane = it)) }
        // One that makes a volume stands by its Location, as everything does; one that makes none, as a cut, by where
        // its profile is drawn, which is its location (owner, 2026-11-18).
        if (!makesVolume(session, feature)) {
            XyzField(LOCATION_ROW, definition.origin, length) { index, written ->
                set(definition.copy(origin = definition.origin.mapIndexed { at, old -> if (at == index) written else old }))
            }
        }
    }
    Targets(session, feature, definition.operation.targets)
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

/** Whether [face] is the far end of the extrusion that made it: the face its distance moves. */
private fun isFarEnd(face: FaceKey): Boolean = baseOf(face.face.name).value.endsWith(".${ExtrusionRoles.TOP}")

/** How far an extrusion runs: its extent, and the distance, plane, direction or face it runs to. */
@Composable
private fun ExtentRows(session: Session, feature: FeatureId, definition: ExtrudeFeature) {
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    fun set(changed: ExtrudeFeature) = session.update(feature) { it.copy(definition = changed) }
    val planes = session.constructionPlanes()
    val picking = session.view.pickingFace == feature
    val runs = if (picking) {
        Runs.UP_TO
    } else {
        when (definition.extent) {
            Extent.Distance -> Runs.DISTANCE
            is Extent.ThroughAll -> Runs.THROUGH_ALL
            is Extent.UpTo, is Extent.UpToFace, is Extent.UpToFixed -> Runs.UP_TO
        }
    }
    Choice("Extent", Runs.entries, runs, Runs::label) { chosen ->
        // Up to: the first construction plane where the part has one, else the face picked next in the view.
        if (chosen == Runs.UP_TO && planes.isEmpty()) {
            session.view.pickingFace = feature
            return@Choice
        }
        session.view.pickingFace = null
        val extent = when (chosen) {
            Runs.DISTANCE -> Extent.Distance
            Runs.THROUGH_ALL -> Extent.ThroughAll()
            Runs.UP_TO -> Extent.UpTo(planes.first().id)
        }
        // A volume without end can only take away: one that would add becomes a cut.
        val adds = definition.operation == Operation.NewBody || definition.operation is Operation.Add
        val operation = if (chosen == Runs.THROUGH_ALL &&
            adds
        ) {
            Operation.Cut(definition.operation.targets ?: TargetScope())
        } else {
            definition.operation
        }
        set(definition.copy(extent = extent, operation = operation))
    }
    when (val extent = definition.extent) {
        Extent.Distance -> NumberField("Distance", definition.distance, length, { set(definition.copy(distance = it)) })
        is Extent.ThroughAll -> Choice("Direction", Direction.entries, extent.direction, ::directionLabel) {
            set(definition.copy(extent = Extent.ThroughAll(it)))
        }
        is Extent.UpTo -> {
            val named = { id: FeatureId -> planes.firstOrNull { it.id == id }?.name ?: "$id" }
            Choice("Up to plane", planes.map { it.id }, extent.plane, named) { set(definition.copy(extent = Extent.UpTo(it))) }
        }
        is Extent.UpToFace -> Caption("Up to the plane of ${session.describe(extent.link)}", Modifier.padding(vertical = 4.dp))
        is Extent.UpToFixed -> Caption("Up to a plane fixed where it was", Modifier.padding(vertical = 4.dp))
    }
    if (runs == Runs.UP_TO) {
        TextButton(onClick = { session.view.pickingFace = if (picking) null else feature }) {
            Text(if (picking) "Picking a face" else "Pick a face")
        }
    }
}

/** A construction plane, line or point: which way it lies, and a point it passes through, or where it is. */
@Composable
private fun ConstructionEditor(session: Session, feature: FeatureId, definition: ConstructionFeature) {
    val datum = definition.datum
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    fun set(changed: Datum) = session.update(feature) { it.copy(definition = definition.copy(datum = changed)) }
    when (datum) {
        is Datum.Plane -> {
            Heading("Construction plane")
            Choice("Parallel to", SketchPlane.entries, datum.plane, SketchPlane::name) { set(datum.copy(plane = it)) }
        }
        is Datum.Line -> {
            Heading("Construction line")
            Caption(if (datum.runs == Direction.BOTH) "Without end both ways" else "From its point, without end one way: a ray")
            Choice("Along", Axis.entries, datum.axis, Axis::name) { set(datum.copy(axis = it)) }
            Choice("Runs", Direction.entries, datum.runs, ::runsLabel) { set(datum.copy(runs = it)) }
        }
        is Datum.Point -> Heading("Construction point")
        is Datum.Between -> {
            Heading("Construction point")
            val ends = datum.ends.map { Names.onLink(session.part, it.faces.first()) }
            Caption(
                if (ends.size == 1 && datum.along != null) {
                    "Part way along the edge of ${ends.single()}, following it"
                } else if (ends.size == 1) {
                    "At the middle of the edge of ${ends.single()}, following it"
                } else {
                    "Midway between corners of ${ends.joinToString(" and ")}, following them"
                },
            )
        }
        is Datum.Centroid -> {
            Heading("Construction point")
            val faces = datum.faces.map { Names.onLink(session.part, it) }.distinct()
            Caption("At the centroid of faces of ${faces.joinToString(" and ")}, following them")
        }
        is Datum.Through -> {
            Heading(throughHeading(datum))
            val places = datum.places.map { Names.onLink(session.part, it.faces.first()) }.distinct()
            Caption("Through ${if (datum.planar) "three" else "two"} places on ${places.joinToString(" and ")}, following them")
            if (!datum.planar) Choice("Runs", Direction.entries, datum.runs, ::runsLabel) { set(datum.copy(runs = it)) }
        }
        is Datum.OnAxis -> {
            Heading(if (datum.runs == Direction.BOTH) "Construction line" else "Construction ray")
            Caption("Along the axis of ${Names.onLink(session.part, datum.link)}, following it")
            Choice("Runs", Direction.entries, datum.runs, ::runsLabel) { set(datum.copy(runs = it)) }
        }
        is Datum.FixedLine -> {
            Heading(if (datum.runs == Direction.BOTH) "Construction line" else "Construction ray")
            Caption(
                if (datum.from !=
                    null
                ) {
                    "Fixed where the axis it was linked to lay"
                } else {
                    "Fixed along its direction where it was placed"
                },
            )
        }
        is Datum.OnFace -> {
            Heading("Construction plane")
            Caption("On the face ${Names.onLink(session.part, datum.link)}, out from it by its distance, following it")
        }
        is Datum.Fixed -> {
            Heading("Construction plane")
            Caption("Fixed where a face or plane lay, out from it by its distance")
        }
        is Datum.AtAngle -> {
            Heading(if (datum.line) "Construction line" else "Construction plane")
            Caption(
                if (datum.line) {
                    "Square to a line fixed where it lay, at an angle about it from ${datum.reference}"
                } else {
                    "At an angle about a line fixed where it lay, from ${datum.reference}"
                },
            )
        }
        is Datum.ThroughPoints -> {
            Heading("Construction plane")
            Caption("A plane without bounds through three points")
            datum.points.forEachIndexed { index, point ->
                XyzField("Point ${index + 1}", point, length) { axis, written ->
                    val moved = point.mapIndexed { at, old -> if (at == axis) written else old }
                    set(datum.copy(points = datum.points.mapIndexed { at, old -> if (at == index) moved else old }))
                }
            }
        }
    }
    // The number it is made around: an angle about a line, an offset out from a face or a plane, a portion along an edge.
    datum.leading()?.let { (field, value) ->
        val dimension = when (field) {
            SizeField.ANGLE -> Dimension.ANGLE
            SizeField.PORTION -> Dimension.NONE
            else -> Dimension.LENGTH
        }
        NumberField(
            field.label,
            value,
            expressionCheck(session.evaluation.parameters.inScope, dimension),
            onCommit = { set(datum.withLeading(field, it)) },
        )
    }
    // A plane through three points is placed by its points, above; a line on an axis by the axis; a plane on a face or
    // fixed where one lay by its offset; the others by a point they pass through.
    val placedByPoint = datum is Datum.Plane || datum is Datum.Line || datum is Datum.Point
    if (placedByPoint) {
        XyzField("Through", datum.origin, length) { index, written ->
            val origin = datum.origin.mapIndexed { at, old -> if (at == index) written else old }
            set(
                when (datum) {
                    is Datum.Plane -> datum.copy(origin = origin)
                    is Datum.Line -> datum.copy(origin = origin)
                    is Datum.Point -> datum.copy(origin = origin)
                    is Datum.ThroughPoints, is Datum.OnFace, is Datum.Fixed, is Datum.OnAxis, is Datum.FixedLine, is Datum.Between,
                    is Datum.Centroid, is Datum.Through, is Datum.AtAngle,
                    -> datum
                },
            )
        }
    }
    if (datum.isPlane) CuttingEditor(session, feature, definition)
}

/**
 * Whether a plane cuts: a plain plane, or a cutting plane that splits the volumes it crosses, with which pieces it keeps,
 * whether pieces that come apart are volumes of their own, and the volumes it splits.
 */
@Composable
private fun CuttingEditor(session: Session, feature: FeatureId, definition: ConstructionFeature) {
    val cutting = definition.cutting
    fun set(changed: Cutting?) = session.update(feature) { it.copy(definition = definition.copy(cutting = changed)) }
    Choice("Kind", listOf(false, true), cutting != null, { if (it) "Cutting" else "Plain" }) { set(if (it) Cutting() else null) }
    if (cutting == null) return
    Choice("Keep", Keep.entries, cutting.keep, ::keepLabel) { set(cutting.copy(keep = it)) }
    Choice("Pieces", listOf(true, false), cutting.separate, { if (it) "Separate" else "Together" }) { set(cutting.copy(separate = it)) }
    Targets(session, feature, cutting.targets)
}

/** What a cutting plane keeping [keep] keeps, as its choice says it. */
internal fun keepLabel(keep: Keep): String = when (keep) {
    Keep.BEHIND -> "Behind"
    Keep.BOTH -> "Both"
    Keep.IN_FRONT -> "In front"
}

/** A shell: how thick its walls are, and how many faces it opens. */
@Composable
private fun ShellEditor(session: Session, feature: FeatureId, definition: ShellFeature) {
    NumberField("Thickness", definition.thickness, expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH), { written ->
        session.writeSize(definition.thickness, written) { thickness ->
            session.update(feature) { it.copy(definition = definition.copy(thickness = thickness)) }
        }
    })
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

/** A draft: its angle, the neutral plane it turns faces about, which way the pull runs, and how many faces it tilts. */
@Composable
private fun DraftEditor(session: Session, feature: FeatureId, definition: DraftFeature) {
    val scope = session.evaluation.parameters.inScope
    val set = { changed: DraftFeature -> session.update(feature) { it.copy(definition = changed) } }
    NumberField("Angle", definition.angle, expressionCheck(scope, Dimension.ANGLE), { written ->
        session.writeSize(definition.angle, written) { set(definition.copy(angle = it)) }
    })
    Choice("Neutral plane", SketchPlane.entries, definition.plane, SketchPlane::name) { set(definition.copy(plane = it)) }
    XyzField("Through", definition.origin, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
        set(definition.copy(origin = definition.origin.mapIndexed { at, old -> if (at == index) written else old }))
    }
    Choice("Pull", listOf(false, true), definition.flipped, { if (it) "Against the normal" else "Along the normal" }) {
        set(definition.copy(flipped = it))
    }
}

/**
 * The rotations of faces [holder] holds, attributes of what it makes or of the extension or cut it is: for each, the
 * face, the axis it rotates about, an edge or round face's axis it was picked about, X, Y or Z through a point, or a
 * construction line of the part, and how far.
 */
@Composable
private fun FaceRotations(session: Session, holder: Feature, only: FaceReference?) {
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
    Choice("About", axes, rotation.about, { turnAxisName(session, it) }) { set(rotation.copy(about = it)) }
    // Any axis input takes a round face's axis (docs/ux-standards.md §1, report 521).
    val picking = session.view.pickingFace == holder
    TextButton(onClick = { session.view.pickingFace = if (picking) null else holder }) {
        Text(if (picking) "Picking a round face" else "Pick a round face")
    }
    (rotation.about as? RotationAxis.Principal)?.let { through ->
        XyzField("Through", through.origin, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
            set(rotation.copy(about = through.copy(origin = through.origin.mapIndexed { at, old -> if (at == index) written else old })))
        }
    }
    NumberField("Angle", rotation.angle, expressionCheck(scope, Dimension.ANGLE), { set(rotation.copy(angle = it)) })
}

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

/** A revolve: what it makes, the axis it turns about, and how far it turns. */
@Composable
private fun RevolveEditor(session: Session, feature: FeatureId, definition: RevolveFeature) {
    OperationChoice(session, feature, definition.operation)
    val axes = listOf(RevolveAxis.OfSketch(SketchDirection.X), RevolveAxis.OfSketch(SketchDirection.Y)) +
        listOfNotNull(definition.axis as? RevolveAxis.Line, definition.axis as? RevolveAxis.About)
    Choice("Axis", axes, definition.axis, ::axisName) { chosen ->
        session.update(feature) { it.copy(definition = definition.copy(axis = chosen)) }
    }
    // Any axis input takes a round face's axis (docs/ux-standards.md §1).
    val picking = session.view.pickingFace == feature
    TextButton(onClick = { session.view.pickingFace = if (picking) null else feature }) {
        Text(if (picking) "Picking a round face" else "Pick a round face")
    }
    NumberField("Angle", definition.angle, expressionCheck(session.evaluation.parameters.inScope, Dimension.ANGLE), { written ->
        session.update(feature) { it.copy(definition = definition.copy(angle = written)) }
    })
    Targets(session, feature, definition.operation.targets)
}

/**
 * A sweep: what it makes, the sketch it carries, the one whose curves it runs along and how far, and the volumes it
 * acts on.
 */
@Composable
private fun SweepEditor(session: Session, feature: FeatureId, definition: SweepFeature) {
    OperationChoice(session, feature, definition.operation)
    val profile = (definition.profile as? ProfileDefinition.Sketched)?.sketch
    profile?.let { SketchRow("Profile", session, it) }
    // Any other sketch with curves to run along; its curves that bound, joined end to end, are the path.
    val paths = session.part.features.filter { it.id != profile }.mapNotNull { session.pathIn(it.id) }
    Choice("Path", paths.map { it.sketch }, definition.path.sketch, session::nameOf) { chosen ->
        paths.firstOrNull {
            it.sketch == chosen
        }?.let { path -> session.update(feature) { it.copy(definition = definition.copy(path = path)) } }
    }
    PickPathButton(session, feature)
    // How far along its path it runs: 1 the whole way, 0.5 half; opened to type as it is made.
    val check = expressionCheck(session.evaluation.parameters.inScope, Dimension.NONE)
    NumberField(SizeField.PORTION.label, definition.portion, check, { written ->
        session.writeSize(definition.portion, written) { portion ->
            session.update(feature) { it.copy(definition = definition.copy(portion = portion)) }
        }
    })
    Targets(session, feature, definition.operation.targets)
}

/**
 * What a circular pattern repeats round: X, Y or Z through a point, a construction line, or the axis of a round face
 * picked next in the view, which it follows (docs/ux-standards.md §1).
 */
@Composable
private fun AroundChoice(session: Session, feature: FeatureId, placement: Placement.Around, set: (Placement) -> Unit) {
    val lines = session.part.features.filter { session.evaluation.datums[it.id] is DatumGeometry.Line }.map { it.id.value }
    val picking = session.view.pickingFace == feature
    val chosen = when (val about = placement.about) {
        null -> placement.axis.name
        is RotationAxis.Construction -> about.feature.value
        else -> ROUND_AXIS
    }
    val options = Axis.entries.map { it.name } + lines + listOfNotNull(ROUND_AXIS.takeIf { chosen == ROUND_AXIS })
    val named = { option: String -> if (option in lines) session.nameOf(FeatureId(option)) else option }
    Choice("Around", options, chosen, named) { option ->
        val axis = Axis.entries.firstOrNull { it.name == option }
        when {
            axis != null -> set(placement.copy(axis = axis, about = null))
            option in lines -> set(placement.copy(about = RotationAxis.Construction(FeatureId(option))))
        }
    }
    TextButton(onClick = { session.view.pickingFace = if (picking) null else feature }) {
        Text(if (picking) "Picking a round face" else "Pick a round face")
    }
}

/** What a pattern's choice of axis calls a round face's axis. */
private const val ROUND_AXIS = "Round face's axis"

// Said of a joint the others already hold.
internal const val REDUNDANT = "Already fixed by the other joints: it changes nothing"

/** A pattern: what its copies make, how many there are with the source, and how each is placed on from the last. */
@Composable
private fun PatternEditor(session: Session, feature: FeatureId, definition: PatternFeature) {
    val inScope = session.evaluation.parameters.inScope
    val length = expressionCheck(inScope, Dimension.LENGTH)
    val set = { placement: Placement -> session.update(feature) { it.copy(definition = definition.copy(placement = placement)) } }
    OperationChoice(session, feature, definition.operation)
    NumberField("Count", definition.count, expressionCheck(inScope, Dimension.NONE), { written ->
        session.update(feature) { it.copy(definition = definition.copy(count = written)) }
    })
    val sketches = session.part.features.filter { it.definition is SketchFeature }
    val spreads = listOf(Spread.ALONG, Spread.AROUND) + if (sketches.isEmpty()) emptyList() else listOf(Spread.PATH)
    Choice("Placed", spreads, spreadOf(definition.placement), Spread::label) { chosen ->
        set(
            when (chosen) {
                Spread.ALONG -> Placement.Along()
                Spread.AROUND -> Placement.Around()
                Spread.PATH -> session.pathAlong(sketches.first().id)
            },
        )
    }
    when (val placement = definition.placement) {
        is Placement.Along -> {
            // Along a line on the model, said so; an axis chosen lets the line go.
            placement.along?.let { Caption("Along ${turnAxisName(session, it)}, following it", Modifier.padding(vertical = 4.dp)) }
            Choice("Along", Axis.entries, placement.axis, Axis::name) { set(placement.copy(axis = it, along = null)) }
            NumberField("Spacing", placement.spacing, length, { set(placement.copy(spacing = it)) })
        }
        is Placement.Around -> {
            AroundChoice(session, feature, placement, set)
            if (placement.about == null) {
                XyzField("Through", placement.origin, length) { index, written ->
                    set(placement.copy(origin = placement.origin.mapIndexed { at, old -> if (at == index) written else old }))
                }
            }
            NumberField("Angle", placement.angle, expressionCheck(inScope, Dimension.ANGLE), { set(placement.copy(angle = it)) })
        }
        is Placement.Path -> {
            val named = { id: FeatureId -> sketches.firstOrNull { it.id == id }?.name ?: "$id" }
            Choice("Sketch", sketches.map { it.id }, placement.sketch, named) { chosen ->
                set(
                    session.pathAlong(
                        chosen,
                    ).copy(distance = placement.distance, reversed = placement.reversed, follows = placement.follows),
                )
            }
            PickPathButton(session, feature)
            Choice("Over", listOf(false, true), placement.distance != null, { if (it) "Distance" else "Whole path" }) { chosen ->
                set(placement.copy(distance = if (chosen) PATH_DISTANCE else null))
            }
            placement.distance?.let { distance -> NumberField("Distance", distance, length, { set(placement.copy(distance = it)) }) }
            Choice("From", listOf(false, true), placement.reversed, { if (it) "End" else "Start" }) { set(placement.copy(reversed = it)) }
            Choice("Turns", listOf(false, true), placement.follows, { if (it) "With path" else "No" }) { set(placement.copy(follows = it)) }
        }
    }
    // A second direction makes the row a grid: a rectangular pattern, or rows of any other.
    val across = definition.across
    val setAcross = { next: Across? -> session.update(feature) { it.copy(definition = definition.copy(across = next)) } }
    Choice("Rows", listOf(false, true), across != null, { if (it) "Several (grid)" else "One" }) { chosen ->
        setAcross(if (chosen) session.rowsAcross(definition) else null)
    }
    across?.let { rows ->
        Choice("Rows along", Axis.entries, rows.axis, Axis::name) { setAcross(rows.copy(axis = it)) }
        NumberField("Row count", rows.count, expressionCheck(inScope, Dimension.NONE), { setAcross(rows.copy(count = it)) })
        NumberField("Row spacing", rows.spacing, length, { setAcross(rows.copy(spacing = it)) })
    }
    Targets(session, feature, definition.operation.targets)
}

/**
 * The second direction [pattern]'s rows go first: square to a row along X or Z, Y; to one along Y, X; the rows half as
 * far again apart as what it repeats is wide that way, so they stand apart as its copies do.
 */
internal fun Session.rowsAcross(pattern: PatternFeature): Across {
    val axis = if ((pattern.placement as? Placement.Along)?.axis == Axis.Y) Axis.X else Axis.Y
    val bounds = volumesOf(Repeated(pattern.source, pattern.body)).map { it.bounds }.reduceOrNull(Aabb::union)
    return bounds?.let { Across(axis = axis, spacing = "${spacingOf(it, axis)} mm") } ?: Across(axis = axis)
}

/** Picks [feature]'s path in the view, any sketch's curves, or stops picking it. */
@Composable
private fun PickPathButton(session: Session, feature: FeatureId) {
    val picking = session.view.pickingCurves?.feature == feature
    TextButton(onClick = { session.view.pickingCurves = if (picking) null else CurvePicking(feature) }) {
        Text(if (picking) "Picking the path" else "Pick the path")
    }
}

/** A mirror: what its image makes, and the plane it reflects in, a principal plane's origin edited here. */
@Composable
private fun MirrorEditor(session: Session, feature: FeatureId, definition: MirrorFeature) {
    val set = { plane: PlaneReference -> session.update(feature) { it.copy(definition = definition.copy(plane = plane)) } }
    OperationChoice(session, feature, definition.operation)
    PlaneChoice(session, feature, definition.plane, set)
    Targets(session, feature, definition.operation.targets)
}

/** What a pattern or a mirror repeats, as the elements panel names it: the body picked, or the feature. */
private fun Session.repeatedName(source: FeatureId, body: BodyId?): String =
    body?.let { bodyName(this, it.value) } ?: part.featureOrNull(source)?.name ?: source.value

/** How a pattern places its copies, as its inspector offers it. */
private enum class Spread(val label: String) { ALONG("Along"), AROUND("Around"), PATH("Path") }

private fun spreadOf(placement: Placement): Spread = when (placement) {
    is Placement.Along -> Spread.ALONG
    is Placement.Around -> Spread.AROUND
    is Placement.Path -> Spread.PATH
}

/** Along the path sketch [sketch] draws: its lines and arcs meeting end to end, or its circle where it draws only circles. */
private fun Session.pathAlong(sketch: FeatureId): Placement.Path {
    val curves = (part.feature(sketch).definition as SketchFeature).sketch.curves
    return Placement.Path(sketch, curves.filterNot { it is SketchCurve.Circle }.ifEmpty { curves.take(1) }.map { it.id })
}

/** How far along its path a pattern set to spread over less than the whole of it starts at. */
private const val PATH_DISTANCE = "10 mm"

/** A cut with a plane: the construction plane it cuts with, the side it keeps, and its targets. */
@Composable
private fun PlaneCutEditor(session: Session, feature: FeatureId, definition: PlaneCutFeature) {
    val set = { next: PlaneCutFeature -> session.update(feature) { it.copy(definition = next) } }
    PlaneChoice(session, feature, definition.plane) { set(definition.copy(plane = it)) }
    Choice("Keeps", listOf(false, true), definition.flipped, { if (it) "In front" else "Behind" }) { set(definition.copy(flipped = it)) }
    Targets(session, feature, definition.operation.targets)
}

/**
 * The plane [feature] reads, [current], chosen and set by [set]: a plane parallel to the model's through a point, a
 * construction plane, or a flat face picked next in the view.
 */
@Composable
private fun PlaneChoice(session: Session, feature: FeatureId, current: PlaneReference, set: (PlaneReference) -> Unit) {
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    val planes = session.constructionPlanes()
    val picking = session.view.pickingFace == feature
    val chosen = if (picking) {
        PlaneOption.Face
    } else {
        when (val plane = current) {
            is PlaneReference.Principal -> PlaneOption.Principal
            is PlaneReference.Construction -> PlaneOption.Construction(plane.feature)
            is PlaneReference.Face -> PlaneOption.Face
            // A plane fixed when its link was cut shows what it was read from.
            is PlaneReference.Fixed -> when (val from = plane.plane.from) {
                is Link.Plane -> PlaneOption.Construction(from.plane)
                is Link.Face -> PlaneOption.Face
                is Link.Sketch, null -> PlaneOption.Principal
            }
        }
    }
    val options = listOf(PlaneOption.Principal) + planes.map { PlaneOption.Construction(it.id) } + PlaneOption.Face
    val named = { option: PlaneOption ->
        when (option) {
            PlaneOption.Principal -> "Plane"
            PlaneOption.Face -> "Face"
            is PlaneOption.Construction -> planes.firstOrNull { it.id == option.plane }?.name ?: "a plane no longer there"
        }
    }
    Choice("In", options, chosen, named) { option ->
        session.view.pickingFace = null
        when (option) {
            PlaneOption.Principal -> if (current !is PlaneReference.Principal) set(PlaneReference.Principal())
            is PlaneOption.Construction -> set(PlaneReference.Construction(option.plane))
            // The face picked next in the view.
            PlaneOption.Face -> if (current !is PlaneReference.Face) session.view.pickingFace = feature
        }
    }
    when (val plane = current) {
        is PlaneReference.Principal -> {
            Choice("Parallel to", SketchPlane.entries, plane.plane, SketchPlane::name) { set(plane.copy(plane = it)) }
            XyzField("Through", plane.origin, length) { index, written ->
                set(plane.copy(origin = plane.origin.mapIndexed { at, old -> if (at == index) written else old }))
            }
        }
        is PlaneReference.Construction -> Unit
        is PlaneReference.Face -> Caption("In the plane of ${session.describe(plane.link)}", Modifier.padding(vertical = 4.dp))
        is PlaneReference.Fixed -> Caption("In a plane fixed where it was", Modifier.padding(vertical = 4.dp))
    }
    if (chosen == PlaneOption.Face) {
        TextButton(onClick = { session.view.pickingFace = if (picking) null else feature }) {
            Text(if (picking) "Picking a face" else "Pick a face")
        }
    }
}

/** A plane as the inspector offers it: one parallel to the model's, a construction plane, or a face. */
private sealed interface PlaneOption {
    data object Principal : PlaneOption

    data class Construction(val plane: FeatureId) : PlaneOption

    data object Face : PlaneOption
}

/** The part's construction planes of every kind. */
private fun Session.constructionPlanes() = part.features.filter { feature ->
    (feature.definition as? ConstructionFeature)?.datum?.isPlane == true
}

/** What a revolve's axis is called in its choice: the sketch's x or y, or the line picked for it. */
private fun axisName(axis: RevolveAxis): String = when (axis) {
    is RevolveAxis.OfSketch -> axis.direction.name
    is RevolveAxis.Line -> "Line"
    is RevolveAxis.Fixed -> "Fixed"
    is RevolveAxis.About -> ROUND_AXIS
}

/**
 * A blend: rounded or flat, its size, a fillet's radius or a chamfer's distance along each face, and whether it takes
 * in the edges its edges run on into smoothly.
 */
@Composable
private fun BlendEditor(session: Session, feature: FeatureId, definition: BlendFeature) {
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    Choice("Shape", BlendShape.entries, definition.shape, { it.word.replaceFirstChar(Char::uppercase) }) { chosen ->
        session.update(feature) { it.copy(definition = definition.copy(shape = chosen)) }
    }
    NumberField(if (definition.shape == BlendShape.FILLET) "Radius" else "Distance", definition.size, length, { written ->
        session.writeSize(definition.size, written) { size ->
            session.update(feature) { it.copy(definition = definition.copy(size = size)) }
        }
    })
    // Edges are blended as picked, a double click on an edge picking its chain (report 501); the edges they run on into
    // smoothly can be included here at any time, as a fillet that fails on one edge alone may need (report 637).
    Choice("Tangent edges", listOf(true, false), definition.chain, { if (it) "Included" else "Left out" }) { chosen ->
        session.update(feature) { it.copy(definition = definition.copy(chain = chosen)) }
    }
}

/** What [feature] makes with its volume, an extrusion's or a script's, the choice keeping the targets it had. */
@Composable
private fun OperationChoice(session: Session, feature: FeatureId, operation: Operation) {
    val makes = when (operation) {
        Operation.NewBody -> Makes.NEW_BODY
        is Operation.Cut -> Makes.CUT
        is Operation.Add -> Makes.ADD
        is Operation.Intersect -> Makes.INTERSECT
    }
    Choice("Type", Makes.entries, makes, Makes::label, Makes::icon) { chosen ->
        val scope = operation.targets ?: TargetScope()
        val next = when (chosen) {
            Makes.NEW_BODY -> Operation.NewBody
            Makes.CUT -> Operation.Cut(scope)
            Makes.ADD -> Operation.Add(scope)
            Makes.INTERSECT -> Operation.Intersect(scope)
        }
        session.update(feature) {
            // What adds has an end: an infinite extrusion made to add runs a distance instead.
            val changed = it.definition.withOperation(next)
            val adds = next == Operation.NewBody || next is Operation.Add
            val ended = (changed as? ExtrudeFeature)?.takeIf {
                adds && it.extent is Extent.ThroughAll
            }?.copy(extent = Extent.Distance)
            it.copy(definition = ended ?: changed)
        }
    }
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
private fun Targets(session: Session, feature: FeatureId, targets: TargetScope?) {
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

/** What a line or plane through places on the model is called in its inspector. */
private fun throughHeading(datum: Datum.Through): String = when {
    datum.planar -> "Construction plane"
    datum.runs == Direction.BOTH -> "Construction line"
    else -> "Construction ray"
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
    // A round face: where its centre is and which way its axis runs, against the model's axes.
    // A cylinder's or cone's centre is level with the middle of its area, measured aside.
    val measures = session.view.faceMeasures
    if (remember(face) { isRound(face) }) {
        diameterOf(face)?.let { ReadOnlyRow(DIAMETER, Units.shown.length(it)) }
        val round = roundOf(face) { measures.centroidOf(listOf(it.face)) }
        ReadOnlyRow(CENTRE, round?.let { pointText(it.centre, Units.shown) } ?: MEASURING)
        remember(face) { roundAxisOf(face) }?.let { axis ->
            val flat = face.face.surface is Plane
            ReadOnlyRow(if (flat) NORMAL else AXIS, axisAnglesText(axis, Units.shown))
            // Against its own sketch's axes too, where that sketch leans: the angles it was drawn to.
            session.localAxesOf(maker)?.let { local ->
                ReadOnlyRow(if (flat) LOCAL_NORMAL else LOCAL_AXIS, axisAnglesText(axis, local, Units.shown))
            }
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
    if (farEnd) ExtentRows(session, maker.id, checkNotNull(extrusion))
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
private const val DIAMETER = "Diameter"

/** How wide across [face] is where it is a cylinder or a sphere, as its radius is read beside it. */
private fun diameterOf(face: FaceKey): Double? = when (val surface = face.face.surface) {
    is Cylinder -> 2.0 * surface.radius
    is Sphere -> 2.0 * surface.radius
    else -> null
}
private const val AXIS = "Axis"

// What a reading shows while it is still being measured.
private const val MEASURING = "…"
private const val LOCAL_AXIS = "Axis to its sketch"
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
