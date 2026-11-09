package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.JoinInner
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Element
import dittocad.model.document.Extent
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetScope
import dittocad.model.document.withOperation
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.evaluateExpression
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.annotate

/**
 * The inspector's title for [selection]: the feature, the body, the faces or the element it shows, or with nothing
 * selected [PART], since the part's own name is on its tab and nowhere else.
 */
fun inspectorTitle(session: Session, selection: Selection): String = when (selection) {
    Selection.Empty -> PART
    is Selection.Feature -> session.document.features.firstOrNull { it.id == selection.id }?.name ?: PART
    is Selection.Body -> bodyName(session, selection.id.value)
    is Selection.Faces -> describe(session, selection) ?: PART
    is Selection.Element -> session.document.elements.firstOrNull { it.id == selection.id }?.name ?: PART
}

/** What the inspector is titled with nothing selected: what it shows then, the part's own settings. */
const val PART = "Part"

/**
 * The inspector: what is selected, or with nothing selected the part. A feature shows its definition, every number in
 * the one number field, its targets and why each was chosen, its order, and what failed; a face shows the feature that
 * made it; a body, what it is made of.
 */
@Composable
fun InspectorContent(session: Session) {
    HintedColumn(MaterialTheme.colorScheme.surfaceContainer, Modifier.padding(horizontal = 14.dp)) {
        when (val selection = session.view.selection) {
            Selection.Empty -> PartInspector(session)
            is Selection.Feature -> session.document.features.firstOrNull { it.id == selection.id }?.let { FeatureInspector(session, it) }
            is Selection.Body -> BodyInspector(session, selection.id)
            is Selection.Faces -> FacesInspector(session, selection)
            is Selection.Element -> session.document.elements.firstOrNull { it.id == selection.id }?.let { ElementInspector(session, it) }
        }
    }
}

@Composable
private fun PartInspector(session: Session) {
    ParametersSection(session)
    Problems(session, session.evaluation.problems)
}

@Composable
private fun Problems(session: Session, problems: List<Problem>) {
    if (problems.isEmpty()) return
    Heading("Problems")
    problems.forEach { problem -> ProblemCard(problem, onClick = problem.feature?.let { { session.view.select(Selection.Feature(it)) } }) }
}

/** What failed, where and why, and what would fix it where that is known. */
@Composable
fun ProblemCard(problem: Problem, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(colors.errorContainer.copy(alpha = PROBLEM_ALPHA), MaterialTheme.shapes.small)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(10.dp),
    ) {
        Text(problem.message, style = MaterialTheme.typography.bodyMedium, color = colors.error)
        problem.parameter?.let { Caption("in parameter $it") }
        problem.remedy?.let { Caption("Fix: $it", Modifier.padding(top = 4.dp)) }
    }
}

/** An element: its name, where it is, what it is composed of, and the way into it. */
@Composable
private fun ElementInspector(session: Session, element: Element) {
    val document = session.document
    NameField(element.name) { session.renameElement(element.id, it) }
    Caption(element.parent?.let { "In ${document.element(it).name}" } ?: "In the part", Modifier.padding(top = 2.dp))
    Heading("Made of")
    val elements = document.elements.filter { it.parent == element.id }
    val features = document.features.filter { it.element == element.id }
    if (elements.isEmpty() && features.isEmpty()) Caption("Nothing yet: edit it in place to add to it")
    elements.forEach { inner ->
        ContentRow(inner.name, "element") { session.view.select(Selection.Element(inner.id)) }
    }
    features.forEach { feature ->
        ContentRow(feature.name, kindOf(feature)) { session.view.select(Selection.Feature(feature.id)) }
    }
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { session.view.enter(element.id) }) { Text("Edit in place") }
        OutlinedButton(onClick = { session.deleteElement(element.id) }) { Text("Delete") }
    }
}

@Composable
private fun ContentRow(name: String, kind: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(30.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Caption(kind)
    }
}

