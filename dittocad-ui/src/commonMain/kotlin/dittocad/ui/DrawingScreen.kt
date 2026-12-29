package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ViewSwitch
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
import com.isycat.compose.ditto.Choice as Seen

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
    val places = workspace.layouts.of(tab)
    val area = remember { ViewRoom() }
    CompositionLocalProvider(LocalViewRoom provides area, LocalPanelPlaces provides places) {
        BoxWithConstraints(
            modifier.fillMaxSize().onGloballyPositioned {
                area.origin = it.positionInWindow()
                area.size = it.size
            },
        ) {
            // The sheet fits between the places of the panels docked at either side, whether or not a view is picked, so a
            // pick never moves it.
            val density = LocalDensity.current
            val stand = area.panels + Panel.VIEW.key
            val clear = with(density) {
                fun taken(side: Edge) = if (places.docked(side, stand)) (places.width(side) + PANEL_EDGE + PANEL_GAP).toPx() else 0f
                taken(Edge.Left) to taken(Edge.Right)
            }
            SideEffect { editor.framing.clear = clear }
            SheetCanvas(picture, editor.framing, editor, Modifier.fillMaxSize())
            DrawingPanels(workspace, tab, places, editor, drawing)
            Column(
                Modifier.align(Alignment.TopCenter).padding(PANEL_EDGE),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ViewSwitch(
                        listOf(
                            Seen(false, Language.spoken.views()),
                            Seen(true, Language.spoken.dimensions(), tip = DIMENSIONS_TIP),
                        ),
                        editor.measuring,
                        { editor.measure(it) },
                    )
                    IconButton(Icons.Outlined.FitScreen, Language.spoken.fitTheSheet(), { editor.framing.fit() })
                }
                if (made == null) Caption(Language.spoken.makingTheDrawing())
                made?.drawn?.problems.orEmpty().forEach { FailureCard(failureOf(it, drawing)) }
            }
        }
    }
}

/** The panels over a drawing: the drawing, its views and its dimensions, the view picked, and Git's where its project is in a repository. */
@Composable
private fun DrawingPanels(workspace: Workspace, tab: Tab.Drawing, places: PanelPlaces, editor: DrawingEditor, drawing: Drawing) {
    PanelsKept(workspace.layouts)
    val stack = PanelStack()
    stack.add(Panel.DRAWING, Language.spoken.drawing(), Icons.Outlined.Description, { ExportMenu(workspace) }) {
        PropertyRows(Modifier.testTag(DRAWING_PANEL)) { SheetSection(workspace, tab, drawing) }
    }
    stack.InspectorSection(Panel.VIEWS, Language.spoken.views(), { AddViewMenu(editor) }) { ViewsSection(editor, drawing) }
    if (drawing.dimensions.isNotEmpty()) {
        stack.InspectorSection(Panel.DIMENSIONS, Language.spoken.dimensions()) { DimensionsSection(editor, drawing) }
    }
    drawing.viewsById[editor.selected]?.let { picked ->
        stack.add(Panel.VIEW, nameOf(picked), actions = { AddFromViewMenu(editor, drawing, picked) }) {
            PropertyRows(Modifier.testTag(DRAWING_INSPECTOR)) { ViewSettings(editor, drawing, picked) }
        }
    }
    stack.GitPanel(workspace, tab.session)
    StackShown(stack, places, LocalViewRoom.current, { PaddingValues(PANEL_EDGE) }, Modifier.fillMaxSize())
}

/** An icon at a panel's heading that opens the menu of [entries]. */
@Composable
private fun HeadingMenu(icon: ImageVector, name: String, tag: String, entries: () -> List<MenuEntry>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(icon, name, { open = true }, Modifier.testTag(tag), IconSize.Small, opensMenu = true)
        if (open) OpenMenu({ open = false }, "$tag-menu", entries = entries)
    }
}

/** What the drawing is written to a file as. */
@Composable
private fun ExportMenu(workspace: Workspace) = HeadingMenu(Icons.Outlined.Upload, Language.spoken.export(), EXPORT_DRAWING) {
    listOf(
        "PDF" to DrawingCommands.EXPORT_PDF,
        "DXF" to DrawingCommands.EXPORT_DXF,
        "SVG" to DrawingCommands.EXPORT_SVG,
    ).map { (form, command) -> MenuItem("$form…") { workspace.runCommand(command) } }
}

/** The sides a view of the part can be added from. */
@Composable
private fun AddViewMenu(editor: DrawingEditor) = HeadingMenu(Icons.Outlined.Add, Language.spoken.addAViewFrom(), ADD_VIEW) {
    ViewDirection.entries.map { direction -> MenuItem(entryName(direction.name)) { editor.addBase(direction) } }
}

