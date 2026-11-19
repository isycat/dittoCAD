package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dittocad.code.units.Dimension
import dittocad.drawing.DrawingEvaluator
import dittocad.drawing.DrawingProblem
import dittocad.drawing.DrawnDimension
import dittocad.exchange.sheet.SheetPicture
import dittocad.model.document.CuttingLine
import dittocad.model.document.DimensionKind
import dittocad.model.document.DistanceWay
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingDimension
import dittocad.model.document.DrawingView
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.SheetSize
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide

/** Marks the panel beside a drawing's sheet. */
const val DRAWING_PANEL = "drawing-panel"

/** Marks the drawing's inspector: the view picked and the dimensions. */
const val DRAWING_INSPECTOR = "drawing-inspector"

/**
 * A drawing in its tab: its sheet, with the views as its part makes them now, beside a panel that sets the sheet, adds
 * and changes views, puts dimensions on them, and exports the drawing. Every change is an edit of the document, undone
 * with the part's.
 */
@Composable
fun DrawingScreen(workspace: Workspace, tab: Tab.Drawing, modifier: Modifier = Modifier) {
    val session = tab.session
    val drawing = session.document.drawings.firstOrNull { it.id == tab.drawing }
    // A drawing undone or removed is gone, and its tab with it.
    LaunchedEffect(drawing == null) { if (drawing == null) workspace.close(tab) }
    drawing ?: return
    SideEffect { Units.decimals = session.document.decimals }
    val editor = remember(tab) { DrawingEditor(session, tab.drawing) }
    val made = session.drawn(tab.drawing)
    editor.drawn = made?.drawn
    editor.accent = MaterialTheme.colorScheme.primary
    val picture = made?.picture ?: blankSheet(drawing)
    val places = workspace.panels
    val area = remember { PanelArea() }
    CompositionLocalProvider(LocalPanelArea provides area) {
        BoxWithConstraints(
            modifier.fillMaxSize().onGloballyPositioned {
                area.origin = it.positionInWindow()
                area.size = it.size
            },
        ) {
            // The sheet fits between the panels docked at either side.
            val density = LocalDensity.current
            val clear = Side.entries.map { side ->
                val docked = Panel.entries.filter { places[it].side == side && places[it].at == null }.maxOfOrNull { places[it].width }
                with(density) { docked?.let { (it + PANEL_GAP * 2).toPx() } ?: 0f }
            }.let { (left, right) -> left to right }
            SideEffect { editor.framing.clear = clear }
            SheetCanvas(picture, editor.framing, editor, Modifier.fillMaxSize())
            // The part screen's two panels, where the user put them: the drawing and its views where the elements
            // stand, and what is picked, with the dimensions, where the inspector does.
            val panel = @Composable { scope: ColumnScope, which: Panel ->
                with(scope) { DrawingPanel(which, workspace, tab, editor, drawing) }
            }
            Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
                Side.entries.forEach { side ->
                    if (side == Side.RIGHT) Spacer(Modifier.weight(1f))
                    PanelColumn(
                        side,
                        places,
                        Modifier.zIndex(
                            if (area.moving?.let { places[it].side } ==
                                side
                            ) {
                                1f
                            } else {
                                0f
                            },
                        ),
                    ) { panel(this, it) }
                }
            }
            FloatingPanels(places, maxWidth, maxHeight, { _, _ -> 0.dp }) { panel(this, it) }
            Column(
                Modifier.align(Alignment.TopCenter).padding(PANEL_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
            ) {
                PanelButton(Icons.Outlined.FitScreen, "Fit the sheet") { editor.framing.fit() }
                if (made == null) Caption("Making the drawing…")
                made?.drawn?.problems.orEmpty().forEach { FailureCard(failureOf(it, drawing)) }
            }
        }
    }
}

/** One of the drawing's two panels: the drawing and its views, or what is picked and the dimensions. */
@Composable
private fun ColumnScope.DrawingPanel(panel: Panel, workspace: Workspace, tab: Tab.Drawing, editor: DrawingEditor, drawing: Drawing) {
    val share = Modifier.weight(1f, fill = false)
    val picked = drawing.views.firstOrNull { it.id == editor.selected }
    when (panel) {
        Panel.ELEMENTS -> FloatingPanel(panel, workspace.panels, share, title = "Drawing") {
            HintedColumn(Modifier.padding(horizontal = 14.dp).testTag(DRAWING_PANEL), after = PANEL_FOOT) {
                SheetSection(workspace, tab, drawing)
                ViewsSection(editor, drawing)
                TitleBlockSection(drawing) { change -> tab.session.changeDrawing(drawing.id, change) }
            }
        }
        Panel.INSPECTOR -> FloatingPanel(panel, workspace.panels, share, title = picked?.let(::nameOf) ?: "Dimensions") {
            HintedColumn(Modifier.padding(horizontal = 14.dp).testTag(DRAWING_INSPECTOR), after = PANEL_FOOT) {
                picked?.let { ViewSettings(editor, drawing, it) }
                DimensionsSection(editor, drawing)
            }
        }
    }
}