/** [feature]'s definition to edit; its name too where it is [named]: selected itself, not reached through a face. */
@Composable
private fun FeatureInspector(session: Session, feature: Feature, named: Boolean = true) {
    if (named) NameField(feature.name) { session.update(feature.id) { current -> current.copy(name = it) } }
    (session.evaluation.outcomes[feature.id] as? FeatureOutcome.Failed)?.let { ProblemCard(it.problem) }
    if (feature.suppressed) Caption("Suppressed: it is kept but does not apply", Modifier.padding(vertical = 4.dp))
    when (val definition = feature.definition) {
        is FeatureDefinition.Extrude -> ExtrudeEditor(session, feature.id, definition)
        is FeatureDefinition.Code -> CodeEditor(session, feature.id, definition)
        is FeatureDefinition.Sketch -> SketchEditor(session, feature.id, definition.sketch)
        is FeatureDefinition.PressPull -> PressPullEditor(session, feature.id, definition)
        is FeatureDefinition.Construction -> ConstructionEditor(session, feature.id, definition.datum)
    }
    Heading("Order")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Priority", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        PanelButton(Icons.Outlined.Remove, "Lower priority") { session.update(feature.id) { it.copy(priority = feature.priority - 1) } }
        Text("${feature.priority}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp))
        PanelButton(Icons.Outlined.Add, "Raise priority") { session.update(feature.id) { it.copy(priority = feature.priority + 1) } }
    }
    Caption("Where order matters, higher priority applies later")
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { session.update(feature.id) { it.copy(suppressed = !feature.suppressed) } }) {
            Text(if (feature.suppressed) "Apply" else "Suppress")
        }
        OutlinedButton(onClick = { session.delete(feature.id) }) { Text("Delete") }
    }
}

/** The feature's name, taken on Enter or when the field is left; an empty name is not taken. */
@Composable
private fun NameField(name: String, onRename: (String) -> Unit) {
    var text by remember(name) { mutableStateOf(name) }
    fun commit() {
        if (text.isNotBlank() && text.trim() != name) onRename(text.trim()) else text = name
    }
    val enter = Modifier.onPreviewKeyEvent { event ->
        val pressed = event.type == KeyEventType.KeyDown && event.key == Key.Enter
        if (pressed) commit()
        pressed
    }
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
    }
}

/** What a feature makes, each drawn as its icon: the elements panel's for joining and cutting, and their kin. */
private enum class Makes(val label: String, val icon: ImageVector) {
    NEW_BODY("New volume", Icons.Outlined.ViewInAr),
    JOIN("Join", Icons.Outlined.AddCircleOutline),
    CUT("Cut", Icons.Outlined.RemoveCircleOutline),
    INTERSECT("Intersect", Icons.Outlined.JoinInner),
}

private enum class Outline(val label: String) { RECTANGLE("Rectangle"), CIRCLE("Circle") }

/** How far an extrusion runs: as far as its distance, or without end. */
private enum class Runs(val label: String) { DISTANCE("Distance"), THROUGH_ALL("Infinite"), UP_TO("Up to plane") }

private fun directionLabel(direction: Direction): String = when (direction) {
    Direction.ALONG -> "Along"
    Direction.AGAINST -> "Against"
    Direction.BOTH -> "Both ways"
}

@Composable
private fun ExtrudeEditor(session: Session, feature: FeatureId, definition: FeatureDefinition.Extrude) {
    val values = session.evaluation.parameters.inScope
    val length = expressionCheck(values, Dimension.LENGTH)
    fun set(changed: FeatureDefinition.Extrude) = session.update(feature) { it.copy(definition = changed) }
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
        is ProfileDefinition.Sketched -> {
            val sketch = session.document.features.firstOrNull { it.id == profile.sketch }
            Caption("Sweeps the regions of ${sketch?.name ?: profile.sketch}, on its plane", Modifier.padding(vertical = 4.dp))
            if (sketch != null) TextButton(onClick = { session.openSketch(sketch.id) }) { Text("Edit the sketch") }
        }
    }
    val planes = session.document.features.filter { (it.definition as? FeatureDefinition.Construction)?.datum is Datum.Plane }
    val runs = when (definition.extent) {
        Extent.Distance -> Runs.DISTANCE
        is Extent.ThroughAll -> Runs.THROUGH_ALL
        is Extent.UpTo -> Runs.UP_TO
    }
    // Up to a plane is offered once the part has a construction plane to run up to.
    Choice("Extent", Runs.entries.filter { it != Runs.UP_TO || planes.isNotEmpty() || runs == Runs.UP_TO }, runs, Runs::label) { chosen ->
        val extent = when (chosen) {
            Runs.DISTANCE -> Extent.Distance
            Runs.THROUGH_ALL -> Extent.ThroughAll()
            Runs.UP_TO -> Extent.UpTo(planes.first().id)
        }
        // A volume without end can only take away: one that would add becomes a cut.
        val adds = definition.operation == Operation.NewBody || definition.operation is Operation.Join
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
        is Extent.UpTo -> Choice("Plane", planes.map { it.id }, extent.plane, { id -> planes.firstOrNull { it.id == id }?.name ?: "$id" }) {
            set(definition.copy(extent = Extent.UpTo(it)))
        }
    }
    if (definition.profile !is ProfileDefinition.Sketched) {
        Choice("Plane", SketchPlane.entries, definition.plane, SketchPlane::name) { set(definition.copy(plane = it)) }
        XyzField("Origin", definition.origin, length) { index, written ->
            set(definition.copy(origin = definition.origin.mapIndexed { at, old -> if (at == index) written else old }))
        }
    }
    Targets(session, feature, definition.operation)
}

