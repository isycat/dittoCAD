package dittocad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.CommandPalette
import com.isycat.compose.components.PaletteItem
import com.isycat.compose.ui.TitleBarWindow
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.units.Quantity
import dittocad.viewport.Annotation
import dittocad.viewport.Rasterizer
import dittocad.viewport.RenderedFrame
import dittocad.viewport.annotate
import dittocad.viewport.clearance
import dittocad.viewport.meshClearance
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import kotlin.math.roundToInt

/** Marks each row of the feature list, in the order they are shown. */
const val FEATURE_ROW = "feature-row"

/**
 * The window's content, the same on every platform: the title bar (the window's own on the desktop, given [window], with
 * the app's [icon]), then the part in front: its features in the order they evaluate, the viewport with the selection's
 * sizes drawn on it, and the selected feature.
 */
@Composable
fun App(workspace: Workspace, window: TitleBarWindow? = null, icon: Painter? = null) {
    DittoTheme {
        Surface(Modifier.fillMaxSize().onPreviewKeyEvent { handleKey(workspace, it) }, color = MaterialTheme.colorScheme.background) {
            Box {
                Column(Modifier.fillMaxSize()) {
                    DittoTitleBar(workspace, window, icon)
                    key(workspace.front) { PartView(workspace.front) }
                    StatusBar(workspace.front)
                }
                if (workspace.paletteOpen) Palette(workspace)
            }
        }
    }
}

/** Runs the command a key press is bound to, and says whether one ran. */
fun handleKey(workspace: Workspace, event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && keysOf(event)?.let(workspace::runKeys) == true

/** A key press as the keymap writes it: modifiers, then the key's name, as `Ctrl+Space`; null for a key with no name. */
private fun keysOf(event: KeyEvent): String? = keyName(event.key)?.let { name ->
    buildString {
        if (event.isCtrlPressed) append("Ctrl+")
        if (event.isShiftPressed) append("Shift+")
        if (event.isAltPressed) append("Alt+")
        append(name)
    }
}

@Composable
private fun ColumnScope.PartView(session: Session) {
    var chosen by remember { mutableStateOf(session.document.features.lastOrNull()?.id) }
    val selected = chosen?.takeIf { id -> session.document.features.any { it.id == id } }
    Row(Modifier.weight(1f).fillMaxWidth()) {
        FeatureList(session, selected) { chosen = it }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Viewport(session, Modifier.weight(1f).fillMaxHeight())
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FeaturePanel(session, selected)
    }
}

/** A pane's section heading, in the accent, as cardSTUDIO's. */
@Composable
private fun Heading(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
)

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

private fun kindOf(definition: FeatureDefinition): String = when (definition) {
    is FeatureDefinition.Code -> "code"
    is FeatureDefinition.Extrude -> when (definition.operation) {
        ExtrudeOperation.NewBody -> "extrude"
        is ExtrudeOperation.Cut -> "cut"
        is ExtrudeOperation.Join -> "join"
    }
}

@Composable
private fun FeatureList(session: Session, selected: FeatureId?, onSelect: (FeatureId) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(260.dp).fillMaxHeight().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Heading("Features")
        if (session.document.features.isEmpty()) Caption("No features yet")
        session.evaluation.order.forEach { id ->
            val feature = session.document.feature(id)
            val failed = session.evaluation.outcomes[id] is FeatureOutcome.Failed
            val shape = MaterialTheme.shapes.small
            val row = Modifier.fillMaxWidth().testTag(FEATURE_ROW)
                .background(if (id == selected) colors.secondaryContainer else colors.surface, shape)
                .clickable { onSelect(id) }
                .padding(horizontal = 10.dp, vertical = 8.dp)
            Column(row) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        feature.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed) colors.error else colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Caption(kindOf(feature.definition))
                }
                session.evaluation.targetsOf(id)?.targets?.let { targets ->
                    Caption("cuts ${targets.joinToString().ifEmpty { "nothing" }}")
                }
                if (feature.priority != 0) Caption("priority ${feature.priority}")
            }
        }
    }
}

@Composable
private fun Viewport(session: Session, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.background(colors.background)) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val height = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        val scene = session.scene
        val camera = session.camera
        val selection = session.selection
        val rasterizer = remember(colors) { Rasterizer(background = colors.background.toRgb(), highlight = colors.primary.toRgb()) }
        val frame = remember(scene, camera, selection, width, height, rasterizer) {
            rasterizer.render(scene, camera, width, height, selection.toSet())
        }
        val picking = Modifier.pointerInput(frame) {
            detectTapGestures { at -> session.select(scene.keyOf(frame.idAt(at.x.roundToInt(), at.y.roundToInt()))) }
        }
        val orbiting = Modifier.pointerInput(Unit) {
            detectDragGestures { _, drag -> session.camera = session.camera.orbited(-drag.x * ORBIT_RATE, drag.y * ORBIT_RATE) }
        }
        Image(bitmapOf(frame), contentDescription = "model view", modifier = Modifier.fillMaxSize().then(picking).then(orbiting))
        Dimensions(annotationsOf(session), camera, frame.width, frame.height)
        if (scene.bodies.isEmpty()) Caption("Empty part", Modifier.align(Alignment.Center))
    }
}

