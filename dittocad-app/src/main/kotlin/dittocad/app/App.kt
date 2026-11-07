package dittocad.app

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ui.TabbedTitleBar
import com.isycat.compose.ui.TitleBarDefaults
import com.isycat.compose.ui.TitleBarSearch
import com.isycat.compose.ui.TitleBarTab
import com.isycat.compose.ui.TitleBarWindow
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.units.Quantity
import dittocad.viewport.Measurement
import dittocad.viewport.Rasterizer
import dittocad.viewport.RenderedFrame
import dittocad.viewport.inspect
import dittocad.viewport.meshClearance
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import java.awt.event.KeyEvent as AwtKeyEvent

const val APP_NAME = "dittoCAD"

/**
 * The window's content: the tabbed title bar (the window's own on Windows, given [window]), the features in the order
 * they evaluate, the viewport with facts beside the selection, and the selected feature.
 */
@Composable
fun App(session: Session, window: TitleBarWindow? = null) {
    var selected by remember { mutableStateOf(session.document.features.last().id) }
    MaterialTheme(colorScheme = Theme.material) {
        Column(Modifier.fillMaxSize().background(Theme.window).onPreviewKeyEvent { handleKey(session, it) }) {
            DocumentBar(session, window)
            Row(Modifier.weight(1f).fillMaxWidth()) {
                FeatureList(session, selected) { selected = it }
                Viewport(session, Modifier.weight(1f).fillMaxHeight())
                FeaturePanel(session, selected)
            }
            ProblemsBar(session)
        }
        if (session.commandBoxOpen) CommandBox(session)
    }
}

/** Runs the command a key press is bound to, and says whether one ran. */
fun handleKey(session: Session, event: KeyEvent): Boolean = event.type == KeyEventType.KeyDown && session.runKeys(keysOf(event))

/** A key press as the keymap writes it: modifiers, then the key's name, as `Ctrl+Space`. */
private fun keysOf(event: KeyEvent): String = buildString {
    if (event.isCtrlPressed) append("Ctrl+")
    if (event.isShiftPressed) append("Shift+")
    if (event.isAltPressed) append("Alt+")
    append(AwtKeyEvent.getKeyText(event.key.nativeKeyCode))
}

/** One tab for the open document, and the command search, which opens the command box as its key does. */
@Composable
private fun DocumentBar(session: Session, window: TitleBarWindow?) {
    TabbedTitleBar(
        tabs = listOf(TitleBarTab(session.title, tooltip = session.title, key = session.title)),
        selectedTabIndex = 0,
        onTabSelected = {},
        title = APP_NAME,
        window = window,
        search = TitleBarSearch(
            onClick = { session.runCommand(Commands.COMMAND_BOX) },
            placeholder = "Commands",
            shortcut = session.keymap.keysFor(Commands.COMMAND_BOX),
            hidden = session.commandBoxOpen,
        ),
        colors = TitleBarDefaults.colors(selectedTab = Theme.panel),
    )
}

@Composable
private fun SectionTitle(text: String) =
    BasicText(text.uppercase(), style = Theme.heading, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))

private fun kindOf(definition: FeatureDefinition): String = when (definition) {
    is FeatureDefinition.Code -> "code"
    is FeatureDefinition.Extrude -> when (definition.operation) {
        ExtrudeOperation.NewBody -> "extrude"
        is ExtrudeOperation.Cut -> "cut"
        is ExtrudeOperation.Join -> "join"
    }
}

@Composable
private fun FeatureList(session: Session, selected: FeatureId, onSelect: (FeatureId) -> Unit) {
    Column(Modifier.width(250.dp).fillMaxHeight().background(Theme.panel).padding(horizontal = 12.dp)) {
        SectionTitle("Features, in evaluation order")
        session.evaluation.order.forEach { id ->
            val feature = session.document.feature(id)
            val failed = session.evaluation.outcomes[id] is FeatureOutcome.Failed
            val shape = RoundedCornerShape(6.dp)
            val background = if (id == selected) Theme.raised else Theme.panel
            Column(Modifier.fillMaxWidth().background(background, shape).clickable { onSelect(id) }.padding(8.dp)) {
                val color = if (failed) Theme.bad else Theme.text
                BasicText("${feature.name}  ·  ${kindOf(feature.definition)}", style = Theme.body.copy(color = color))
                session.evaluation.targetsOf(id)?.targets?.let { targets ->
                    BasicText("cuts ${targets.joinToString().ifEmpty { "nothing" }}", style = Theme.small)
                }
                if (feature.priority != 0) BasicText("priority ${feature.priority}", style = Theme.small)
            }
        }
    }
}