private val AXES = listOf("x", "y", "z")

/** A construction plane or line: which way it lies, and a point it passes through. */
@Composable
private fun ConstructionEditor(session: Session, feature: FeatureId, datum: Datum) {
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    fun set(changed: Datum) = session.update(feature) { it.copy(definition = FeatureDefinition.Construction(changed)) }
    when (datum) {
        is Datum.Plane -> {
            Heading("Construction plane")
            Caption("A plane without bounds, to draw sketches on and run extrusions up to")
            Choice("Parallel to", SketchPlane.entries, datum.plane, SketchPlane::name) { set(datum.copy(plane = it)) }
        }
        is Datum.Line -> {
            Heading("Construction line")
            Caption("A line without bounds")
            Choice("Along", Axis.entries, datum.axis, Axis::name) { set(datum.copy(axis = it)) }
        }
    }
    AXES.forEachIndexed { index, axis ->
        NumberField("Through $axis", datum.origin[index], length, { written ->
            val origin = datum.origin.mapIndexed { at, old -> if (at == index) written else old }
            set(
                when (datum) {
                    is Datum.Plane -> datum.copy(origin = origin)
                    is Datum.Line -> datum.copy(origin = origin)
                },
            )
        })
    }
}

/** A press-pull: the face it moves, and how far out, or in for a negative distance. */
@Composable
private fun PressPullEditor(session: Session, feature: FeatureId, definition: FeatureDefinition.PressPull) {
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    Heading("Press-pull")
    Caption("Moves the face ${definition.face} along its normal: out for a positive distance, in for a negative one")
    NumberField("Distance", definition.distance, length, { written ->
        session.update(feature) { it.copy(definition = definition.copy(distance = written)) }
    })
}

/** What [feature] makes with its volume, an extrusion's or a script's, the choice keeping the targets it had. */
@Composable
private fun OperationChoice(session: Session, feature: FeatureId, operation: Operation) {
    val makes = when (operation) {
        Operation.NewBody -> Makes.NEW_BODY
        is Operation.Cut -> Makes.CUT
        is Operation.Join -> Makes.JOIN
        is Operation.Intersect -> Makes.INTERSECT
    }
    Choice("Type", Makes.entries, makes, Makes::label, Makes::icon) { chosen ->
        val scope = operation.targets ?: TargetScope()
        val next = when (chosen) {
            Makes.NEW_BODY -> Operation.NewBody
            Makes.CUT -> Operation.Cut(scope)
            Makes.JOIN -> Operation.Join(scope)
            Makes.INTERSECT -> Operation.Intersect(scope)
        }
        session.update(feature) {
            // What adds has an end: an infinite extrusion made to add runs a distance instead.
            val changed = it.definition.withOperation(next)
            val adds = next == Operation.NewBody || next is Operation.Join
            val ended = (changed as? FeatureDefinition.Extrude)?.takeIf {
                adds && it.extent is Extent.ThroughAll
            }?.copy(extent = Extent.Distance)
            it.copy(definition = ended ?: changed)
        }
    }
}

/** Why each body is or is not a target of [feature]'s [operation]; nothing for one that makes a new body. */
@Composable
private fun Targets(session: Session, feature: FeatureId, operation: Operation) {
    val scope = operation.targets ?: return
    val resolution = session.evaluation.targetsOf(feature)
    Heading("Targets")
    if (resolution == null) {
        Caption("Found from the geometry once the feature applies")
        return
    }
    val excluded = scope.exclude
    Caption("Found from the geometry")
    resolution.decisions.forEach { decision ->
        Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            val color = if (decision.included) Included else MaterialTheme.colorScheme.onSurfaceVariant
            Text(
                bodyName(session, decision.body.value),
                style = MaterialTheme.typography.bodyMedium,
                color = color,
                modifier = Modifier.width(LABEL_WIDTH),
            )
            Caption(decision.reason.name.lowercase().replace('_', ' '), Modifier.weight(1f))
            TextButton(onClick = { session.toggleExclude(feature, decision.body) }) {
                Text(if (decision.body in excluded) "Include" else "Exclude")
            }
        }
    }
}