/** The sheet with nothing on it yet, till the drawing is made. */
private fun blankSheet(drawing: Drawing): SheetPicture =
    drawing.sheet.let { (width, height) -> SheetPicture(drawing.name, width.toDouble(), height.toDouble(), emptyList()) }

/** [problem] said as every failure is: what cannot be drawn or measured, and why. */
private fun failureOf(problem: DrawingProblem, drawing: Drawing): Failure {
    val view = problem.view?.let { id -> drawing.views.firstOrNull { it.id == id } }
    val what = when {
        problem.dimension != null -> "A dimension cannot be measured"
        view != null -> "${nameOf(view)} cannot be drawn"
        else -> "The drawing cannot be made"
    }
    return Failure(what, problem.said.replaceFirstChar(Char::uppercase) + ".", hint = problem.fix)
}

/** What a view is called in the panel, as the terminology has it. */
fun nameOf(view: DrawingView): String = when (val kind = view.kind) {
    is ViewKind.Base -> "${entryName(kind.direction.name)} view"
    is ViewKind.Projected -> "View from ${sideName(kind.side)}"
    is ViewKind.Section -> "Section ${kind.label}-${kind.label}"
    is ViewKind.Detail -> "Detail ${kind.label}"
}

private fun sideName(side: ViewSide): String = when (side) {
    ViewSide.LEFT -> "the left"
    ViewSide.RIGHT -> "the right"
    ViewSide.ABOVE -> "above"
    ViewSide.BELOW -> "below"
}

@Composable
private fun SheetSection(workspace: Workspace, tab: Tab.Drawing, drawing: Drawing) {
    val session = tab.session
    val change = { next: (Drawing) -> Drawing -> session.changeDrawing(drawing.id, next) }
    NameField(drawing.name) { name -> change { it.copy(name = name) } }
    session.document.partsById[drawing.part]?.let { Caption("Of ${it.name}", Modifier.padding(bottom = 4.dp)) }
    Choice("Sheet", SheetSize.entries, drawing.size, { it.name }) { size -> change { it.copy(size = size) } }
    Choice("Turned", listOf(true, false), drawing.landscape, { if (it) "Landscape" else "Upright" }) { landscape ->
        change { it.copy(landscape = landscape) }
    }
    Choice("Projection", ProjectionAngle.entries, drawing.projection, {
        if (it ==
            ProjectionAngle.FIRST
        ) {
            "First angle"
        } else {
            "Third angle"
        }
    }) { projection ->
        change { it.copy(projection = projection) }
    }
    NumberField("Scale", drawing.scale, ::ratioCheck, { scale -> change { it.copy(scale = scale) } })
    FlowRow {
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_PDF) }) { Text("Export PDF…") }
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_DXF) }) { Text("Export DXF…") }
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_SVG) }) { Text("Export SVG…") }
        TextButton(onClick = {
            workspace.close(tab)
            session.removeDrawing(drawing.id)
        }) { Text("Remove drawing") }
    }
}

/** A scale as a ratio, as 1:2; blank where [blank] is allowed, for a view at its drawing's scale. */
private fun ratioCheck(text: String, blank: Boolean): FieldCheck = when {
    blank && text.isBlank() -> FieldCheck.Valid("the drawing's", "")
    DrawingEvaluator.scaleOf(text) != null -> FieldCheck.Valid(null, text.trim())
    else -> FieldCheck.Invalid("write a ratio, as 1:2 or 5:1")
}

private fun ratioCheck(text: String): FieldCheck = ratioCheck(text, blank = false)

