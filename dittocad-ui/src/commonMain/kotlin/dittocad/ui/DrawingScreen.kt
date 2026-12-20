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
import com.isycat.compose.components.HoverTooltip
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.frame.OverPanelColumn
import com.isycat.editormodule.frame.OverPanelsFloating
import com.isycat.editormodule.host.OverPanel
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

private val DETAIL_TIP: String get() = Language.spoken.aDetailOfThisViewClick()
private val DIMENSIONS_TIP: String get() =
    Language.spoken.dimensionsClickAnEdgeForIts()

/**
 * A drawing in its tab: its sheet, with the views as its part makes them now, beside a panel that sets the sheet, adds
 * and changes views, puts dimensions on them, and exports the drawing. Every change is an edit of the document, undone
 * with the part's.
 */
@Composable
fun DrawingScreen(workspace: Workspace, tab: Tab.Drawing, modifier: Modifier = Modifier) {
    val session = tab.session
    val drawing = session.document.drawingsById[tab.drawing]
    // A drawing undone or removed is gone, and its tab with it.
    LaunchedEffect(drawing == null) { if (drawing == null) workspace.close(tab) }
    drawing ?: return
    SideEffect { Units.decimals = session.document.decimals }
    val editor = workspace.drawingEditors.of(tab)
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
            val shows = { panel: OverPanel -> panel != Panel.GIT.over || workspace.git.activeFor(session) != null }
            val density = LocalDensity.current
            val clear = PANEL_EDGES.map { side ->
                val docked = places.panels.filter { shows(it) && places[it].side == side && places[it].at == null }
                    .maxOfOrNull { places[it].width }
                with(density) { docked?.let { (it + PANEL_GAP * 2).toPx() } ?: 0f }
            }.let { (left, right) -> left to right }
            SideEffect { editor.framing.clear = clear }
            SheetCanvas(picture, editor.framing, editor, Modifier.fillMaxSize())
            // The part screen's panels, where the user put them: the drawing and its views where the elements
            // stand, what is picked with the dimensions where the inspector does, and Git when a Git project is open.
            val panel = @Composable { scope: ColumnScope, which: OverPanel ->
                with(scope) { DrawingPanel(Panel.of(which), workspace, tab, editor, drawing) }
            }
            Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
                PANEL_EDGES.forEach { side ->
                    if (side == PanelSide.RIGHT) Spacer(Modifier.weight(1f))
                    OverPanelColumn(
                        side,
                        places,
                        PANEL_GAP,
                        Modifier.zIndex(
                            if (places.moving?.let { places[it].side } ==
                                side
                            ) {
                                1f
                            } else {
                                0f
                            },
                        ),
                        shows = shows,
                    ) { panel(this, it) }
                }
            }
            OverPanelsFloating(places, maxWidth, maxHeight, PANEL_GAP, HEADER, {
                area.origin.y
            }, dockPreview(), { _, _ -> 0.dp }, shows) { panel(this, it) }
            Column(
                Modifier.align(Alignment.TopCenter).padding(PANEL_GAP),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
            ) {
                PanelButton(Icons.Outlined.FitScreen, Language.spoken.fitTheSheet()) { editor.framing.fit() }
                if (made == null) Caption(Language.spoken.makingTheDrawing())
                made?.drawn?.problems.orEmpty().forEach { FailureCard(failureOf(it, drawing)) }
            }
        }
    }
}

/** One of the drawing's two panels: the drawing and its views, or what is picked and the dimensions. */
@Composable
private fun ColumnScope.DrawingPanel(panel: Panel, workspace: Workspace, tab: Tab.Drawing, editor: DrawingEditor, drawing: Drawing) {
    val share = Modifier.weight(1f, fill = false)
    val picked = drawing.viewsById[editor.selected]
    when (panel) {
        Panel.ELEMENTS -> FloatingPanel(panel, workspace.panels, share, title = Language.spoken.drawing()) {
            HintedColumn(Modifier.padding(horizontal = 14.dp).testTag(DRAWING_PANEL), after = PANEL_FOOT) {
                SheetSection(workspace, tab, drawing)
                ViewsSection(editor, drawing)
                TitleBlockSection(drawing) { change -> tab.session.changeDrawing(drawing.id, change) }
            }
        }
        Panel.INSPECTOR -> FloatingPanel(panel, workspace.panels, share, title = picked?.let(::nameOf) ?: Language.spoken.dimensions()) {
            HintedColumn(Modifier.padding(horizontal = 14.dp).testTag(DRAWING_INSPECTOR), after = PANEL_FOOT) {
                picked?.let { ViewSettings(editor, drawing, it) }
                DimensionsSection(editor, drawing)
            }
        }
        Panel.GIT -> GitPanel(workspace, tab.session, share)
    }
}