/** A code volume: what it makes and with what, then the controls its code declares, then the code itself. */
@Composable
private fun CodeEditor(session: Session, feature: FeatureId, definition: FeatureDefinition.Code) {
    val source = definition.source
    var text by remember(source) { mutableStateOf(source) }
    OperationChoice(session, feature, definition.operation)
    Targets(session, feature, definition.operation)
    ControlsSection(session, feature)
    Heading("Code")
    Field(text, { text = it }, Modifier.fillMaxWidth().height(CODE_HEIGHT), code = true, singleLine = false)
    Button(onClick = {
        session.update(feature) { it.copy(definition = definition.copy(source = text)) }
    }, enabled = text != source, modifier = Modifier.padding(vertical = 8.dp)) { Text("Run") }
}

/** The controls [feature]'s code offers, each a value to set. */
@Composable
private fun ControlsSection(session: Session, feature: FeatureId) {
    val controls = session.controls(feature)
    if (controls.isEmpty()) return
    Heading("Controls")
    controls.forEach { control ->
        NumberField(control.label, control.value.toString(), controlCheck(control), { written ->
            ControlValue.parse(written)?.let { session.setControl(feature, control.id, it) }
        })
    }
}

@Composable
private fun BodyInspector(session: Session, body: BodyId) {
    val composition = compositionOf(session.document, session.evaluation).firstOrNull { it.body == body } ?: return
    val hidden = body in session.view.hidden
    Caption(if (hidden) "Hidden" else "Shown", Modifier.padding(top = 6.dp))
    Heading("Made of")
    composition.volumes.forEach { volume ->
        val feature = session.document.features.firstOrNull { it.id == volume.feature } ?: return@forEach
        Row(
            Modifier.fillMaxWidth().height(30.dp).clickable { session.view.select(Selection.Feature(feature.id)) },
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
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { session.view.setHidden(body, !hidden) }) { Text(if (hidden) "Show" else "Hide") }
        OutlinedButton(onClick = { session.view.isolate(setOf(body)) }) { Text("Isolate") }
    }
}

@Composable
private fun FacesInspector(session: Session, selection: Selection.Faces) {
    val bodies = selection.faces.map { it.body }.distinct()
    // Several faces: what relates two of them, and what they measure together.
    if (selection.faces.size > 1) {
        Caption(
            "${selection.faces.size} faces on ${bodies.size} ${if (bodies.size == 1) "volume" else "volumes"}",
            Modifier.padding(top = 6.dp),
        )
        Heading("Measures")
        selection.faces.takeIf { it.size == 2 }?.let { relation(it[0], it[1], Units.shown) }?.let { related ->
            ReadOnlyRow(if (related is Annotation.Angle) "Angle" else "Distance", related.text)
        }
        ReadOnlyRow("Total area", Units.shown.area(areaOf(selection.faces)))
        ReadOnlyRow("Outline", Units.shown.length(outlineOf(selection.faces)))
        return
    }
    val maker = featureOf(selection)?.let { id -> session.document.features.firstOrNull { it.id == id } } ?: return
    val face = selection.faces.singleOrNull() ?: return
    // A code volume is the exception: its face shows all of it, its type, targets, controls and code.
    if (maker.definition is FeatureDefinition.Code) {
        FeatureInspector(session, maker, named = false)
    } else {
        val fields = session.faceSizeFields(face)
        if (fields.isNotEmpty()) Heading("Size")
        var side = 0
        fields.forEach { (own, driven) ->
            val label = when {
                own is Annotation.Radius -> "Radius"
                own is Annotation.Span && own.away == null -> "Diameter"
                // A curved face's other size runs along it: a cylinder's height.
                face.face.surface !is Plane -> "Height"
                else -> FACE_SIDES.getOrElse(side++) { "Size" }
            }
            if (driven != null) {
                NumberField(label, driven.expression, expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH), {
                    session.setDrivenSize(maker.id, driven, it)
                })
            } else {
                ReadOnlyRow(label, own.text)
            }
        }
    }
    // Any face's area and perimeter, to read: too rarely wanted to stand on the model.
    ReadOnlyRow("Area", Units.shown.area(areaOf(listOf(face))))
    ReadOnlyRow("Perimeter", Units.shown.length(outlineOf(listOf(face))))
}

/** A value to read, not to edit, on the inspector's grid. */
@Composable
private fun ReadOnlyRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// A face's own sizes, in the order its main sizes come.
private val FACE_SIDES = listOf("Width", "Height")

/** Marks the link from a picked face to what made it. */
const val MADE_BY = "made-by"

private const val PROBLEM_ALPHA = 0.35f
private val CODE_HEIGHT = 140.dp
