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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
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
import kotlin.math.roundToInt

/** The main window's content: features, the viewport with facts drawn by the selection, and the selected feature. */
@Composable
fun App(session: Session) {
    val tick = remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf(session.document.features.last().id) }
    val refresh: () -> Unit = { tick.value += 1 }
    Column(
        Modifier.fillMaxSize().background(Theme.window).onPreviewKeyEvent { event ->
            val handled = event.type == KeyEventType.KeyDown && session.runKeys(keysOf(event))
            if (handled) refresh()
            handled
        },
    ) {
        TitleBar()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FeatureList(session, tick, selected) { selected = it }
            Viewport(session, tick, Modifier.weight(1f).fillMaxHeight())
            FeaturePanel(session, tick, selected, refresh)
        }
        ProblemsBar(session, tick)
    }
    tick.value
    if (session.commandBoxOpen) CommandBox(session, refresh)
}

/** A key press as the keymap writes it: modifiers, then the key's name, as `Ctrl+Space`. */
private fun keysOf(event: androidx.compose.ui.input.key.KeyEvent): String = buildString {
    if (event.isCtrlPressed) append("Ctrl+")
    if (event.isShiftPressed) append("Shift+")
    if (event.isAltPressed) append("Alt+")
    append(java.awt.event.KeyEvent.getKeyText(event.key.nativeKeyCode))
}

@Composable
private fun TitleBar() {
    Row(
        Modifier.fillMaxWidth().height(36.dp).background(Theme.panel).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("dittoCAD", style = Theme.body.copy(color = Theme.accent))
        Spacer(Modifier.width(16.dp))
        Box(Modifier.background(Theme.raised, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) {
            BasicText("sample model", style = Theme.body)
        }
        Spacer(Modifier.weight(1f))
        BasicText("Ctrl+Space: commands", style = Theme.small)
    }
}

@Composable
private fun SectionTitle(text: String) =
    BasicText(text.uppercase(), style = Theme.heading, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))

@Composable
private fun FeatureList(session: Session, tick: MutableState<Int>, selected: FeatureId, onSelect: (FeatureId) -> Unit) {
    tick.value
    Column(Modifier.width(250.dp).fillMaxHeight().background(Theme.panel).padding(horizontal = 12.dp)) {
        SectionTitle("Features, in evaluation order")
        for (id in session.evaluation.order) {
            val feature = session.document.feature(id)
            val outcome = session.evaluation.outcomes[id]
            val failed = outcome is FeatureOutcome.Failed
            val kind = when (val definition = feature.definition) {
                is FeatureDefinition.Code -> "code"
                is FeatureDefinition.Extrude -> when (definition.operation) {
                    ExtrudeOperation.NewBody -> "extrude"
                    is ExtrudeOperation.Cut -> "cut"
                    is ExtrudeOperation.Join -> "join"
                }
            }
            val background = if (id == selected) Theme.raised else Theme.panel
            Column(
                Modifier.fillMaxWidth().background(background, RoundedCornerShape(6.dp)).clickable {
                    onSelect(id)
                }.padding(8.dp),
            ) {
                BasicText(
                    "${feature.name}  ·  $kind",
                    style = Theme.body.copy(color = if (failed) Theme.bad else Theme.text),
                )
                val targets = session.evaluation.targetsOf(id)?.targets
                if (targets !=
                    null
                ) {
                    BasicText("cuts ${targets.joinToString().ifEmpty { "nothing" }}", style = Theme.small)
                }
                if (feature.priority != 0) BasicText("priority ${feature.priority}", style = Theme.small)
            }
        }
    }
}

@Composable
private fun Viewport(session: Session, tick: MutableState<Int>, modifier: Modifier) {
    val version = tick.value
    BoxWithConstraints(modifier.background(Theme.window)) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
        val height = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
        val frame = remember(version, width, height, session.camera, session.selection) {
            Rasterizer().render(session.scene, session.camera, width, height, session.selection.toSet())
        }
        Image(
            bitmap = bitmapOf(frame),
            contentDescription = "model view",
            modifier = Modifier.fillMaxSize()
                .pointerInput(version) {
                    detectTapGestures { at ->
                        session.select(session.scene.keyOf(frame.idAt(at.x.roundToInt(), at.y.roundToInt())))
                        tick.value++
                    }
                }
                .pointerInput(version) {
                    detectDragGestures { _, drag ->
                        session.camera = session.camera.orbited(-drag.x * ORBIT_RATE, drag.y * ORBIT_RATE)
                        tick.value++
                    }
                },
        )
        Overlays(session, frame)
    }
}