/** The sheet with nothing on it yet, till the drawing is made. */
private fun blankSheet(drawing: Drawing): SheetPicture =
    drawing.sheet.let { (width, height) -> SheetPicture(drawing.name, width.toDouble(), height.toDouble(), emptyList()) }

/** [problem] said as every failure is: what cannot be drawn or measured, and why. */
private fun failureOf(problem: DrawingProblem, drawing: Drawing): Failure {
    val view = problem.view?.let { id -> drawing.viewsById[id] }
    val what = when {
        problem.dimension != null -> Language.spoken.aDimensionCannotBeMeasured()
        view != null -> Language.spoken.cannotBeDrawn(nameOf(view))
        else -> Language.spoken.theDrawingCannotBeMade()
    }
    return Failure(what, problem.said.replaceFirstChar(Char::uppercase) + ".", hint = problem.fix)
}

/** What a view is called in the panel, as the terminology has it. */
fun nameOf(view: DrawingView): String = when (val kind = view.kind) {
    is ViewKind.Base -> "${entryName(kind.direction.name)} view"
    is ViewKind.Projected -> Language.spoken.viewFrom(sideName(kind.side))
    is ViewKind.Section -> Language.spoken.section(kind.label)
    is ViewKind.Detail -> "Detail ${kind.label}"
}

private fun sideName(side: ViewSide): String = when (side) {
    ViewSide.LEFT -> Language.spoken.theLeft()
    ViewSide.RIGHT -> Language.spoken.theRight()
    ViewSide.ABOVE -> "above"
    ViewSide.BELOW -> "below"
}

@Composable
private fun SheetSection(workspace: Workspace, tab: Tab.Drawing, drawing: Drawing) {
    val session = tab.session
    val change = { next: (Drawing) -> Drawing -> session.changeDrawing(drawing.id, next) }
    NameField(drawing.name) { name -> change { it.copy(name = name) } }
    session.document.partsById[drawing.part]?.let { Caption(Language.spoken.pickerOfName(it.name), Modifier.padding(bottom = 4.dp)) }
    Choice(Language.spoken.sheet(), SheetSize.entries, drawing.size, { it.name }) { size -> change { it.copy(size = size) } }
    Choice(Language.spoken.turned(), listOf(true, false), drawing.landscape, {
        if (it) Language.spoken.landscape() else Language.spoken.upright()
    }) { landscape ->
        change { it.copy(landscape = landscape) }
    }
    Choice(Language.spoken.projection(), ProjectionAngle.entries, drawing.projection, {
        if (it ==
            ProjectionAngle.FIRST
        ) {
            Language.spoken.firstAngle()
        } else {
            Language.spoken.thirdAngle()
        }
    }) { projection ->
        change { it.copy(projection = projection) }
    }
    NumberField(Language.spoken.scale(), drawing.scale, ::ratioCheck, { scale -> change { it.copy(scale = scale) } })
    FlowRow {
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_PDF) }) { Text(Language.spoken.exportPdf()) }
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_DXF) }) { Text(Language.spoken.exportDxf()) }
        TextButton(onClick = { workspace.runCommand(DrawingCommands.EXPORT_SVG) }) { Text(Language.spoken.exportSvg()) }
        TextButton(onClick = {
            workspace.close(tab)
            session.removeDrawing(drawing.id)
        }) { Text(Language.spoken.removeDrawing()) }
    }
}

/** A scale as a ratio, as 1:2; blank where [blank] is allowed, for a view at its drawing's scale. */
private fun ratioCheck(text: String, blank: Boolean): FieldCheck = when {
    blank && text.isBlank() -> FieldCheck.Valid(Language.spoken.theDrawingS(), "")
    DrawingEvaluator.scaleOf(text) != null -> FieldCheck.Valid(null, text.trim())
    else -> FieldCheck.Invalid(Language.spoken.writeARatioAs12())
}

private fun ratioCheck(text: String): FieldCheck = ratioCheck(text, blank = false)