@Composable
private fun Viewport(session: Session, modifier: Modifier) {
    BoxWithConstraints(modifier.background(Theme.window)) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val height = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        val scene = session.scene
        val camera = session.camera
        val selection = session.selection
        val frame = remember(scene, camera, selection, width, height) {
            Rasterizer().render(scene, camera, width, height, selection.toSet())
        }
        val picking = Modifier.pointerInput(frame) {
            detectTapGestures { at -> session.select(scene.keyOf(frame.idAt(at.x.roundToInt(), at.y.roundToInt()))) }
        }
        val orbiting = Modifier.pointerInput(Unit) {
            detectDragGestures { _, drag -> session.camera = session.camera.orbited(-drag.x * ORBIT_RATE, drag.y * ORBIT_RATE) }
        }
        Image(bitmapOf(frame), contentDescription = "model view", modifier = Modifier.fillMaxSize().then(picking).then(orbiting))
        Overlays(session, frame)
    }
}

/** What the selection shows: a face's facts, or the clearance between two bodies. */
private fun factsAbout(session: Session): List<Measurement> {
    val selection = session.selection
    if (selection.size == 1) return inspect(selection.single())
    val bodies = selection.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
    if (selection.size != 2 || bodies.size != 2) return emptyList()
    val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
    return listOf(Measurement("clearance (mesh, ±0.02 mm)", "${"%.3f".format(distance)} mm", (from + to) / 2.0))
}

/** Facts about the selection, drawn next to the geometry they describe. */
@Composable
private fun Overlays(session: Session, frame: RenderedFrame) {
    val facts = factsAbout(session)
    val anchor = facts.firstOrNull()?.anchor ?: return
    val pixel = session.camera.project(anchor, frame.width, frame.height)?.pixel ?: return
    val offset = IntOffset((pixel.x + TAG_GAP).roundToInt(), (pixel.y - TAG_GAP).roundToInt())
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier.offset { offset }.background(Theme.tag, shape).border(1.dp, Theme.line, shape).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        facts.forEach { fact ->
            Row {
                BasicText("${fact.label}  ", style = Theme.small)
                BasicText(fact.value, style = Theme.body)
            }
        }
    }
}

@Composable
private fun FeaturePanel(session: Session, selected: FeatureId) {
    val feature = session.document.feature(selected)
    Column(Modifier.width(330.dp).fillMaxHeight().background(Theme.panel).padding(horizontal = 12.dp)) {
        SectionTitle("Parameters")
        session.document.parameters.forEach { parameter ->
            ExpressionRow(parameter.name, parameter.expression) { session.setParameter(parameter.name, it) }
        }
        SectionTitle(feature.name)
        when (val definition = feature.definition) {
            is FeatureDefinition.Code -> CodeEditor(session, selected, definition.source)
            is FeatureDefinition.Extrude -> Targets(session, selected, definition)
        }
    }
}

@Composable
private fun ExpressionRow(label: String, value: String, onCommit: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    val commitsOnEnter = Modifier.onPreviewKeyEvent { event ->
        val commit = event.type == KeyEventType.KeyDown && event.key == Key.Enter
        if (commit) onCommit(text)
        commit
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = Theme.body, modifier = Modifier.width(110.dp))
        BasicTextField(
            text,
            onValueChange = { text = it },
            textStyle = Theme.code,
            cursorBrush = SolidColor(Theme.accent),
            singleLine = true,
            modifier = Modifier.weight(1f).background(Theme.raised, RoundedCornerShape(4.dp)).padding(6.dp).then(commitsOnEnter),
        )
    }
}