/** Facts about the selection, drawn next to the geometry they describe. */
@Composable
private fun Overlays(session: Session, frame: RenderedFrame) {
    val density = LocalDensity.current
    val selection = session.selection
    val facts: List<Measurement> = when (selection.size) {
        1 -> inspect(selection.single())
        2 -> {
            val bodies = selection.map { key -> session.scene.bodies.first { it.id == key.body } }.distinct()
            if (bodies.size == 2) {
                val (distance, from, to) = meshClearance(bodies[0].mesh, bodies[1].mesh)
                listOf(Measurement("clearance (mesh, ±0.02 mm)", "${"%.3f".format(distance)} mm", (from + to) / 2.0))
            } else {
                emptyList()
            }
        }
        else -> emptyList()
    }
    val anchor = facts.firstOrNull()?.anchor ?: return
    val pixel = session.camera.project(anchor, frame.width, frame.height)?.pixel ?: return
    val offset = with(density) { IntOffset((pixel.x + TAG_GAP).roundToInt(), (pixel.y - TAG_GAP).roundToInt()) }
    Column(
        Modifier.offset {
            offset
        }.background(
            Theme.tag,
            RoundedCornerShape(6.dp),
        ).border(1.dp, Theme.line, RoundedCornerShape(6.dp)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (fact in facts) {
            Row {
                BasicText("${fact.label}  ", style = Theme.small)
                BasicText(fact.value, style = Theme.body)
            }
        }
    }
}

@Composable
private fun FeaturePanel(session: Session, tick: MutableState<Int>, selected: FeatureId, refresh: () -> Unit) {
    tick.value
    val feature = session.document.feature(selected)
    Column(Modifier.width(330.dp).fillMaxHeight().background(Theme.panel).padding(horizontal = 12.dp)) {
        SectionTitle("Parameters")
        for (parameter in session.document.parameters) {
            ExpressionRow(parameter.name, parameter.expression) {
                session.setParameter(parameter.name, it)
                refresh()
            }
        }
        SectionTitle(feature.name)
        when (val definition = feature.definition) {
            is FeatureDefinition.Code -> CodeEditor(session, selected, definition.source, refresh)
            is FeatureDefinition.Extrude -> Targets(session, selected, definition, refresh)
        }
    }
}

@Composable
private fun ExpressionRow(label: String, value: String, onCommit: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = Theme.body, modifier = Modifier.width(110.dp))
        BasicTextField(
            text,
            onValueChange = { text = it },
            textStyle = Theme.code,
            cursorBrush = SolidColor(Theme.accent),
            singleLine = true,
            modifier = Modifier.weight(1f).background(Theme.raised, RoundedCornerShape(4.dp)).padding(6.dp)
                .onPreviewKeyEvent { event ->
                    val commit = event.type == KeyEventType.KeyDown && event.key == Key.Enter
                    if (commit) onCommit(text)
                    commit
                },
        )
    }
}

@Composable
private fun CodeEditor(session: Session, feature: FeatureId, source: String, refresh: () -> Unit) {
    var text by remember(source) { mutableStateOf(source) }
    BasicTextField(
        text,
        onValueChange = { text = it },
        textStyle = Theme.code,
        cursorBrush = SolidColor(Theme.accent),
        modifier = Modifier.fillMaxWidth().height(
            110.dp,
        ).background(Theme.raised, RoundedCornerShape(4.dp)).padding(8.dp),
    )
    Row(Modifier.padding(vertical = 6.dp)) {
        Box(
            Modifier.background(Theme.accent, RoundedCornerShape(4.dp)).clickable {
                session.setCode(feature, text)
                refresh()
            }.padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            BasicText("Run", style = Theme.body.copy(color = Theme.window))
        }
    }
    SectionTitle("Controls from the code")
    for (control in session.controls(feature)) {
        ExpressionRow(control.label, control.value.toString()) { written ->
            written.removeSuffix("mm").trim().toDoubleOrNull()?.let {
                session.setControl(feature, control.id, Quantity.length(it))
                refresh()
            }
        }
    }
}