@Composable
private fun ColumnScope.ViewsSection(editor: DrawingEditor, drawing: Drawing) {
    Heading("Views")
    drawing.views.forEach { view ->
        val picked = view.id == editor.selected
        Surface(
            onClick = { editor.select(view.id) },
            color = if (picked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().testTag("$VIEW_ROW:${view.id}"),
        ) {
            Text(nameOf(view), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
        }
    }
    if (drawing.views.isEmpty()) Caption("Add a view of the part from one of its sides.")
    Caption("Add a view from", Modifier.padding(top = 8.dp))
    FlowRow {
        ViewDirection.entries.forEach { direction ->
            TextButton(onClick = { editor.addBase(direction) }) { Text(entryName(direction.name)) }
        }
    }
}

@Composable
private fun ViewSettings(editor: DrawingEditor, drawing: Drawing, view: DrawingView) {
    val parameters = editor.session.resultOf(drawing.part).evaluation.parameters.inScope
    val length = expressionCheck(parameters, Dimension.LENGTH)
    val change = { next: (DrawingView) -> DrawingView -> editor.session.changeView(drawing.id, view.id, next) }
    NumberField("Scale", view.scale.orEmpty(), {
        ratioCheck(it, blank = true)
    }, { scale -> change { it.copy(scale = scale.ifBlank { null }) } })
    when (val kind = view.kind) {
        is ViewKind.Section -> {
            Choice("Cut", CuttingLine.entries, kind.line, { if (it == CuttingLine.UPRIGHT) "Upright" else "Across" }) { line ->
                change { it.copy(kind = kind.copy(line = line)) }
            }
            NumberField("Offset", kind.offset, length, { offset -> change { it.copy(kind = kind.copy(offset = offset)) } })
            Choice("Looks", listOf(false, true), kind.flipped, { if (it) "Back" else "Ahead" }) { flipped ->
                change { it.copy(kind = kind.copy(flipped = flipped)) }
            }
            NumberField("Label", kind.label, ::labelCheck, { label -> change { it.copy(kind = kind.copy(label = label)) } })
        }
        is ViewKind.Detail -> {
            NumberField("Radius", kind.radius, length, { radius -> change { it.copy(kind = kind.copy(radius = radius)) } })
            NumberField("Label", kind.label, ::labelCheck, { label -> change { it.copy(kind = kind.copy(label = label)) } })
        }
        else -> TippedSwitch(SHOW_HIDDEN_EDGES, SHOW_HIDDEN_EDGES_TIP, view.hiddenEdges) { hidden ->
            change { it.copy(hiddenEdges = hidden) }
        }
    }
    FlowRow {
        if (view.kind is ViewKind.Base || view.kind is ViewKind.Projected) {
            ViewSide.entries.forEach { side ->
                TextButton(onClick = { editor.addFrom(view.id, ViewKind.Projected(view.id, side)) }) { Text("From ${sideName(side)}") }
            }
            TextButton(onClick = { editor.addFrom(view.id, sectionOf(drawing, view.id)) }) { Text("Section") }
        }
        TextButton(onClick = {
            editor.placingDetail = !editor.placingDetail
        }) { Text(if (editor.placingDetail) "Placing detail…" else "Detail") }
        TextButton(onClick = { editor.removeSelected() }) { Text("Remove view") }
    }
    if (editor.placingDetail) Caption("Click on the view where the detail is to be centred.")
}

private fun labelCheck(text: String): FieldCheck =
    if (text.isNotBlank()) FieldCheck.Valid(null, text.trim()) else FieldCheck.Invalid("write a letter")

@Composable
private fun DimensionsSection(editor: DrawingEditor, drawing: Drawing) {
    // Titled by the panel where no view is picked.
    if (drawing.views.any { it.id == editor.selected }) Heading("Dimensions")
    Choice("Picking", listOf(false, true), editor.measuring, { if (it) "Dimensions" else "Views" }) { editor.measure(it) }
    if (editor.measuring) {
        val asks = if (editor.pending == null) {
            "Click two points of a view for the distance between them, an edge for its length, or a round edge for its size."
        } else {
            "Click the second point."
        }
        Caption(asks, Modifier.padding(bottom = 4.dp))
    }
    val drawn = editor.drawn?.dimensions.orEmpty().associateBy { it.dimension.id }
    drawing.dimensions.forEach { dimension -> DimensionRow(editor, drawing, dimension, drawn[dimension.id]) }
}

@Composable
private fun DimensionRow(editor: DrawingEditor, drawing: Drawing, dimension: DrawingDimension, drawn: DrawnDimension?) {
    val change = { next: (DimensionKind) -> DimensionKind -> editor.session.changeDimension(drawing.id, dimension.id, next) }
    val view = drawing.views.firstOrNull { it.id == dimension.view }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(drawn?.text ?: "Not measured", style = MaterialTheme.typography.bodyMedium)
            view?.let { Caption("On ${nameOf(it)}") }
        }
        PanelButton(Icons.Outlined.Delete, "Remove dimension") { editor.session.removeDimension(drawing.id, dimension.id) }
    }
    when (val kind = dimension.kind) {
        is DimensionKind.Distance -> Choice("Measured", DistanceWay.entries, kind.way, { entryName(it.name) }) { way ->
            change { kind.copy(way = way) }
        }
        is DimensionKind.Radius -> Choice("Size", listOf(false, true), false, ::roundName) { change { DimensionKind.Diameter(kind.edge) } }
        is DimensionKind.Diameter -> Choice("Size", listOf(false, true), true, ::roundName) { change { DimensionKind.Radius(kind.edge) } }
    }
}

private fun roundName(diameter: Boolean): String = if (diameter) "Diameter" else "Radius"

/** Marks each view's row in a drawing's panel, by its id. */
const val VIEW_ROW = "view-row"

/** The switch that draws a view's edges hidden behind the part, and what it does. */
const val SHOW_HIDDEN_EDGES = "Show hidden edges"
private const val SHOW_HIDDEN_EDGES_TIP = "Edges hidden behind the part are drawn dashed."