@Composable
private fun ColumnScope.ViewsSection(editor: DrawingEditor, drawing: Drawing) {
    Heading(Language.spoken.views())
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
    Caption(Language.spoken.addAViewFrom(), Modifier.padding(top = 8.dp))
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
    NumberField(Language.spoken.scale(), view.scale.orEmpty(), {
        ratioCheck(it, blank = true)
    }, { scale -> change { it.copy(scale = scale.ifBlank { null }) } })
    when (val kind = view.kind) {
        is ViewKind.Section -> {
            Choice(Language.spoken.cut(), CuttingLine.entries, kind.line, {
                if (it ==
                    CuttingLine.UPRIGHT
                ) {
                    Language.spoken.upright()
                } else {
                    Language.spoken.across()
                }
            }) { line ->
                change { it.copy(kind = kind.copy(line = line)) }
            }
            NumberField(Language.spoken.offset(), kind.offset, length, { offset -> change { it.copy(kind = kind.copy(offset = offset)) } })
            Choice(Language.spoken.looks(), listOf(false, true), kind.flipped, {
                if (it) Language.spoken.back() else Language.spoken.ahead()
            }) { flipped ->
                change { it.copy(kind = kind.copy(flipped = flipped)) }
            }
            NumberField(Language.spoken.label(), kind.label, ::labelCheck, { label -> change { it.copy(kind = kind.copy(label = label)) } })
        }
        is ViewKind.Detail -> {
            NumberField(Language.spoken.radius(), kind.radius, length, { radius -> change { it.copy(kind = kind.copy(radius = radius)) } })
            NumberField(Language.spoken.label(), kind.label, ::labelCheck, { label -> change { it.copy(kind = kind.copy(label = label)) } })
        }
        else -> TippedSwitch(SHOW_HIDDEN_EDGES, SHOW_HIDDEN_EDGES_TIP, view.hiddenEdges) { hidden ->
            change { it.copy(hiddenEdges = hidden) }
        }
    }
    FlowRow {
        if (view.kind is ViewKind.Base || view.kind is ViewKind.Projected) {
            ViewSide.entries.forEach { side ->
                TextButton(onClick = {
                    editor.addFrom(view.id, ViewKind.Projected(view.id, side))
                }) { Text(Language.spoken.pickerFromSide(sideName(side))) }
            }
            TextButton(onClick = { editor.addFrom(view.id, sectionOf(drawing, view.id)) }) { Text(Language.spoken.section2()) }
        }
        HoverTooltip(tooltip = { Tip(DETAIL_TIP) }) {
            TextButton(onClick = {
                editor.placingDetail = !editor.placingDetail
            }) { Text(if (editor.placingDetail) Language.spoken.placingDetail() else Language.spoken.detail()) }
        }
        TextButton(onClick = { editor.removeSelected() }) { Text(Language.spoken.removeView()) }
    }
}

private fun labelCheck(text: String): FieldCheck =
    if (text.isNotBlank()) FieldCheck.Valid(null, text.trim()) else FieldCheck.Invalid(Language.spoken.writeALetter())

@Composable
private fun DimensionsSection(editor: DrawingEditor, drawing: Drawing) {
    // Titled by the panel where no view is picked.
    if (editor.selected in drawing.viewsById) Heading(Language.spoken.dimensions())
    HoverTooltip(tooltip = { Tip(DIMENSIONS_TIP) }) {
        Choice(Language.spoken.picking(), listOf(false, true), editor.measuring, {
            if (it) Language.spoken.dimensions() else Language.spoken.views()
        }) { editor.measure(it) }
    }
    val drawn = editor.drawn?.dimensions.orEmpty().associateBy { it.dimension.id }
    drawing.dimensions.forEach { dimension -> DimensionRow(editor, drawing, dimension, drawn[dimension.id]) }
}

@Composable
private fun DimensionRow(editor: DrawingEditor, drawing: Drawing, dimension: DrawingDimension, drawn: DrawnDimension?) {
    val change = { next: (DimensionKind) -> DimensionKind -> editor.session.changeDimension(drawing.id, dimension.id, next) }
    val view = drawing.viewsById[dimension.view]
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(drawn?.text ?: Language.spoken.notMeasured(), style = MaterialTheme.typography.bodyMedium)
            view?.let { Caption(Language.spoken.pickerOnView(nameOf(it))) }
        }
        PanelButton(Icons.Outlined.Delete, Language.spoken.removeDimension()) { editor.session.removeDimension(drawing.id, dimension.id) }
    }
    when (val kind = dimension.kind) {
        is DimensionKind.Distance -> Choice(Language.spoken.measured(), DistanceWay.entries, kind.way, { entryName(it.name) }) { way ->
            change { kind.copy(way = way) }
        }
        is DimensionKind.Radius -> Choice(Language.spoken.size(), listOf(false, true), false, ::roundName) {
            change { DimensionKind.Diameter(kind.edge) }
        }
        is DimensionKind.Diameter -> Choice(Language.spoken.size(), listOf(false, true), true, ::roundName) {
            change { DimensionKind.Radius(kind.edge) }
        }
    }
}

private fun roundName(diameter: Boolean): String = if (diameter) Language.spoken.diameter() else Language.spoken.radius()

/** Marks each view's row in a drawing's panel, by its id. */
const val VIEW_ROW = "view-row"

/** The switch that draws a view's edges hidden behind the part, and what it does. */
val SHOW_HIDDEN_EDGES: String get() = Language.spoken.showHiddenEdges()
private val SHOW_HIDDEN_EDGES_TIP: String get() = Language.spoken.edgesHiddenBehindThePartAre()