@Composable
private fun Targets(session: Session, feature: FeatureId, definition: FeatureDefinition.Extrude, refresh: () -> Unit) {
    val resolution = session.evaluation.targetsOf(feature) ?: run {
        BasicText(
            if (definition.operation ==
                ExtrudeOperation.NewBody
            ) {
                "makes a new body"
            } else {
                "not evaluated"
            },
            style = Theme.small,
        )
        return
    }
    BasicText("Targets, found from the geometry", style = Theme.small)
    for (decision in resolution.decisions) {
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                decision.body.value,
                style = Theme.body.copy(color = if (decision.included) Theme.good else Theme.muted),
                modifier = Modifier.width(110.dp),
            )
            BasicText(
                decision.reason.name.lowercase().replace('_', ' '),
                style = Theme.small,
                modifier = Modifier.weight(1f),
            )
            if (definition.operation is ExtrudeOperation.Cut) {
                val excluded = decision.body in (definition.operation as ExtrudeOperation.Cut).targets.exclude
                BasicText(
                    if (excluded) "include" else "exclude",
                    style = Theme.small.copy(color = Theme.accent),
                    modifier = Modifier.clickable {
                        session.toggleExclude(feature, decision.body)
                        refresh()
                    },
                )
            }
        }
    }
}

@Composable
private fun ProblemsBar(session: Session, tick: MutableState<Int>) {
    tick.value
    val problems = session.evaluation.problems
    Row(
        Modifier.fillMaxWidth().height(28.dp).background(Theme.panel).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text =
            problems.firstOrNull()?.let { "${it.feature ?: it.parameter}: ${it.message}" }
                ?: "Model evaluated without problems"
        BasicText(text, style = Theme.small.copy(color = if (problems.isEmpty()) Theme.muted else Theme.bad))
    }
}

@Composable
private fun CommandBox(session: Session, refresh: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val commands = session.commands
    val titles = rank(query, commands.filter { it.available(session) }.map { it.title })
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.padding(
                top = 80.dp,
            ).width(
                460.dp,
            ).background(
                Theme.raised,
                RoundedCornerShape(8.dp),
            ).border(1.dp, Theme.line, RoundedCornerShape(8.dp)).padding(10.dp),
        ) {
            BasicTextField(
                query,
                onValueChange = {
                    query = it
                },
                textStyle = Theme.body,
                cursorBrush = SolidColor(
                    Theme.accent,
                ),
                modifier = Modifier.fillMaxWidth().padding(6.dp),
            )
            for (title in titles.take(COMMAND_ROWS)) {
                BasicText(
                    title,
                    style = Theme.body,
                    modifier = Modifier.fillMaxWidth().clickable {
                        session.commandBoxOpen = false
                        commands.first { it.title == title }.run(session)
                        refresh()
                    }.padding(6.dp),
                )
            }
        }
    }
}

/** The frame's pixels as an image Compose can draw: skia's N32 layout here is blue, green, red, alpha. */
private fun bitmapOf(frame: RenderedFrame) = run {
    val bytes = ByteArray(frame.width * frame.height * BYTES_PER_PIXEL)
    for ((index, argb) in frame.colors.withIndex()) {
        for ((channel, shift) in N32_SHIFTS.withIndex()) {
            bytes[index * BYTES_PER_PIXEL + channel] = (argb ushr shift and CHANNEL).toByte()
        }
    }
    Image.makeRaster(
        ImageInfo.makeN32Premul(frame.width, frame.height),
        bytes,
        frame.width * BYTES_PER_PIXEL,
    ).toComposeImageBitmap()
}

private const val ORBIT_RATE = 0.008
private const val TAG_GAP = 14.0
private const val COMMAND_ROWS = 8
private const val BYTES_PER_PIXEL = 4
private const val CHANNEL = 0xFF

/** Where blue, green, red and alpha sit in an ARGB int, in the order skia's N32 layout stores them. */
private val N32_SHIFTS = listOf(0, 8, 16, 24)