/** What the selection shows: one face's sizes, or the clearance between two bodies' faces. */
private fun annotationsOf(session: Session): List<Annotation> {
    val selection = session.selection
    if (selection.size == 1) return annotate(selection.single(), session.camera.target - session.camera.eye)
    val bodies = selection.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
    if (selection.size != 2 || bodies.size != 2) return emptyList()
    val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
    return listOf(clearance(distance, from, to, Session.CHORD_TOLERANCE))
}

@Composable
private fun FeaturePanel(session: Session, selected: FeatureId?) {
    Column(Modifier.width(340.dp).fillMaxHeight().padding(horizontal = 16.dp)) {
        Heading("Parameters")
        if (session.document.parameters.isEmpty()) Caption("No parameters yet")
        session.document.parameters.forEach { parameter ->
            ExpressionRow(parameter.name, parameter.expression) { session.setParameter(parameter.name, it) }
        }
        val feature = selected?.let(session.document::feature) ?: return@Column
        Heading(feature.name)
        when (val definition = feature.definition) {
            is FeatureDefinition.Code -> CodeEditor(session, selected, definition.source)
            is FeatureDefinition.Extrude -> Targets(session, selected, definition)
        }
    }
}

/** A text field as cardSTUDIO's: outlined and rounded, with a caret in the accent. */
@Composable
private fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    code: Boolean = false,
    singleLine: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = if (code) FontFamily.Monospace else null)
    BasicTextField(
        value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(colors.primary),
        singleLine = singleLine,
        modifier = modifier.border(1.dp, colors.outline, MaterialTheme.shapes.small).padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

@Composable
private fun ExpressionRow(label: String, value: String, onCommit: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    val commitsOnEnter = Modifier.onPreviewKeyEvent { event ->
        val commit = event.type == KeyEventType.KeyDown && event.key == Key.Enter
        if (commit) onCommit(text)
        commit
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(110.dp))
        Field(text, { text = it }, Modifier.weight(1f).then(commitsOnEnter), code = true)
    }
}

@Composable
private fun CodeEditor(session: Session, feature: FeatureId, source: String) {
    var text by remember(source) { mutableStateOf(source) }
    Field(text, { text = it }, Modifier.fillMaxWidth().height(120.dp), code = true, singleLine = false)
    Button(onClick = { session.setCode(feature, text) }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Run") }
    val controls = session.controls(feature)
    if (controls.isEmpty()) return
    Heading("Controls from the code")
    controls.forEach { control ->
        ExpressionRow(control.label, control.value.toString()) { written ->
            written.removeSuffix("mm").trim().toDoubleOrNull()?.let { session.setControl(feature, control.id, Quantity.length(it)) }
        }
    }
}

@Composable
private fun Targets(session: Session, feature: FeatureId, definition: FeatureDefinition.Extrude) {
    val resolution = session.evaluation.targetsOf(feature)
    if (resolution == null) {
        Caption(if (definition.operation == ExtrudeOperation.NewBody) "Makes a new body" else "Not evaluated")
        return
    }
    val cut = definition.operation as? ExtrudeOperation.Cut
    Caption("Targets, found from the geometry")
    resolution.decisions.forEach { decision ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            val color = if (decision.included) Included else MaterialTheme.colorScheme.onSurfaceVariant
            Text(decision.body.value, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.width(110.dp))
            Caption(decision.reason.name.lowercase().replace('_', ' '), Modifier.weight(1f))
            if (cut != null) {
                TextButton(onClick = { session.toggleExclude(feature, decision.body) }) {
                    Text(if (decision.body in cut.targets.exclude) "include" else "exclude")
                }
            }
        }
    }
}

@Composable
private fun StatusBar(session: Session) {
    val problems = session.evaluation.problems
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val problem = problems.firstOrNull()
            if (problem == null) {
                Caption("Model evaluated without problems")
            } else {
                val where = problem.feature ?: problem.parameter
                Text("$where: ${problem.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Every command, those not available now greyed out, each with its menu, icon and keys, in compose-lib's palette. */
@Composable
private fun Palette(workspace: Workspace) {
    val items = workspace.commands.map { command ->
        PaletteItem(
            command.title,
            detail = command.category,
            icon = command.icon,
            shortcut = workspace.keymap.keysFor(command.id),
            enabled = command.available(workspace),
        ) { workspace.runCommand(command.id) }
    }
    CommandPalette(items, onDismiss = { workspace.paletteOpen = false }, placeholder = "Search commands")
}

/** The frame as an image Compose can draw: ARGB ints written little-endian are skia's N32 layout, blue, green, red, alpha. */
private fun bitmapOf(frame: RenderedFrame): ImageBitmap {
    val bytes = ByteArray(frame.colors.size * Int.SIZE_BYTES)
    frame.colors.forEachIndexed { index, color ->
        repeat(Int.SIZE_BYTES) { byte -> bytes[index * Int.SIZE_BYTES + byte] = (color ushr (byte * Byte.SIZE_BITS)).toByte() }
    }
    return Image.makeRaster(ImageInfo.makeN32Premul(frame.width, frame.height), bytes, frame.width * Int.SIZE_BYTES)
        .toComposeImageBitmap()
}

private const val ORBIT_RATE = 0.008