@Composable
private fun CodeEditor(session: Session, feature: FeatureId, source: String) {
    var text by remember(source) { mutableStateOf(source) }
    val field = Modifier.fillMaxWidth().height(110.dp).background(Theme.raised, RoundedCornerShape(4.dp)).padding(8.dp)
    BasicTextField(text, onValueChange = { text = it }, textStyle = Theme.code, cursorBrush = SolidColor(Theme.accent), modifier = field)
    Row(Modifier.padding(vertical = 6.dp)) {
        val button = Modifier.background(Theme.accent, RoundedCornerShape(4.dp)).clickable { session.setCode(feature, text) }
        Box(button.padding(horizontal = 10.dp, vertical = 4.dp)) {
            BasicText("Run", style = Theme.body.copy(color = Theme.window))
        }
    }
    SectionTitle("Controls from the code")
    session.controls(feature).forEach { control ->
        ExpressionRow(control.label, control.value.toString()) { written ->
            written.removeSuffix("mm").trim().toDoubleOrNull()?.let { session.setControl(feature, control.id, Quantity.length(it)) }
        }
    }
}

@Composable
private fun Targets(session: Session, feature: FeatureId, definition: FeatureDefinition.Extrude) {
    val resolution = session.evaluation.targetsOf(feature)
    if (resolution == null) {
        val makesBody = definition.operation == ExtrudeOperation.NewBody
        BasicText(if (makesBody) "makes a new body" else "not evaluated", style = Theme.small)
        return
    }
    val cut = definition.operation as? ExtrudeOperation.Cut
    BasicText("Targets, found from the geometry", style = Theme.small)
    resolution.decisions.forEach { decision ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            val color = if (decision.included) Theme.good else Theme.muted
            BasicText(decision.body.value, style = Theme.body.copy(color = color), modifier = Modifier.width(110.dp))
            val reason = decision.reason.name.lowercase().replace('_', ' ')
            BasicText(reason, style = Theme.small, modifier = Modifier.weight(1f))
            if (cut != null) {
                val toggle = Modifier.clickable { session.toggleExclude(feature, decision.body) }
                val label = if (decision.body in cut.targets.exclude) "include" else "exclude"
                BasicText(label, style = Theme.small.copy(color = Theme.accent), modifier = toggle)
            }
        }
    }
}

@Composable
private fun ProblemsBar(session: Session) {
    val problems = session.evaluation.problems
    val bar = Modifier.fillMaxWidth().height(28.dp).background(Theme.panel).padding(horizontal = 12.dp)
    Row(bar, verticalAlignment = Alignment.CenterVertically) {
        val text = problems.firstOrNull()?.let { "${it.feature ?: it.parameter}: ${it.message}" } ?: "Model evaluated without problems"
        BasicText(text, style = Theme.small.copy(color = if (problems.isEmpty()) Theme.muted else Theme.bad))
    }
}

@Composable
private fun CommandBox(session: Session) {
    var query by remember { mutableStateOf("") }
    val available = session.commands.filter { it.available(session) }
    val titles = rank(query, available.map { it.title })
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.padding(top = 80.dp).width(460.dp).background(Theme.raised, shape).border(1.dp, Theme.line, shape).padding(10.dp)) {
            val field = Modifier.fillMaxWidth().padding(6.dp)
            BasicTextField(
                query,
                onValueChange = { query = it },
                textStyle = Theme.body,
                cursorBrush = SolidColor(Theme.accent),
                modifier = field,
            )
            titles.take(COMMAND_ROWS).forEach { title ->
                val runs = Modifier.fillMaxWidth().clickable {
                    session.commandBoxOpen = false
                    available.first { it.title == title }.run(session)
                }
                BasicText(title, style = Theme.body, modifier = runs.padding(6.dp))
            }
        }
    }
}

/** The frame as an image Compose can draw: ARGB ints stored little-endian are skia's N32 layout, blue, green, red, alpha. */
private fun bitmapOf(frame: RenderedFrame): ImageBitmap {
    val bytes = ByteBuffer.allocate(frame.colors.size * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    bytes.asIntBuffer().put(frame.colors)
    return Image.makeRaster(ImageInfo.makeN32Premul(frame.width, frame.height), bytes.array(), frame.width * Int.SIZE_BYTES)
        .toComposeImageBitmap()
}

private const val ORBIT_RATE = 0.008
private const val TAG_GAP = 14.0
private const val COMMAND_ROWS = 8