/** The views that can be made from [view]: from its sides, a section through it and a detail of it. */
@Composable
private fun AddFromViewMenu(editor: DrawingEditor, drawing: Drawing, view: DrawingView) =
    HeadingMenu(Icons.Outlined.Add, Language.spoken.add(), ADD_FROM_VIEW) {
        val whole = view.kind is ViewKind.Base || view.kind is ViewKind.Projected
        val sides = ViewSide.entries.takeIf { whole }.orEmpty().map { side ->
            MenuItem(Language.spoken.pickerFromSide(sideName(side))) { editor.addFrom(view.id, ViewKind.Projected(view.id, side)) }
        }
        val section = MenuItem(Language.spoken.section2()) { editor.addFrom(view.id, sectionOf(drawing, view.id)) }.takeIf { whole }
        sides + listOfNotNull(
            MenuLine.takeIf { whole },
            section,
            MenuItem(Language.spoken.detail(), checked = editor.placingDetail) { editor.placingDetail = !editor.placingDetail },
        )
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
    TextLine(Language.spoken.name(), drawing.name) { name -> if (name.isNotBlank()) change { it.copy(name = name) } }
    session.document.partsById[drawing.part]?.let { Caption(Language.spoken.pickerOfName(it.name)) }
    ListChoice(Language.spoken.sheet(), SheetSize.entries, drawing.size, { it.name }) { size -> change { it.copy(size = size) } }
    ListChoice(Language.spoken.turned(), listOf(true, false), drawing.landscape, {
        if (it) Language.spoken.landscape() else Language.spoken.upright()
    }) { landscape ->
        change { it.copy(landscape = landscape) }
    }
    ListChoice(Language.spoken.projection(), ProjectionAngle.entries, drawing.projection, {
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
    TitleBlockSection(drawing, change)
    RemoveButton(Language.spoken.removeDrawing()) {
        workspace.close(tab)
        session.removeDrawing(drawing.id)
    }
}

/** What takes away the thing a panel is of, at the end of its panel. */
@Composable
private fun RemoveButton(title: String, removes: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.End) {
    Button(title, removes, kind = ButtonKind.Delete, icon = Icons.Outlined.Delete)
}

/** A scale as a ratio, as 1:2; blank where [blank] is allowed, for a view at its drawing's scale. */
private fun ratioCheck(text: String, blank: Boolean): FieldCheck = when {
    blank && text.isBlank() -> FieldCheck.Valid(Language.spoken.theDrawingS(), "")
    DrawingEvaluator.scaleOf(text) != null -> FieldCheck.Valid(null, text.trim())
    else -> FieldCheck.Invalid(Language.spoken.writeARatioAs12())
}

private fun ratioCheck(text: String): FieldCheck = ratioCheck(text, blank = false)

@Composable
private fun ViewsSection(editor: DrawingEditor, drawing: Drawing) = ItemList(
    drawing.views.map { ListItem(it.id, nameOf(it)) },
    editor.selected.takeIf { it in drawing.viewsById },
    { editor.select(it) },
    Modifier.testTag(VIEW_LIST),
)

@Composable
private fun ViewSettings(editor: DrawingEditor, drawing: Drawing, view: DrawingView) {
    val parameters = editor.session.resultOf(drawing.part).evaluation.parameters.inScope
    val length = expressionCheck(parameters, Dimension.LENGTH)
    val change = { next: (DrawingView) -> DrawingView -> editor.session.changeView(drawing.id, view.id, next) }
    NumberField(Language.spoken.scale(), view.scale.orEmpty(), {
        ratioCheck(it, blank = true)
    }, { scale -> change { it.copy(scale = scale.ifBlank { null }) } }, placeholder = Language.spoken.theDrawingS())
    when (val kind = view.kind) {
        is ViewKind.Section -> {
            ListChoice(Language.spoken.cut(), CuttingLine.entries, kind.line, {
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
            ListChoice(Language.spoken.looks(), listOf(false, true), kind.flipped, {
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
        else -> OnOffRow(SHOW_HIDDEN_EDGES, view.hiddenEdges, { hidden ->
            change { it.copy(hiddenEdges = hidden) }
        }, tip = SHOW_HIDDEN_EDGES_TIP)
    }
    if (editor.placingDetail) Caption(DETAIL_TIP)
    RemoveButton(Language.spoken.removeView()) { editor.removeSelected() }
}

private fun labelCheck(text: String): FieldCheck =
    if (text.isNotBlank()) FieldCheck.Valid(null, text.trim()) else FieldCheck.Invalid(Language.spoken.writeALetter())

@Composable
private fun DimensionsSection(editor: DrawingEditor, drawing: Drawing) {
    val drawn = editor.drawn?.dimensions.orEmpty().associateBy { it.dimension.id }
    Pieces(drawing.dimensions.map { dimension -> piece { DimensionRow(editor, drawing, dimension, drawn[dimension.id]) } })
}

@Composable
private fun DimensionRow(editor: DrawingEditor, drawing: Drawing, dimension: DrawingDimension, drawn: DrawnDimension?) {
    PieceLine {
        Text(drawn?.text ?: Language.spoken.notMeasured(), Modifier.weight(1f), style = Ditto.type.body)
        drawing.viewsById[dimension.view]?.let { Caption(Language.spoken.pickerOnView(nameOf(it))) }
        IconButton(
            Icons.Outlined.Close,
            Language.spoken.removeDimension(),
            { editor.session.removeDimension(drawing.id, dimension.id) },
            size = IconSize.Small,
        )
    }
    PieceRows { DimensionValues(editor, drawing, dimension) }
}

/** How [dimension] measures what it is on. */
@Composable
private fun DimensionValues(editor: DrawingEditor, drawing: Drawing, dimension: DrawingDimension) {
    val change = { next: (DimensionKind) -> DimensionKind -> editor.session.changeDimension(drawing.id, dimension.id, next) }
    when (val kind = dimension.kind) {
        is DimensionKind.Distance -> ListChoice(Language.spoken.measured(), DistanceWay.entries, kind.way, { entryName(it.name) }) { way ->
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

/** Marks the list of a drawing's views, and what opens the menus at its panels' headings. */
const val VIEW_LIST = "view-list"
const val EXPORT_DRAWING = "export-drawing"
const val ADD_VIEW = "add-view"
const val ADD_FROM_VIEW = "add-from-view"

/** The switch that draws a view's edges hidden behind the part, and what it does. */
val SHOW_HIDDEN_EDGES: String get() = Language.spoken.showHiddenEdges()
private val SHOW_HIDDEN_EDGES_TIP: String get() = Language.spoken.edgesHiddenBehindThePartAre()
